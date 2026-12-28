import CoreGraphics
import CoreImage
import CoreVideo
import Foundation
import os
import Vision

struct TrailSample: Sendable, Equatable {
    let timestampNs: UInt64
    let point: CGPoint
}

struct WristTrailSnapshot: Sendable, Equatable {
    let left: [CGPoint]
    let right: [CGPoint]

    var isEmpty: Bool { left.isEmpty && right.isEmpty }
}

struct DetectedHand: Sendable, Equatable {
    let point: CGPoint
    let confidence: Float
    let isLeftHint: Bool?
}

final class WristTrailHistory: @unchecked Sendable {
    static let maxSamples = 24
    static let maxAgeNs: UInt64 = 900_000_000
    static let maxGapNs: UInt64 = 260_000_000
    static let maxJumpDistance: CGFloat = 0.25

    private var leftSamples: [TrailSample] = []
    private var rightSamples: [TrailSample] = []

    func append(left: CGPoint?, right: CGPoint?, timestampNs: UInt64) {
        leftSamples = update(leftSamples, point: left, timestampNs: timestampNs)
        rightSamples = update(rightSamples, point: right, timestampNs: timestampNs)
    }

    func appendDetected(_ hands: [DetectedHand], timestampNs: UInt64, verticalSensor: Bool = false) {
        let prevLeft = prune(leftSamples, nowNs: timestampNs).last?.point
        let prevRight = prune(rightSamples, nowNs: timestampNs).last?.point

        // On iPhone portrait with a 1280x720 landscape sensor buffer, screen left/right maps to Y, not X.
        func screenSide(_ p: CGPoint) -> CGFloat {
            verticalSensor ? p.y : p.x
        }

        var assignedLeft: CGPoint?
        var assignedRight: CGPoint?

        if hands.count >= 2 {
            let a = hands[0].point
            let b = hands[1].point
            if let l = prevLeft, let r = prevRight {
                let straight = hypot(a.x - l.x, a.y - l.y) + hypot(b.x - r.x, b.y - r.y)
                let crossed = hypot(a.x - r.x, a.y - r.y) + hypot(b.x - l.x, b.y - l.y)
                if straight <= crossed {
                    assignedLeft = a
                    assignedRight = b
                } else {
                    assignedLeft = b
                    assignedRight = a
                }
            } else if screenSide(a) <= screenSide(b) {
                assignedLeft = a
                assignedRight = b
            } else {
                assignedLeft = b
                assignedRight = a
            }
        } else if let hand = hands.first {
            let p = hand.point
            let dl = prevLeft.map { hypot(p.x - $0.x, p.y - $0.y) }
            let dr = prevRight.map { hypot(p.x - $0.x, p.y - $0.y) }
            switch (dl, dr) {
            case (let l?, let r?) where min(l, r) <= Self.maxJumpDistance:
                if l <= r { assignedLeft = p } else { assignedRight = p }
            case (let l?, nil) where l <= Self.maxJumpDistance:
                assignedLeft = p
            case (nil, let r?) where r <= Self.maxJumpDistance:
                assignedRight = p
            default:
                if screenSide(p) < 0.5 { assignedLeft = p } else { assignedRight = p }
            }
        }

        append(left: assignedLeft, right: assignedRight, timestampNs: timestampNs)
    }

    func snapshot(nowNs: UInt64) -> WristTrailSnapshot {
        let left = prune(leftSamples, nowNs: nowNs)
        let right = prune(rightSamples, nowNs: nowNs)
        leftSamples = left
        rightSamples = right
        return WristTrailSnapshot(
            left: smooth(left),
            right: smooth(right)
        )
    }

    private func smooth(_ samples: [TrailSample]) -> [CGPoint] {
        guard samples.count > 1 else { return samples.map(\.point) }
        let timestampsMs = samples.map { Int64($0.timestampNs / 1_000_000) }
        let xs = samples.map { Float($0.point.x) }
        let ys = samples.map { Float($0.point.y) }
        let confidences = [Float](repeating: 1.0, count: samples.count)
        guard let filtered = try? RustMotionFilter.smoothBatch(
            timestampsMs: timestampsMs,
            xs: xs,
            ys: ys,
            confidences: confidences
        ) else {
            return samples.map(\.point)
        }
        return filtered.compactMap { sample in
            sample.valid ? CGPoint(x: CGFloat(sample.x), y: CGFloat(sample.y)) : nil
        }
    }

    func reset() {
        leftSamples.removeAll()
        rightSamples.removeAll()
    }

