#[derive(Debug, Clone, Copy, PartialEq)]
pub struct WristFilterConfig {
    pub min_confidence: f32,
    pub max_gap_ms: i64,
    pub base_alpha: f32,
    pub speed_gain: f32,
}

impl Default for WristFilterConfig {
    fn default() -> Self {
        Self {
            min_confidence: 0.5,
            max_gap_ms: 260,
            base_alpha: 0.25,
            speed_gain: 0.15,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct FilteredPoint {
    pub x: f32,
    pub y: f32,
    pub valid: bool,
    pub break_trail: bool,
}

#[derive(Debug, Clone, Default)]
pub struct WristSmoother {
    config: WristFilterConfig,
    has_prev: bool,
    prev_ts_ms: i64,
    prev_x: f32,
    prev_y: f32,
}

impl WristSmoother {
    pub fn new(config: WristFilterConfig) -> Self {
        Self {
            config,
            has_prev: false,
            prev_ts_ms: 0,
            prev_x: 0.0,
            prev_y: 0.0,
        }
    }

    pub fn reset(&mut self) {
        self.has_prev = false;
        self.prev_ts_ms = 0;
        self.prev_x = 0.0;
        self.prev_y = 0.0;
    }

    pub fn push(&mut self, timestamp_ms: i64, x: f32, y: f32, confidence: f32) -> FilteredPoint {
        if !x.is_finite()
            || !y.is_finite()
            || !confidence.is_finite()
            || confidence < self.config.min_confidence
        {
            self.reset();
            return FilteredPoint {
                x: 0.0,
                y: 0.0,
                valid: false,
                break_trail: true,
            };
        }

        if !self.has_prev {
            self.has_prev = true;
            self.prev_ts_ms = timestamp_ms;
            self.prev_x = x;
            self.prev_y = y;
            return FilteredPoint {
                x,
                y,
                valid: true,
                break_trail: true,
            };
        }

        let dt_ms = timestamp_ms - self.prev_ts_ms;
        if dt_ms <= 0 {
            return FilteredPoint {
                x: self.prev_x,
                y: self.prev_y,
                valid: true,
                break_trail: false,
            };
        }

        if dt_ms > self.config.max_gap_ms {
            self.prev_ts_ms = timestamp_ms;
            self.prev_x = x;
            self.prev_y = y;
            return FilteredPoint {
                x,
                y,
                valid: true,
                break_trail: true,
            };
        }

        let dt_sec = (dt_ms as f32) / 1000.0;
        let dx = x - self.prev_x;
        let dy = y - self.prev_y;
        let speed = (dx * dx + dy * dy).sqrt() / dt_sec;
        let alpha = (self.config.base_alpha + speed * self.config.speed_gain)
            .clamp(self.config.base_alpha, 0.95);

        let nx = self.prev_x + alpha * dx;
        let ny = self.prev_y + alpha * dy;
        self.prev_ts_ms = timestamp_ms;
        self.prev_x = nx;
        self.prev_y = ny;

        FilteredPoint {
            x: nx,
            y: ny,
            valid: true,
            break_trail: false,
        }
    }
}

/// Processes a batch of wrist coordinates from parallel slices.
/// Returns `Err(())` if slice lengths do not match.
pub fn smooth_batch_slices(
    config: WristFilterConfig,
    timestamps_ms: &[i64],
    xs: &[f32],
    ys: &[f32],
    confidences: &[f32],
    out_xs: &mut [f32],
    out_ys: &mut [f32],
    out_valid: &mut [u8],
    out_break: &mut [u8],
) -> Result<usize, ()> {
    let n = timestamps_ms.len();
    if xs.len() != n
        || ys.len() != n
        || confidences.len() != n
        || out_xs.len() != n
        || out_ys.len() != n
        || out_valid.len() != n
        || out_break.len() != n
    {
        return Err(());
    }

    let mut smoother = WristSmoother::new(config);
    for i in 0..n {
        let p = smoother.push(timestamps_ms[i], xs[i], ys[i], confidences[i]);
        out_xs[i] = p.x;
        out_ys[i] = p.y;
        out_valid[i] = u8::from(p.valid);
        out_break[i] = u8::from(p.break_trail);
    }
    Ok(n)
}

pub const MOTION_ERR_INVALID_INPUT: i32 = -1;
pub const MOTION_ERR_PANIC: i32 = -2;

/// C ABI entrypoint for iOS/Swift (and other native callers) to smooth a batch of wrist coordinates.
///
/// # Safety
/// When `len > 0`, all pointer arguments must be valid, non-null, properly aligned buffers of at least
/// `len` elements, and output buffers must not overlap input buffers.
#[no_mangle]
pub unsafe extern "C" fn livelab_motion_smooth_batch(
    len: usize,
    timestamps_ms: *const i64,
    xs: *const f32,
    ys: *const f32,
    confidences: *const f32,
    out_xs: *mut f32,
    out_ys: *mut f32,
    out_valid: *mut u8,
    out_break: *mut u8,
) -> i32 {
    if len == 0 {
        return 0;
    }
    if len > (i32::MAX as usize)
        || timestamps_ms.is_null()
        || xs.is_null()
        || ys.is_null()
        || confidences.is_null()
        || out_xs.is_null()
        || out_ys.is_null()
        || out_valid.is_null()
        || out_break.is_null()
    {
        return MOTION_ERR_INVALID_INPUT;
    }

    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        // SAFETY: Caller guarantees non-null, aligned, non-overlapping buffers of length `len`.
        let ts = std::slice::from_raw_parts(timestamps_ms, len);
        let x_in = std::slice::from_raw_parts(xs, len);
        let y_in = std::slice::from_raw_parts(ys, len);
        let c_in = std::slice::from_raw_parts(confidences, len);
        let x_out = std::slice::from_raw_parts_mut(out_xs, len);
        let y_out = std::slice::from_raw_parts_mut(out_ys, len);
        let v_out = std::slice::from_raw_parts_mut(out_valid, len);
        let b_out = std::slice::from_raw_parts_mut(out_break, len);

        smooth_batch_slices(
            WristFilterConfig::default(),
            ts,
            x_in,
            y_in,
            c_in,
            x_out,
            y_out,
            v_out,
            b_out,
        )
        .map(|n| n as i32)
        .unwrap_or(MOTION_ERR_INVALID_INPUT)
    }));

