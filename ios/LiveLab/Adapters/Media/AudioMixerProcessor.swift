import Foundation
import LiveKit

enum AudioMixMath {
    static let defaultSampleRate = 48_000
    static let fullScale: Float = 32_767
    static let maxSample: Float = 32_767
    static let frequencies: [Double] = [220.0, 277.18, 329.63]

    /// Precomputes a normalized A-major chord loop (220 / 277.18 / 329.63 Hz) in [-1, 1].
    static func buildToneLoop(sampleRate: Int = defaultSampleRate, durationSeconds: Double = 1.0) -> [Float] {
        let count = max(1, Int(Double(sampleRate) * durationSeconds))
        let amplitude: Double = 0.28 / Double(frequencies.count)
        return (0..<count).map { i in
            let t = Double(i) / Double(sampleRate)
            var sum = 0.0
            for f in frequencies {
                sum += sin(2.0 * .pi * f * t)
            }
            return Float(sum * amplitude)
        }
    }

    /// Lock-free, allocation-free in-place planar sub-band mix.
    /// Applies micGain across all frames and adds the tone loop only to band 0 to avoid aliasing.
    static func mixPlanarChannel(
        _ samples: UnsafeMutablePointer<Float>,
        frames: Int,
        framesPerBand: Int,
        toneLoop: UnsafeBufferPointer<Float>,
        cursor: inout Double,
        micGain: Float,
        musicGain: Float
    ) {
        let loopCount = toneLoop.count
        guard frames > 0, loopCount > 0 else { return }
        let band0End = min(frames, max(0, framesPerBand))
        let musicScale = musicGain * fullScale
        // Each WebRTC audio callback spans 10 ms (100 callbacks/sec). Match band 0 sample rate exactly.
        let band0Rate = Double(max(1, band0End)) * 100.0
        let step = Double(defaultSampleRate) / band0Rate
        let loopLen = Double(loopCount)

        for i in 0..<band0End {
            let idx = Int(cursor) % loopCount
            let mixed = samples[i] * micGain + toneLoop[idx] * musicScale
            samples[i] = min(max(mixed, -maxSample), maxSample)
            cursor += step
            if cursor >= loopLen { cursor -= loopLen }
        }
        if band0End < frames {
            for i in band0End..<frames {
                let scaled = samples[i] * micGain
                samples[i] = min(max(scaled, -maxSample), maxSample)
            }
        }
    }
}

final class AudioMixerProcessor: NSObject, AudioCustomProcessingDelegate, @unchecked Sendable {
    var audioProcessingName: String { "livelab_audio_mixer" }

    // Precomputed immutable tone buffer; zero allocation in audioProcessingProcess.
    private let toneLoop: [Float] = AudioMixMath.buildToneLoop()
    private var cursor: Double = 0
    private var sampleRate = AudioMixMath.defaultSampleRate

    // Aligned 32-bit Float reads/writes are lock-free on ARM64; never lock inside audio callback.
    private var _micGain: Float = 1.0
    private var _musicGain: Float = 0.0

    func setMix(micGain: Double, musicGain: Double) {
        _micGain = Float(min(max(micGain, 0), 1))
        _musicGain = Float(min(max(musicGain, 0), 1))
    }

    func reset() {
        cursor = 0
    }

    func audioProcessingInitialize(sampleRate sampleRateHz: Int, channels _: Int) {
        sampleRate = sampleRateHz
        cursor = 0
    }

    func audioProcessingProcess(audioBuffer: LKAudioBuffer) {
        let channels = audioBuffer.channels
        let frames = audioBuffer.frames
        let framesPerBand = audioBuffer.framesPerBand
        guard channels > 0, frames > 0 else { return }

        let mic = _micGain
        let music = _musicGain
        if mic == 1.0 && music == 0.0 { return }

        let startCursor = cursor
        let baseBand0 = max(0, min(frames, framesPerBand))

        toneLoop.withUnsafeBufferPointer { loop in
            for ch in 0..<channels {
                var chCursor = startCursor
                let raw = audioBuffer.rawBuffer(forChannel: ch)
                AudioMixMath.mixPlanarChannel(
                    raw,
                    frames: frames,
                    framesPerBand: baseBand0,
                    toneLoop: loop,
                    cursor: &chCursor,
                    micGain: mic,
                    musicGain: music
                )
                if ch == 0 { cursor = chCursor }
            }
        }
    }

    func audioProcessingRelease() {
        cursor = 0
    }
}
