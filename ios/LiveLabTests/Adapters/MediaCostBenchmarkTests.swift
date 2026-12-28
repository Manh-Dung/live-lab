import CoreGraphics
import CoreImage
import CoreVideo
import Foundation
import LiveKit
import Testing
import Vision
@testable import LiveLab

struct MediaCostBenchmarkTests {
    private static func makePixelBuffer(width: Int, height: Int) -> CVPixelBuffer {
        var buffer: CVPixelBuffer?
        let attrs: [CFString: Any] = [
            kCVPixelBufferCGImageCompatibilityKey: true,
            kCVPixelBufferCGBitmapContextCompatibilityKey: true,
            kCVPixelBufferIOSurfacePropertiesKey: [:] as [CFString: Any],
            kCVPixelBufferMetalCompatibilityKey: true,
        ]
        CVPixelBufferCreate(
            kCFAllocatorDefault,
            width,
            height,
            kCVPixelFormatType_32BGRA,
            attrs as CFDictionary,
            &buffer
        )
        let pixelBuffer = buffer!
        CVPixelBufferLockBaseAddress(pixelBuffer, [])
        if let base = CVPixelBufferGetBaseAddress(pixelBuffer) {
            let bytesPerRow = CVPixelBufferGetBytesPerRow(pixelBuffer)
            let ptr = base.assumingMemoryBound(to: UInt8.self)
            for y in 0..<height {
                let row = ptr + y * bytesPerRow
                let g = UInt8((y * 255) / max(height - 1, 1))
                for x in 0..<width {
                    let i = x * 4
                    row[i] = 64
                    row[i + 1] = g
                    row[i + 2] = 200
                    row[i + 3] = 255
                }
            }
        }
        CVPixelBufferUnlockBaseAddress(pixelBuffer, [])
        return pixelBuffer
    }

    private static func statsMs(_ values: [Double]) -> (p50: Double, p95: Double, avg: Double) {
        let sorted = values.sorted()
        let p50 = sorted[sorted.count / 2]
        let p95 = sorted[Int(Double(sorted.count) * 0.95)]
        let avg = values.reduce(0, +) / Double(values.count)
        return (p50, p95, avg)
    }

    @Test
    func stage3GrayscalePassthroughVsFullCost() {
        let width = 720
        let height = 1280
        let pixelBuffer = Self.makePixelBuffer(width: width, height: height)
        let frame = VideoFrame(
            dimensions: Dimensions(width: Int32(width), height: Int32(height)),
            rotation: ._0,
            timeStampNs: 0,
            buffer: CVPixelVideoBuffer(pixelBuffer: pixelBuffer)
        )

        let processor = GrayscaleVideoProcessor()
        let warmup = 10
        let iterations = 60

        // 0% passthrough
        processor.setIntensity(0)
        for _ in 0..<warmup { _ = processor.process(frame: frame) }
        var passTimes: [Double] = []
        passTimes.reserveCapacity(iterations)
        for _ in 0..<iterations {
            let t0 = DispatchTime.now().uptimeNanoseconds
            let out = processor.process(frame: frame)
            let t1 = DispatchTime.now().uptimeNanoseconds
            #expect(out != nil)
            passTimes.append(Double(t1 - t0) / 1_000_000.0)
        }

        // 100% grayscale Core Image
        processor.setIntensity(1.0)
        for _ in 0..<warmup { _ = processor.process(frame: frame) }
        var grayTimes: [Double] = []
        grayTimes.reserveCapacity(iterations)
        for _ in 0..<iterations {
            let t0 = DispatchTime.now().uptimeNanoseconds
            let out = processor.process(frame: frame)
            let t1 = DispatchTime.now().uptimeNanoseconds
            #expect(out != nil)
            grayTimes.append(Double(t1 - t0) / 1_000_000.0)
        }

        let p = Self.statsMs(passTimes)
        let g = Self.statsMs(grayTimes)
        print(
            String(
                format: "Stage3Bench %dx%d pass_p50=%.3fms pass_p95=%.3fms pass_avg=%.3fms gray_p50=%.3fms gray_p95=%.3fms gray_avg=%.3fms",
                width, height, p.p50, p.p95, p.avg, g.p50, g.p95, g.avg
            )
        )
        #expect(g.p50 > p.p50)
    }

    @Test
    func stage5VisionFaceInferenceVsCoreImageDownscale() throws {
        let width = 720
        let height = 1280
        let pixelBuffer = Self.makePixelBuffer(width: width, height: height)
        let ciContext = CIContext(options: [.cacheIntermediates: false])
        let ciImage = CIImage(cvPixelBuffer: pixelBuffer)
        let scale: CGFloat = 256.0 / CGFloat(max(width, height))
        let scaled = ciImage.transformed(by: CGAffineTransform(scaleX: scale, y: scale))
        let cgImage = ciContext.createCGImage(scaled, from: scaled.extent)!

        let warmup = 5
        let iterations = 30

        // Downscale + createCGImage cost (runs on video thread before handing to Vision queue)
        for _ in 0..<warmup { _ = ciContext.createCGImage(scaled, from: scaled.extent) }
        var downscaleTimes: [Double] = []
        downscaleTimes.reserveCapacity(iterations)
        for _ in 0..<iterations {
            let t0 = DispatchTime.now().uptimeNanoseconds
            let out = ciContext.createCGImage(scaled, from: scaled.extent)
            let t1 = DispatchTime.now().uptimeNanoseconds
            #expect(out != nil)
            downscaleTimes.append(Double(t1 - t0) / 1_000_000.0)
        }

        // Vision VNDetectFaceLandmarksRequest inference cost (runs on com.livelab.face-ai queue)
        for _ in 0..<warmup {
            let req = VNDetectFaceLandmarksRequest()
            try VNImageRequestHandler(cgImage: cgImage, orientation: .up).perform([req])
        }
        var visionTimes: [Double] = []
        visionTimes.reserveCapacity(iterations)
        for _ in 0..<iterations {
            let req = VNDetectFaceLandmarksRequest()
            let t0 = DispatchTime.now().uptimeNanoseconds
            try VNImageRequestHandler(cgImage: cgImage, orientation: .up).perform([req])
            let t1 = DispatchTime.now().uptimeNanoseconds
            visionTimes.append(Double(t1 - t0) / 1_000_000.0)
        }

        let d = Self.statsMs(downscaleTimes)
        let v = Self.statsMs(visionTimes)
        print(
            String(
                format: "Stage5Bench %dx%d->%dx%d downscale_p50=%.3fms downscale_p95=%.3fms vision_p50=%.3fms vision_p95=%.3fms",
                width, height, cgImage.width, cgImage.height, d.p50, d.p95, v.p50, v.p95
            )
        )
        #expect(v.p50 > 0)
    }
}
