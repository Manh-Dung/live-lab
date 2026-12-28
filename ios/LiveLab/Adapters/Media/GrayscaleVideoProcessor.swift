import CoreGraphics
import CoreImage
import CoreVideo
import Foundation
import LiveKit

final class GrayscaleVideoProcessor: NSObject, VideoProcessor, @unchecked Sendable {
    private let lock = NSLock()
    private let context = CIContext(options: [.cacheIntermediates: false])
    private let colorSpace = CGColorSpaceCreateDeviceRGB()
    private let faceAnalyzer = FaceOverlayAnalyzer()
    private let poseAnalyzer = PoseTrailAnalyzer()
    private var _intensity: Double = 0
    private var _faceOverlayMode: FaceOverlayMode = .off
    private var _allowDecorativeAi: Bool = true
    private var pool: CVPixelBufferPool?
    private var poolWidth = 0
    private var poolHeight = 0

    var intensity: Double {
        lock.withLock { _intensity }
    }

    var faceOverlayMode: FaceOverlayMode {
        lock.withLock { _faceOverlayMode }
    }

    func setIntensity(_ value: Double) {
        let clamped = min(max(value, 0), 1)
        lock.withLock { _intensity = clamped }
    }

    func setFaceOverlayMode(_ mode: FaceOverlayMode) {
        lock.withLock { _faceOverlayMode = mode }
        if mode != .landmarks && mode != .glasses {
            faceAnalyzer.reset()
        }
        if mode != .wristTrail {
            poseAnalyzer.reset()
        }
    }

    func applyThermalPlan(_ plan: ThermalDegradationPlan) {
        lock.withLock { _allowDecorativeAi = plan.allowDecorativeAi }
        faceAnalyzer.setMinIntervalNs(plan.faceAiIntervalNs)
        poseAnalyzer.setMinIntervalNs(plan.poseAiIntervalNs)
        if !plan.allowDecorativeAi {
            faceAnalyzer.reset()
            poseAnalyzer.reset()
        }
    }

    func reset() {
        faceAnalyzer.reset()
        poseAnalyzer.reset()
        lock.withLock {
            pool = nil
            poolWidth = 0
            poolHeight = 0
        }
    }

    func process(frame: VideoFrame) -> VideoFrame? {
        let (current, rawMode, allowAi) = lock.withLock { (_intensity, _faceOverlayMode, _allowDecorativeAi) }
        let mode: FaceOverlayMode = allowAi ? rawMode : .off
        guard current > 0.001 || mode != .off else { return frame }
        guard let inputBuffer = frame.toCVPixelBuffer() else { return frame }

        let width = CVPixelBufferGetWidth(inputBuffer)
        let height = CVPixelBufferGetHeight(inputBuffer)
        guard width > 0, height > 0 else { return frame }

        var snapshot: FaceDetectionSnapshot?
        var alpha: Double = 0
        var trailSnapshot = WristTrailSnapshot(left: [], right: [])
        switch mode {
        case .off:
            break
        case .landmarks, .glasses:
            faceAnalyzer.submitIfIdle(pixelBuffer: inputBuffer, width: width, height: height)
            if let latest = faceAnalyzer.latestSnapshot() {
                let computed = FaceOverlayAnalyzer.fadeAlpha(
                    nowNs: DispatchTime.now().uptimeNanoseconds,
                    detectedAtNs: latest.timestampNs
                )
                if computed > 0.01 {
                    snapshot = latest
                    alpha = computed
                }
            }
        case .wristTrail:
            let verticalSensor = frame.rotation == ._90 || frame.rotation == ._270
            poseAnalyzer.submitIfIdle(pixelBuffer: inputBuffer, width: width, height: height, verticalSensor: verticalSensor)
            trailSnapshot = poseAnalyzer.latestSnapshot()
        }

        // If grayscale is off and no active overlay is visible, pass through zero-copy.
        guard current > 0.001 || snapshot != nil || !trailSnapshot.isEmpty else { return frame }
        guard let outputBuffer = makeOutputBuffer(width: width, height: height) else { return frame }

        var output = CIImage(cvPixelBuffer: inputBuffer)
        if current > 0.001, let filter = CIFilter(name: "CIColorControls") {
            filter.setValue(output, forKey: kCIInputImageKey)
            filter.setValue(1.0 - current, forKey: kCIInputSaturationKey)
            if let filtered = filter.outputImage {
                output = filtered
            }
        }
        context.render(output, to: outputBuffer, bounds: CGRect(x: 0, y: 0, width: width, height: height), colorSpace: colorSpace)

        if let snapshot {
            drawOverlay(snapshot, mode: mode, alpha: alpha, into: outputBuffer, width: width, height: height)
        } else if !trailSnapshot.isEmpty {
            drawTrail(trailSnapshot, into: outputBuffer, width: width, height: height)
        }

        return VideoFrame(
            dimensions: frame.dimensions,
            rotation: frame.rotation,
            timeStampNs: frame.timeStampNs,
            rtpTimestamp: frame.rtpTimestamp,
            buffer: CVPixelVideoBuffer(pixelBuffer: outputBuffer)
        )
    }

