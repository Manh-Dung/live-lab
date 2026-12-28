import Foundation

enum ThermalLevel: String, Sendable, Equatable {
    case normal = "NORMAL"
    case moderate = "MODERATE"
    case severe = "SEVERE"
}

struct ThermalDegradationPlan: Sendable, Equatable {
    let level: ThermalLevel
    let faceAiIntervalNs: UInt64
    let poseAiIntervalNs: UInt64
    let allowDecorativeAi: Bool
}

/// Pure thermal degradation policy with hysteresis cooldown to avoid oscillation.
/// Downgrades immediately on heat spikes; waits `recoveryHoldMs` before restoring quality.
/// Audio and privacy controls are never degraded by this policy.
final class ThermalPolicy {
    static let defaultRecoveryHoldMs: Int64 = 10_000

    private let recoveryHoldMs: Int64
    private var currentLevel: ThermalLevel = .normal
    private var pendingCoolerLevel: ThermalLevel?
    private var pendingCoolerSinceMs: Int64 = 0

    init(recoveryHoldMs: Int64 = defaultRecoveryHoldMs) {
        self.recoveryHoldMs = recoveryHoldMs
    }

    func evaluate(thermalStateRawValue: Int, nowMs: Int64) -> ThermalDegradationPlan {
        let target = Self.mapThermalState(rawValue: thermalStateRawValue)
        if target.severity > currentLevel.severity {
            currentLevel = target
            pendingCoolerLevel = nil
        } else if target.severity < currentLevel.severity {
            if pendingCoolerLevel != target {
                pendingCoolerLevel = target
                pendingCoolerSinceMs = nowMs
            } else if nowMs &- pendingCoolerSinceMs >= recoveryHoldMs {
                currentLevel = target
                pendingCoolerLevel = nil
            }
        } else {
            pendingCoolerLevel = nil
        }
        return Self.plan(for: currentLevel)
    }

    func pendingRecoveryDelayMs(nowMs: Int64) -> Int64? {
        guard pendingCoolerLevel != nil else { return nil }
        return max(0, pendingCoolerSinceMs + recoveryHoldMs - nowMs)
    }

    func reset() {
        currentLevel = .normal
        pendingCoolerLevel = nil
        pendingCoolerSinceMs = 0
    }

    /// Maps `ProcessInfo.ThermalState.rawValue` (nominal=0, fair=1, serious=2, critical=3).
    static func mapThermalState(rawValue: Int) -> ThermalLevel {
        switch rawValue {
        case 3...: .severe
        case 2: .moderate
        default: .normal
        }
    }

    static func plan(for level: ThermalLevel) -> ThermalDegradationPlan {
        switch level {
        case .normal:
            ThermalDegradationPlan(
                level: .normal,
                faceAiIntervalNs: 100_000_000,
                poseAiIntervalNs: 33_000_000,
                allowDecorativeAi: true
            )
        case .moderate:
            ThermalDegradationPlan(
                level: .moderate,
                faceAiIntervalNs: 250_000_000,
                poseAiIntervalNs: 250_000_000,
                allowDecorativeAi: true
            )
        case .severe:
            ThermalDegradationPlan(
                level: .severe,
                faceAiIntervalNs: 500_000_000,
                poseAiIntervalNs: 500_000_000,
                allowDecorativeAi: false
            )
        }
    }
}

private extension ThermalLevel {
    var severity: Int {
        switch self {
        case .normal: 0
        case .moderate: 1
        case .severe: 2
        }
    }
}

enum MetricSource: String, Sendable, Equatable {
    case hostLocal = "HOST_LOCAL"
    case thermalAPI = "THERMAL_API"
}

/// Snapshot of host-side WebRTC and thermal metrics. Missing fields stay `nil` (displayed as `--`, never `0`).
struct SessionStatsSnapshot: Sendable, Equatable {
    var source: MetricSource = .hostLocal
    var codec: String?
    var width: Int?
    var height: Int?
    var fps: Double?
    var bitrateKbps: Double?
    var jitterMs: Double?
    var rttMs: Double?
    var packetsLost: Int64?
    var framesDropped: Int64?
    var qualityLimitation: String?
    var targetKbps: Int?
    var thermalLevel: ThermalLevel = .normal
    var allowDecorativeAi: Bool = true
    var updatedAtMs: Int64?

    static func computeBitrateKbps(
        bytesSent: UInt64,
        timestampMs: Double,
        prevBytesSent: UInt64?,
        prevTimestampMs: Double?
    ) -> Double? {
        guard let prevBytes = prevBytesSent,
              let prevTime = prevTimestampMs,
              bytesSent >= prevBytes,
              timestampMs > prevTime
        else { return nil }
        let dtSec = (timestampMs - prevTime) / 1000.0
        guard dtSec > 0 else { return nil }
        return Double(bytesSent - prevBytes) * 8.0 / 1000.0 / dtSec
    }
}
