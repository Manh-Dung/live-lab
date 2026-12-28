import CoreGraphics
import CoreImage
import CoreVideo
import Foundation
import Vision

struct FaceDetectionSnapshot: Sendable, Equatable {
    let timestampNs: UInt64
    let points: [CGPoint]
    let leftEyeCenter: CGPoint?
    let rightEyeCenter: CGPoint?
}

final class FaceOverlayAnalyzer: @unchecked Sendable {
    static let minIntervalNs: UInt64 = 100_000_000
    static let holdDurationNs: UInt64 = 150_000_000
    static let fadeDurationNs: UInt64 = 350_000_000
    private static let maxAnalysisDimension: CGFloat = 256

    private let queue = DispatchQueue(label: "com.livelab.face-ai", qos: .userInitiated)
    private let ciContext = CIContext(options: [.cacheIntermediates: false])
    private let lock = NSLock()
    private var intervalNs: UInt64 = minIntervalNs
    private var isBusy = false
    private var lastSubmitNs: UInt64 = 0
    private var generation: UInt64 = 0
    private var latest: FaceDetectionSnapshot?

    static func fadeAlpha(nowNs: UInt64, detectedAtNs: UInt64) -> Double {
        guard nowNs >= detectedAtNs else { return 1 }
        let age = nowNs - detectedAtNs
        if age <= holdDurationNs { return 1 }
        let fadeElapsed = age - holdDurationNs
        if fadeElapsed >= fadeDurationNs { return 0 }
        return 1.0 - (Double(fadeElapsed) / Double(fadeDurationNs))
    }

    func setMinIntervalNs(_ value: UInt64) {
        lock.withLock { intervalNs = value }
    }

    func latestSnapshot() -> FaceDetectionSnapshot? {
        lock.withLock { latest }
    }

    func reset() {
        lock.withLock {
            generation &+= 1
            latest = nil
            lastSubmitNs = 0
        }
    }

    func submitIfIdle(pixelBuffer: CVPixelBuffer, width: Int, height: Int) {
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
            lock.withLock { isBusy = false }
            return
        }

        queue.async { [weak self] in
            guard let self else { return }
            let result = Self.detect(in: cgImage, timestampNs: now)
            self.lock.withLock {
                if self.generation == token {
                    self.latest = result
                }
                self.isBusy = false
            }
        }
    }

    private static func detect(in cgImage: CGImage, timestampNs: UInt64) -> FaceDetectionSnapshot? {
        let request = VNDetectFaceLandmarksRequest()
        let handler = VNImageRequestHandler(cgImage: cgImage, orientation: .up)
        do {
            try handler.perform([request])
        } catch {
            return nil
        }
        guard let face = request.results?.first,
              let landmarks = face.landmarks
        else { return nil }

        let box = face.boundingBox
        func map(_ point: CGPoint) -> CGPoint {
            CGPoint(
                x: box.origin.x + point.x * box.size.width,
                y: box.origin.y + point.y * box.size.height
            )
        }

        var points: [CGPoint] = []
        if let all = landmarks.allPoints {
            points = all.normalizedPoints.map(map)
        }
        let leftCenter = center(of: landmarks.leftEye, map: map)
        let rightCenter = center(of: landmarks.rightEye, map: map)
        return FaceDetectionSnapshot(
            timestampNs: timestampNs,
            points: points,
            leftEyeCenter: leftCenter,
            rightEyeCenter: rightCenter
        )
    }

    private static func center(of region: VNFaceLandmarkRegion2D?, map: (CGPoint) -> CGPoint) -> CGPoint? {
        guard let pts = region?.normalizedPoints, !pts.isEmpty else { return nil }
        var sumX: CGFloat = 0
        var sumY: CGFloat = 0
        for p in pts {
            let mapped = map(p)
            sumX += mapped.x
            sumY += mapped.y
        }
        let count = CGFloat(pts.count)
        return CGPoint(x: sumX / count, y: sumY / count)
    }
}
