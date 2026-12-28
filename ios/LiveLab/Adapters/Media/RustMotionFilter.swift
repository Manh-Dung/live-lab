import Foundation
import MotionCore

struct MotionFilteredSample: Equatable, Sendable {
    let x: Float
    let y: Float
    let valid: Bool
    let breakTrail: Bool
}

enum RustMotionFilterError: Error, Equatable {
    case lengthMismatch
    case nativeFailure(Int32)
}

enum RustMotionFilter {
    static func smoothBatch(
        timestampsMs: [Int64],
        xs: [Float],
        ys: [Float],
        confidences: [Float]
    ) throws -> [MotionFilteredSample] {
        let count = timestampsMs.count
        guard xs.count == count, ys.count == count, confidences.count == count else {
            throw RustMotionFilterError.lengthMismatch
        }
        if count == 0 {
            return []
        }

        var outXs = [Float](repeating: 0, count: count)
        var outYs = [Float](repeating: 0, count: count)
        var outValid = [UInt8](repeating: 0, count: count)
        var outBreak = [UInt8](repeating: 0, count: count)

        let processed: Int32 = timestampsMs.withUnsafeBufferPointer { tsPtr in
            xs.withUnsafeBufferPointer { xPtr in
                ys.withUnsafeBufferPointer { yPtr in
                    confidences.withUnsafeBufferPointer { cPtr in
                        outXs.withUnsafeMutableBufferPointer { oxPtr in
                            outYs.withUnsafeMutableBufferPointer { oyPtr in
                                outValid.withUnsafeMutableBufferPointer { ovPtr in
                                    outBreak.withUnsafeMutableBufferPointer { obPtr in
                                        livelab_motion_smooth_batch(
                                            count,
                                            tsPtr.baseAddress,
                                            xPtr.baseAddress,
                                            yPtr.baseAddress,
                                            cPtr.baseAddress,
                                            oxPtr.baseAddress,
                                            oyPtr.baseAddress,
                                            ovPtr.baseAddress,
                                            obPtr.baseAddress
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        guard processed == Int32(count) else {
            throw RustMotionFilterError.nativeFailure(processed)
        }

        return (0..<count).map { index in
            MotionFilteredSample(
                x: outXs[index],
                y: outYs[index],
                valid: outValid[index] != 0,
                breakTrail: outBreak[index] != 0
            )
        }
    }
}