    private func update(_ samples: [TrailSample], point: CGPoint?, timestampNs: UInt64) -> [TrailSample] {
        var next = prune(samples, nowNs: timestampNs)
        guard let point else {
            if let last = next.last, timestampNs >= last.timestampNs, (timestampNs - last.timestampNs) > Self.maxGapNs {
                return []
            }
            return next
        }
        if let last = next.last {
            if timestampNs >= last.timestampNs, (timestampNs - last.timestampNs) > Self.maxGapNs {
                next.removeAll()
            } else if hypot(point.x - last.point.x, point.y - last.point.y) > Self.maxJumpDistance {
                next.removeAll()
            }
        }
        next.append(TrailSample(timestampNs: timestampNs, point: point))
        if next.count > Self.maxSamples {
            next.removeFirst(next.count - Self.maxSamples)
        }
        return next
    }

    private func prune(_ samples: [TrailSample], nowNs: UInt64) -> [TrailSample] {
        samples.filter { nowNs >= $0.timestampNs && (nowNs - $0.timestampNs) <= Self.maxAgeNs }
    }
}

final class PoseTrailAnalyzer: @unchecked Sendable {
    static let minIntervalNs: UInt64 = 33_000_000
    static let minConfidence: VNConfidence = 0.2
    private static let maxAnalysisDimension: CGFloat = 384
    private static let logger = Logger(subsystem: "com.livelab.app", category: "PoseTrail")

    private let queue = DispatchQueue(label: "com.livelab.pose-ai", qos: .userInitiated)
    private let ciContext = CIContext(options: [.cacheIntermediates: false])
    private let lock = NSLock()
    private let history = WristTrailHistory()
    private var intervalNs: UInt64 = minIntervalNs
    private var isBusy = false
    private var lastSubmitNs: UInt64 = 0
    private var lastLogNs: UInt64 = 0
    private var generation: UInt64 = 0

    func setMinIntervalNs(_ value: UInt64) {
        lock.withLock { intervalNs = value }
    }

    func latestSnapshot() -> WristTrailSnapshot {
        let now = DispatchTime.now().uptimeNanoseconds
        return lock.withLock { history.snapshot(nowNs: now) }
    }

    func reset() {
        lock.withLock {
            generation &+= 1
            history.reset()
            lastSubmitNs = 0
        }
    }

    func submitIfIdle(pixelBuffer: CVPixelBuffer, width: Int, height: Int, verticalSensor: Bool = false) {
        let now = DispatchTime.now().uptimeNanoseconds
        let token: UInt64? = lock.withLock {
            guard !isBusy, now &- lastSubmitNs >= intervalNs else { return nil }
            isBusy = true
            lastSubmitNs = now
            return generation
        }
        guard let token else { return }

        // Downscale into an owned CGImage before leaving the video thread so camera buffers are never retained.
        let image = CIImage(cvPixelBuffer: pixelBuffer)
        let maxSide = CGFloat(max(width, height))
        let scale = maxSide > Self.maxAnalysisDimension ? Self.maxAnalysisDimension / maxSide : 1
        let scaled = scale < 1 ? image.transformed(by: CGAffineTransform(scaleX: scale, y: scale)) : image
        guard let cgImage = ciContext.createCGImage(scaled, from: scaled.extent) else {
            Self.logger.error("createCGImage failed w=\(width) h=\(height)")
            lock.withLock { isBusy = false }
            return
        }

        queue.async { [weak self] in
            guard let self else { return }
            let hands = Self.detectHands(in: cgImage)
            self.lock.withLock {
                if self.generation == token {
                    self.history.appendDetected(hands, timestampNs: now, verticalSensor: verticalSensor)
                    if now &- self.lastLogNs >= 1_000_000_000 {
                        self.lastLogNs = now
                        let snap = self.history.snapshot(nowNs: now)
                        let maxConf = hands.map(\.confidence).max() ?? 0
                        Self.logger.info("hands=\(hands.count) maxC=\(maxConf, privacy: .public) L=\(snap.left.count) R=\(snap.right.count) vertical=\(verticalSensor)")
                    }
                }
                self.isBusy = false
            }
        }
    }

    private static func detectHands(in cgImage: CGImage) -> [DetectedHand] {
        let handRequest = VNDetectHumanHandPoseRequest()
        handRequest.maximumHandCount = 2
        let handler = VNImageRequestHandler(cgImage: cgImage, orientation: .up)
        do {
            try handler.perform([handRequest])
        } catch {
            Self.logger.error("hand pose perform error: \(error.localizedDescription, privacy: .public)")
            return []
        }
        var result: [DetectedHand] = []
        for hand in handRequest.results ?? [] {
            guard let wrist = try? hand.recognizedPoint(.wrist), wrist.confidence >= minConfidence else { continue }
            let isLeftHint: Bool? = switch hand.chirality {
            case .left: true
            case .right: false
            default: nil
            }
            result.append(DetectedHand(point: wrist.location, confidence: wrist.confidence, isLeftHint: isLeftHint))
        }
        return result
    }
}
