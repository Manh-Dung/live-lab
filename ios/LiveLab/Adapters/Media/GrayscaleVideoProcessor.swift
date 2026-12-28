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
    private var _intensity: Double = 0
    private var _faceOverlayMode: FaceOverlayMode = .off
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
        if mode == .off {
            faceAnalyzer.reset()
        }
    }

    func reset() {
        faceAnalyzer.reset()
        lock.withLock {
            pool = nil
            poolWidth = 0
            poolHeight = 0
        }
    }

    func process(frame: VideoFrame) -> VideoFrame? {
        let (current, mode) = lock.withLock { (_intensity, _faceOverlayMode) }
        guard current > 0.001 || mode != .off else { return frame }
        guard let inputBuffer = frame.toCVPixelBuffer() else { return frame }

        let width = CVPixelBufferGetWidth(inputBuffer)
        let height = CVPixelBufferGetHeight(inputBuffer)
        guard width > 0, height > 0 else { return frame }

        var snapshot: FaceDetectionSnapshot?
        var alpha: Double = 0
        if mode != .off {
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
        }

        // If grayscale is off and no active face overlay is visible, pass through zero-copy.
        guard current > 0.001 || snapshot != nil else { return frame }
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
        case .off:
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