    private func drawOverlay(
        _ snapshot: FaceDetectionSnapshot,
        mode: FaceOverlayMode,
        alpha: Double,
        into buffer: CVPixelBuffer,
        width: Int,
        height: Int
    ) {
        guard CVPixelBufferLockBaseAddress(buffer, []) == kCVReturnSuccess else { return }
        defer { CVPixelBufferUnlockBaseAddress(buffer, []) }
        guard let base = CVPixelBufferGetBaseAddress(buffer) else { return }
        let bitmapInfo = CGImageAlphaInfo.premultipliedFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue
        guard let cg = CGContext(
            data: base,
            width: width,
            height: height,
            bitsPerComponent: 8,
            bytesPerRow: CVPixelBufferGetBytesPerRow(buffer),
            space: colorSpace,
            bitmapInfo: bitmapInfo
        ) else { return }

        let w = CGFloat(width)
        let h = CGFloat(height)
        cg.setAlpha(alpha)

        switch mode {
        case .off, .wristTrail:
            return
        case .landmarks:
            let radius = max(2.0, min(w, h) * 0.006)
            cg.setFillColor(red: 0.1, green: 0.95, blue: 0.65, alpha: 1)
            for p in snapshot.points {
                let rect = CGRect(x: p.x * w - radius, y: p.y * h - radius, width: radius * 2, height: radius * 2)
                cg.fillEllipse(in: rect)
            }
        case .glasses:
            guard let left = snapshot.leftEyeCenter, let right = snapshot.rightEyeCenter else { return }
            let lp = CGPoint(x: left.x * w, y: left.y * h)
            let rp = CGPoint(x: right.x * w, y: right.y * h)
            let dx = rp.x - lp.x
            let dy = rp.y - lp.y
            let eyeDistance = hypot(dx, dy)
            guard eyeDistance > 8 else { return }
            let angle = atan2(dy, dx)
            let center = CGPoint(x: (lp.x + rp.x) * 0.5, y: (lp.y + rp.y) * 0.5)
            let lensW = eyeDistance * 0.72
            let lensH = lensW * 0.62
            let halfSpan = eyeDistance * 0.5
            let strokeW = max(2.0, eyeDistance * 0.06)

            cg.saveGState()
            cg.translateBy(x: center.x, y: center.y)
            cg.rotate(by: angle)
            let leftRect = CGRect(x: -halfSpan - lensW * 0.5, y: -lensH * 0.5, width: lensW, height: lensH)
            let rightRect = CGRect(x: halfSpan - lensW * 0.5, y: -lensH * 0.5, width: lensW, height: lensH)
            let corner = lensH * 0.25

            let leftPath = CGPath(roundedRect: leftRect, cornerWidth: corner, cornerHeight: corner, transform: nil)
            let rightPath = CGPath(roundedRect: rightRect, cornerWidth: corner, cornerHeight: corner, transform: nil)

            cg.setFillColor(red: 0.05, green: 0.1, blue: 0.15, alpha: 0.55)
            cg.addPath(leftPath); cg.fillPath()
            cg.addPath(rightPath); cg.fillPath()

            cg.setStrokeColor(red: 0.0, green: 0.85, blue: 0.78, alpha: 1)
            cg.setLineWidth(strokeW)
            cg.addPath(leftPath); cg.strokePath()
            cg.addPath(rightPath); cg.strokePath()

            cg.move(to: CGPoint(x: leftRect.maxX, y: 0))
            cg.addLine(to: CGPoint(x: rightRect.minX, y: 0))
            cg.strokePath()
            cg.restoreGState()
        }
    }