    result.unwrap_or(MOTION_ERR_PANIC)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn approx(a: f32, b: f32) {
        assert!((a - b).abs() < 1e-5, "expected {b}, got {a}");
    }

    #[test]
    fn stationary_point_stays_steady_and_breaks_only_first() {
        let ts = [0, 33, 66, 99];
        let xs = [0.5, 0.5, 0.5, 0.5];
        let ys = [0.4, 0.4, 0.4, 0.4];
        let conf = [0.9, 0.9, 0.9, 0.9];
        let mut ox = [0.0; 4];
        let mut oy = [0.0; 4];
        let mut ov = [0u8; 4];
        let mut ob = [0u8; 4];

        let n = smooth_batch_slices(
            WristFilterConfig::default(),
            &ts,
            &xs,
            &ys,
            &conf,
            &mut ox,
            &mut oy,
            &mut ov,
            &mut ob,
        )
        .unwrap();
        assert_eq!(n, 4);
        assert_eq!(ov, [1, 1, 1, 1]);
        assert_eq!(ob, [1, 0, 0, 0]);
        for i in 0..4 {
            approx(ox[i], 0.5);
            approx(oy[i], 0.4);
        }
    }

    #[test]
    fn rapid_direction_change_responds_faster_than_base_alpha() {
        let mut s = WristSmoother::new(WristFilterConfig::default());
        let _ = s.push(0, 0.2, 0.2, 0.95);
        let p = s.push(33, 0.8, 0.2, 0.95);
        assert!(p.valid);
        assert!(!p.break_trail);
        // With base_alpha=0.25 alone, x would be 0.35. High speed pushes it much closer to 0.8.
        assert!(p.x > 0.7, "expected responsive step, got {}", p.x);
    }

