import Foundation
import Testing
@testable import LiveLab

struct RustMotionFilterTests {
    @Test
    func smoothsStationaryAndRapidDirectionChange() throws {
        let samples = try RustMotionFilter.smoothBatch(
            timestampsMs: [0, 33, 66],
            xs: [0.2, 0.2, 0.8],
            ys: [0.3, 0.3, 0.3],
            confidences: [0.95, 0.95, 0.95]
        )

        #expect(samples.count == 3)
        #expect(samples[0] == MotionFilteredSample(x: 0.2, y: 0.3, valid: true, breakTrail: true))
        #expect(samples[1].valid)
        #expect(!samples[1].breakTrail)
        #expect(abs(samples[1].x - 0.2) < 1e-5)
        #expect(samples[2].valid)
        #expect(!samples[2].breakTrail)
        #expect(samples[2].x > 0.7)
    }

    @Test
    func resetsOnLowConfidenceNaNDuplicateTimestampAndLargeGap() throws {
        let samples = try RustMotionFilter.smoothBatch(
            timestampsMs: [0, 33, 66, 99, 99, 500],
            xs: [0.3, 0.4, 0.7, .nan, 0.9, 0.8],
            ys: [0.3, 0.4, 0.7, 0.7, 0.9, 0.6],
            confidences: [0.9, 0.2, 0.9, 0.9, 0.9, 0.9]
        )

        #expect(samples[0].valid && samples[0].breakTrail)
        #expect(!samples[1].valid && samples[1].breakTrail)
        #expect(samples[2].valid && samples[2].breakTrail)
        #expect(!samples[3].valid && samples[3].breakTrail)
        #expect(samples[4].valid && samples[4].breakTrail)
        #expect(samples[5].valid && samples[5].breakTrail)
        #expect(abs(samples[5].x - 0.8) < 1e-5)
        #expect(abs(samples[5].y - 0.6) < 1e-5)
    }