    private func drawTrail(_ trail: WristTrailSnapshot, into buffer: CVPixelBuffer, width: Int, height: Int) {
        guard CVPixelBufferLockBaseAddress(buffer, []) == kCVReturnSuccess else { return }
        defer { CVPixelBufferUnlockBaseAddress(buffer, []) }
        guard let base = CVPixelBufferGetBaseAddress(buffer) else { return }
        let bitmapInfo = CGImageAlphaInfo.premultipliedFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue
        guard let cg = CGContext(
            data: base,
            width: width,
            height: height,
            bitsPerComponent: 8,
            bytesPerRow: CVPixelBufferGetBytesPerRow(buffer),
            space: colorSpace,
            bitmapInfo: bitmapInfo
        ) else { return }

        let w = CGFloat(width)
        let h = CGFloat(height)
        let scale = max(1.0, min(w, h) / 360.0)
        cg.setLineCap(.round)
        cg.setLineJoin(.round)

        func stroke(_ points: [CGPoint], glow: (CGFloat, CGFloat, CGFloat), core: (CGFloat, CGFloat, CGFloat)) {
            guard !points.isEmpty else { return }
            let pts = points.map { CGPoint(x: $0.x * w, y: $0.y * h) }
            if pts.count == 1 {
                let gr = 9 * scale
                let cr = 4 * scale
                cg.setFillColor(red: glow.0, green: glow.1, blue: glow.2, alpha: 0.5)
                cg.fillEllipse(in: CGRect(x: pts[0].x - gr, y: pts[0].y - gr, width: gr * 2, height: gr * 2))
                cg.setFillColor(red: core.0, green: core.1, blue: core.2, alpha: 0.95)
                cg.fillEllipse(in: CGRect(x: pts[0].x - cr, y: pts[0].y - cr, width: cr * 2, height: cr * 2))
                return
            }

            // Smooth tapered ribbon: quadratic midpoints with progressive width and alpha from tail to tip.
            let count = pts.count
            for i in 1..<count {
                let progress = CGFloat(i) / CGFloat(count - 1)
                let start = (i == 1) ? pts[0] : CGPoint(x: (pts[i - 2].x + pts[i - 1].x) * 0.5, y: (pts[i - 2].y + pts[i - 1].y) * 0.5)
                let end = (i == count - 1) ? pts[i] : CGPoint(x: (pts[i - 1].x + pts[i].x) * 0.5, y: (pts[i - 1].y + pts[i].y) * 0.5)
                let control = pts[i - 1]

                cg.beginPath()
                cg.move(to: start)
                cg.addQuadCurve(to: end, control: control)
                cg.setStrokeColor(red: glow.0, green: glow.1, blue: glow.2, alpha: 0.12 + 0.43 * progress)
                cg.setLineWidth((2.5 + 11.5 * progress) * scale)
                cg.strokePath()

                cg.beginPath()
                cg.move(to: start)
                cg.addQuadCurve(to: end, control: control)
                cg.setStrokeColor(red: core.0, green: core.1, blue: core.2, alpha: 0.25 + 0.75 * progress)
                cg.setLineWidth((1.0 + 3.5 * progress) * scale)
                cg.strokePath()
            }
        }

        stroke(trail.right, glow: (1.0, 0.2, 0.7), core: (1.0, 0.88, 0.96))
        stroke(trail.left, glow: (0.1, 0.85, 1.0), core: (0.88, 0.98, 1.0))
    }

    private func makeOutputBuffer(width: Int, height: Int) -> CVPixelBuffer? {
        let activePool: CVPixelBufferPool? = lock.withLock {
            if let existing = pool, poolWidth == width, poolHeight == height {
                return existing
            }
            let pixelAttributes: [String: Any] = [
                kCVPixelBufferPixelFormatTypeKey as String: Int(kCVPixelFormatType_32BGRA),
                kCVPixelBufferWidthKey as String: width,
                kCVPixelBufferHeightKey as String: height,
                kCVPixelBufferIOSurfacePropertiesKey as String: [:] as [String: Any],
                kCVPixelBufferMetalCompatibilityKey as String: true,
            ]
            let poolAttributes: [String: Any] = [
                kCVPixelBufferPoolMinimumBufferCountKey as String: 3,
            ]
            var created: CVPixelBufferPool?
            let status = CVPixelBufferPoolCreate(
                kCFAllocatorDefault,
                poolAttributes as CFDictionary,
                pixelAttributes as CFDictionary,
                &created
            )
            guard status == kCVReturnSuccess, let created else {
                pool = nil
                poolWidth = 0
                poolHeight = 0
                return nil
            }
            pool = created
            poolWidth = width
            poolHeight = height
            return created
        }

        guard let activePool else { return nil }
        let aux = [kCVPixelBufferPoolAllocationThresholdKey: 6] as CFDictionary
        var buffer: CVPixelBuffer?
        let status = CVPixelBufferPoolCreatePixelBufferWithAuxAttributes(kCFAllocatorDefault, activePool, aux, &buffer)
        guard status == kCVReturnSuccess else { return nil }
        return buffer
    }
}
