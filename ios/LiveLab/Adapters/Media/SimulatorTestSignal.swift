#if targetEnvironment(simulator)
import AVFoundation
import CoreGraphics
import CoreVideo
import LiveKit

actor SimulatorTestSignal {
    static let width = 320
    static let height = 480
    static let fps = 15

    private static let sampleRate = 48_000
    private static let chunkSize = 480
    private let audioFormat: AVAudioFormat
    private let videoPool: CVPixelBufferPool
    private let clock = ContinuousClock()
    private var videoTask: Task<Void, Never>?
    private var audioTask: Task<Void, Never>?
    private var audioOffset = 0
    private var stopped = false

    init() throws {
        let attributes = [
            kCVPixelBufferWidthKey: Self.width,
            kCVPixelBufferHeightKey: Self.height,
            kCVPixelBufferPixelFormatTypeKey: Int(kCVPixelFormatType_32BGRA),
            kCVPixelBufferCGImageCompatibilityKey: true,
            kCVPixelBufferCGBitmapContextCompatibilityKey: true,
        ] as CFDictionary
        var pool: CVPixelBufferPool?
        let result = CVPixelBufferPoolCreate(nil, nil, attributes, &pool)
        guard result == kCVReturnSuccess, let pool,
              let audioFormat = AVAudioFormat(standardFormatWithSampleRate: Double(Self.sampleRate), channels: 1)
        else { throw SessionFailure.preview }
        videoPool = pool
        self.audioFormat = audioFormat
    }

    func startVideo(_ capturer: BufferCapturer) throws {
        guard !stopped else { throw CancellationError() }
        guard let firstFrame = drawFrame(elapsed: 0) else { throw SessionFailure.preview }
        capturer.capture(firstFrame)
        let origin = clock.now
        videoTask = Task { [weak self] in
            let interval = Duration.nanoseconds(1_000_000_000 / Self.fps)
            await self?.runEvery(interval) { signal in
                let duration = origin.duration(to: signal.clock.now).components
                let elapsed = Double(duration.seconds) + Double(duration.attoseconds) / 1e18
                if let frame = signal.drawFrame(elapsed: elapsed) {
                    capturer.capture(frame)
                }
            }
        }
    }

    func startAudio() throws {
        guard !stopped else { throw CancellationError() }
        audioTask = Task { [weak self] in
            await self?.runEvery(.milliseconds(10)) { signal in
                signal.sendAudio(offset: signal.audioOffset)
                signal.audioOffset = (signal.audioOffset + Self.chunkSize) % Self.sampleRate
            }
        }
    }

    func stop() {
        stopped = true
        videoTask?.cancel()
        audioTask?.cancel()
        videoTask = nil
        audioTask = nil
    }

    private func runEvery(_ interval: Duration, send: @Sendable (isolated SimulatorTestSignal) -> Void) async {
        var deadline = clock.now.advanced(by: interval)
        while !Task.isCancelled {
            do { try await clock.sleep(until: deadline) } catch { return }
            guard !Task.isCancelled else { return }
            send(self)
            deadline = deadline.advanced(by: interval)
            if deadline < clock.now {
                deadline = clock.now.advanced(by: interval)
            }
        }
    }

    private func drawFrame(elapsed: Double) -> CVPixelBuffer? {
        let limit = [kCVPixelBufferPoolAllocationThresholdKey: 6] as CFDictionary
        var buffer: CVPixelBuffer?
        guard CVPixelBufferPoolCreatePixelBufferWithAuxAttributes(nil, videoPool, limit, &buffer) == kCVReturnSuccess,
              let buffer, CVPixelBufferLockBaseAddress(buffer, []) == kCVReturnSuccess
        else { return nil }
        defer { CVPixelBufferUnlockBaseAddress(buffer, []) }

        let width = Self.width
        let height = Self.height
        let bitmapInfo = CGBitmapInfo.byteOrder32Little.rawValue | CGImageAlphaInfo.noneSkipFirst.rawValue
        guard let context = CGContext(
            data: CVPixelBufferGetBaseAddress(buffer), width: width, height: height,
            bitsPerComponent: 8, bytesPerRow: CVPixelBufferGetBytesPerRow(buffer),
            space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: bitmapInfo
        ) else { return nil }

        let colors: [(CGFloat, CGFloat, CGFloat)] = [(0.13, 0.31, 0.75), (0.08, 0.56, 0.55), (0.73, 0.19, 0.41), (0.82, 0.47, 0.10)]
        let barWidth = width / colors.count
        for (index, color) in colors.enumerated() {
            context.setFillColor(red: color.0, green: color.1, blue: color.2, alpha: 1)
            context.fill(CGRect(x: index * barWidth, y: 0, width: barWidth, height: height))
        }

        let progress = elapsed.truncatingRemainder(dividingBy: 2) / 2
        let squareSize = 54
        let x = Int(progress * Double(width - squareSize))
        let y = height / 2 + Int(sin(elapsed * .pi) * 120)
        context.setFillColor(gray: 1, alpha: 1)
        context.fill(CGRect(x: x, y: y, width: squareSize, height: squareSize))
        return buffer
    }

    private func sendAudio(offset: Int) {
        let count = AVAudioFrameCount(Self.chunkSize)
        guard let buffer = AVAudioPCMBuffer(pcmFormat: audioFormat, frameCapacity: count),
              let samples = buffer.floatChannelData?[0]
        else { return }
        buffer.frameLength = count

        // A 140 ms diagnostic tone with 5 ms fades, repeated every second.
        let duration = 6_720
        let fade = 240.0
        for index in 0..<Self.chunkSize {
            let sample = offset + index
            let envelope = max(0, min(1, Double(sample) / fade, Double(duration - sample) / fade))
            let phase = 2 * Double.pi * 880 * Double(sample) / Double(Self.sampleRate)
            samples[index] = Float(0.25 * envelope * sin(phase))
        }
        AudioManager.shared.mixer.capture(appAudio: buffer)
    }
}
#endif