    @Test
    func handlesEmptyAndRejectsLengthMismatch() throws {
        let empty = try RustMotionFilter.smoothBatch(
            timestampsMs: [],
            xs: [],
            ys: [],
            confidences: []
        )
        #expect(empty.isEmpty)

        #expect(throws: RustMotionFilterError.lengthMismatch) {
            try RustMotionFilter.smoothBatch(
                timestampsMs: [0, 33],
                xs: [0.2],
                ys: [0.2, 0.3],
                confidences: [0.9, 0.9]
            )
        }
    }

    @Test
    func wristTrailHistoryUsesRustSmoothing() {
        let history = WristTrailHistory()
        let base: UInt64 = 1_000_000_000
        history.append(left: CGPoint(x: 0.2, y: 0.3), right: nil, timestampNs: base)
        history.append(left: CGPoint(x: 0.24, y: 0.3), right: nil, timestampNs: base + 33_000_000)

        let snap = history.snapshot(nowNs: base + 50_000_000)
        #expect(snap.left.count == 2)
        #expect(abs(snap.left[0].x - 0.2) < 1e-5)
        // Smoothed second point lags behind raw 0.24 instead of jumping straight to it.
        #expect(snap.left[1].x > 0.2 && snap.left[1].x < 0.24)
    }

    @Test
    func benchmarkSwiftVsRustMatchesAndReportsLatency() throws {
        let warmup = 50
        let iterations = 500
        for count in [64, 1024] {
            var ts = [Int64](repeating: 0, count: count)
            var xs = [Float](repeating: 0, count: count)
            var ys = [Float](repeating: 0, count: count)
            var cs = [Float](repeating: 0.92, count: count)
            for i in 0..<count {
                ts[i] = Int64(i) * 33
                let t = Float(i) * 0.15
                xs[i] = 0.5 + 0.3 * sin(t) + 0.01 * cos(t * 7)
                ys[i] = 0.5 + 0.25 * cos(t * 0.8) + 0.01 * sin(t * 5)
            }

            let swiftOut = Self.swiftSmoothBatch(ts: ts, xs: xs, ys: ys, cs: cs)
            let rustOut = try RustMotionFilter.smoothBatch(timestampsMs: ts, xs: xs, ys: ys, confidences: cs)

            var maxErr: Float = 0
            var mismatchFlags = 0
            for i in 0..<count {
                maxErr = max(maxErr, abs(swiftOut[i].x - rustOut[i].x), abs(swiftOut[i].y - rustOut[i].y))
                if swiftOut[i].valid != rustOut[i].valid || swiftOut[i].breakTrail != rustOut[i].breakTrail {
                    mismatchFlags += 1
                }
            }
            #expect(maxErr < 1e-5)
            #expect(mismatchFlags == 0)

            var swiftTimes = [Double]()
            swiftTimes.reserveCapacity(iterations)
            var rustTimes = [Double]()
            rustTimes.reserveCapacity(iterations)

            for _ in 0..<warmup {
                _ = Self.swiftSmoothBatch(ts: ts, xs: xs, ys: ys, cs: cs)
                _ = try RustMotionFilter.smoothBatch(timestampsMs: ts, xs: xs, ys: ys, confidences: cs)
            }

            for _ in 0..<iterations {
                let s0 = DispatchTime.now().uptimeNanoseconds
                _ = Self.swiftSmoothBatch(ts: ts, xs: xs, ys: ys, cs: cs)
                let s1 = DispatchTime.now().uptimeNanoseconds
                swiftTimes.append(Double(s1 - s0) / 1000.0)

                let r0 = DispatchTime.now().uptimeNanoseconds
                _ = try RustMotionFilter.smoothBatch(timestampsMs: ts, xs: xs, ys: ys, confidences: cs)
                let r1 = DispatchTime.now().uptimeNanoseconds
                rustTimes.append(Double(r1 - r0) / 1000.0)
            }

            swiftTimes.sort()
            rustTimes.sort()
            let sP50 = swiftTimes[iterations / 2]
            let sP95 = swiftTimes[Int(Double(iterations) * 0.95)]
            let rP50 = rustTimes[iterations / 2]
            let rP95 = rustTimes[Int(Double(iterations) * 0.95)]
            print(
                String(
                    format: "MotionBench n=%d maxErr=%.7f mismatchFlags=%d swiftP50=%.2fus swiftP95=%.2fus rustP50=%.2fus rustP95=%.2fus",
                    count, maxErr, mismatchFlags, sP50, sP95, rP50, rP95
                )
            )
        }
    }

    private static func swiftSmoothBatch(
        ts: [Int64],
        xs: [Float],
        ys: [Float],
        cs: [Float]
    ) -> [MotionFilteredSample] {
        let minConfidence: Float = 0.5
        let maxGapMs: Int64 = 260
        let baseAlpha: Float = 0.25
        let speedGain: Float = 0.15

        var hasPrev = false
        var prevTs: Int64 = 0
        var prevX: Float = 0
        var prevY: Float = 0

        var out = [MotionFilteredSample]()
        out.reserveCapacity(ts.count)
        for i in 0..<ts.count {
            let x = xs[i]
            let y = ys[i]
            let c = cs[i]
            if !x.isFinite || !y.isFinite || !c.isFinite || c < minConfidence {
                hasPrev = false
                out.append(MotionFilteredSample(x: 0, y: 0, valid: false, breakTrail: true))
                continue
            }
            if !hasPrev {
                hasPrev = true
                prevTs = ts[i]
                prevX = x
                prevY = y
                out.append(MotionFilteredSample(x: x, y: y, valid: true, breakTrail: true))
                continue
            }
            let dtMs = ts[i] - prevTs
            if dtMs <= 0 {
                out.append(MotionFilteredSample(x: prevX, y: prevY, valid: true, breakTrail: false))
                continue
            }
            if dtMs > maxGapMs {
                prevTs = ts[i]
                prevX = x
                prevY = y
                out.append(MotionFilteredSample(x: x, y: y, valid: true, breakTrail: true))
                continue
            }
            let dtSec = Float(dtMs) / 1000.0
            let dx = x - prevX
            let dy = y - prevY
            let speed = sqrt(dx * dx + dy * dy) / dtSec
            let alpha = min(max(baseAlpha + speed * speedGain, baseAlpha), 0.95)
            let nx = prevX + alpha * dx
            let ny = prevY + alpha * dy
            prevTs = ts[i]
            prevX = nx
            prevY = ny
            out.append(MotionFilteredSample(x: nx, y: ny, valid: true, breakTrail: false))
        }
        return out
    }
}
