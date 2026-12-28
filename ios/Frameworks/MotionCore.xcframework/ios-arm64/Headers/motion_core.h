#ifndef LIVELAB_MOTION_CORE_H
#define LIVELAB_MOTION_CORE_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/**
 * Smooths a batch of wrist coordinates using Live Lab's Rust motion-core filter.
 *
 * Returns the number of processed samples on success (>= 0),
 * -1 on invalid input (null pointer when len > 0 or len > INT32_MAX),
 * -2 on unexpected panic inside Rust.
 */
int32_t livelab_motion_smooth_batch(
    size_t len,
    const int64_t *timestamps_ms,
    const float *xs,
    const float *ys,
    const float *confidences,
    float *out_xs,
    float *out_ys,
    uint8_t *out_valid,
    uint8_t *out_break
);

#ifdef __cplusplus
}
#endif

#endif /* LIVELAB_MOTION_CORE_H */