    #[test]
    fn low_confidence_and_invalid_values_reset_and_break_trail() {
        let mut s = WristSmoother::new(WristFilterConfig::default());
        let p0 = s.push(0, 0.3, 0.3, 0.9);
        assert!(p0.valid && p0.break_trail);

        let p1 = s.push(33, 0.4, 0.4, 0.2);
        assert!(!p1.valid && p1.break_trail);

        let p2 = s.push(66, 0.7, 0.7, 0.9);
        assert!(p2.valid && p2.break_trail);
        approx(p2.x, 0.7);

        let p3 = s.push(99, f32::NAN, 0.7, 0.9);
        assert!(!p3.valid && p3.break_trail);
    }

    #[test]
    fn duplicate_timestamp_keeps_previous_filtered_value() {
        let mut s = WristSmoother::new(WristFilterConfig::default());
        let _ = s.push(100, 0.2, 0.2, 0.9);
        let dup = s.push(100, 0.9, 0.9, 0.9);
        assert!(dup.valid && !dup.break_trail);
        approx(dup.x, 0.2);
        approx(dup.y, 0.2);
    }

    #[test]
    fn large_timestamp_gap_breaks_trail() {
        let mut s = WristSmoother::new(WristFilterConfig::default());
        let _ = s.push(0, 0.1, 0.1, 0.9);
        let p = s.push(500, 0.9, 0.8, 0.9);
        assert!(p.valid && p.break_trail);
        approx(p.x, 0.9);
        approx(p.y, 0.8);
    }

    #[test]
    fn mismatched_slice_lengths_return_err() {
        let mut ox = [0.0; 2];
        let mut oy = [0.0; 2];
        let mut ov = [0u8; 2];
        let mut ob = [0u8; 2];
        let res = smooth_batch_slices(
            WristFilterConfig::default(),
            &[0, 33],
            &[0.1],
            &[0.1, 0.2],
            &[0.9, 0.9],
            &mut ox,
            &mut oy,
            &mut ov,
            &mut ob,
        );
        assert!(res.is_err());
    }

    #[test]
    fn c_abi_handles_empty_null_and_valid_batch() {
        let ts = [0i64, 33, 66];
        let xs = [0.2f32, 0.2, 0.8];
        let ys = [0.3f32, 0.3, 0.3];
        let cs = [0.9f32, 0.9, 0.9];
        let mut ox = [0.0f32; 3];
        let mut oy = [0.0f32; 3];
        let mut ov = [0u8; 3];
        let mut ob = [0u8; 3];

        unsafe {
            assert_eq!(
                livelab_motion_smooth_batch(
                    0,
                    std::ptr::null(),
                    std::ptr::null(),
                    std::ptr::null(),
                    std::ptr::null(),
                    std::ptr::null_mut(),
                    std::ptr::null_mut(),
                    std::ptr::null_mut(),
                    std::ptr::null_mut(),
                ),
                0
            );
            assert_eq!(
                livelab_motion_smooth_batch(
                    1,
                    std::ptr::null(),
                    xs.as_ptr(),
                    ys.as_ptr(),
                    cs.as_ptr(),
                    ox.as_mut_ptr(),
                    oy.as_mut_ptr(),
                    ov.as_mut_ptr(),
                    ob.as_mut_ptr(),
                ),
                MOTION_ERR_INVALID_INPUT
            );
            let n = livelab_motion_smooth_batch(
                3,
                ts.as_ptr(),
                xs.as_ptr(),
                ys.as_ptr(),
                cs.as_ptr(),
                ox.as_mut_ptr(),
                oy.as_mut_ptr(),
                ov.as_mut_ptr(),
                ob.as_mut_ptr(),
            );
            assert_eq!(n, 3);
            assert_eq!(ov, [1, 1, 1]);
            assert_eq!(ob, [1, 0, 0]);
            approx(ox[0], 0.2);
            approx(ox[1], 0.2);
            assert!(ox[2] > 0.7);
        }
    }
}
