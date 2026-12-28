import CoreImage
import CoreVideo
import Foundation
import LiveKit

final class GrayscaleVideoProcessor: NSObject, VideoProcessor, @unchecked Sendable {
    private let lock = NSLock()
    private let context = CIContext(options: [.cacheIntermediates: false])
    private let colorSpace = CGColorSpaceCreateDeviceRGB()
    private var _intensity: Double = 0
    private var pool: CVPixelBufferPool?
    private var poolWidth = 0
    private var poolHeight = 0

    var intensity: Double {
        lock.withLock { _intensity }
    }

    func setIntensity(_ value: Double) {
        let clamped = min(max(value, 0), 1)
        lock.withLock { _intensity = clamped }
    }

    func reset() {
        lock.withLock {
            pool = nil
            poolWidth = 0
            poolHeight = 0
        }
    }

    func process(frame: VideoFrame) -> VideoFrame? {
        let current = intensity
        guard current > 0.001 else { return frame }
        guard let inputBuffer = frame.toCVPixelBuffer() else { return frame }

        let width = CVPixelBufferGetWidth(inputBuffer)
        let height = CVPixelBufferGetHeight(inputBuffer)
        guard width > 0, height > 0,
              let outputBuffer = makeOutputBuffer(width: width, height: height)
        else { return frame }

        let input = CIImage(cvPixelBuffer: inputBuffer)
        guard let filter = CIFilter(name: "CIColorControls") else { return frame }
        filter.setValue(input, forKey: kCIInputImageKey)
        filter.setValue(1.0 - current, forKey: kCIInputSaturationKey)
        guard let output = filter.outputImage else { return frame }

        context.render(output, to: outputBuffer, bounds: input.extent, colorSpace: colorSpace)
        return VideoFrame(
            dimensions: frame.dimensions,
            rotation: frame.rotation,
            timeStampNs: frame.timeStampNs,
            rtpTimestamp: frame.rtpTimestamp,
            buffer: CVPixelVideoBuffer(pixelBuffer: outputBuffer)
        )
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
