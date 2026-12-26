use jni::objects::{JBooleanArray, JClass, JFloatArray, JLongArray};
use jni::sys::{jboolean, jint};
use jni::JNIEnv;
use motion_core::{smooth_batch_slices, WristFilterConfig};
use std::panic::{catch_unwind, AssertUnwindSafe};

const ERR_LENGTH_MISMATCH: jint = -1;
const ERR_JNI_OR_PANIC: jint = -2;

#[no_mangle]
pub extern "system" fn Java_com_livelab_app_adapter_RustMotionFilter_nativeSmoothBatch(
    env: JNIEnv,
    _class: JClass,
    timestamps_ms: JLongArray,
    xs: JFloatArray,
    ys: JFloatArray,
    confidences: JFloatArray,
    out_xs: JFloatArray,
    out_ys: JFloatArray,
    out_valid: JBooleanArray,
    out_break: JBooleanArray,
) -> jint {
    let result = catch_unwind(AssertUnwindSafe(|| {
        let n = env.get_array_length(&timestamps_ms).map_err(|_| ERR_JNI_OR_PANIC)?;
        if n < 0 {
            return Err(ERR_LENGTH_MISMATCH);
        }
        let n_usize = n as usize;

        if env.get_array_length(&xs).map_err(|_| ERR_JNI_OR_PANIC)? != n
            || env.get_array_length(&ys).map_err(|_| ERR_JNI_OR_PANIC)? != n
            || env.get_array_length(&confidences).map_err(|_| ERR_JNI_OR_PANIC)? != n
            || env.get_array_length(&out_xs).map_err(|_| ERR_JNI_OR_PANIC)? != n
            || env.get_array_length(&out_ys).map_err(|_| ERR_JNI_OR_PANIC)? != n
            || env.get_array_length(&out_valid).map_err(|_| ERR_JNI_OR_PANIC)? != n
            || env.get_array_length(&out_break).map_err(|_| ERR_JNI_OR_PANIC)? != n
        {
            return Err(ERR_LENGTH_MISMATCH);
        }

        if n_usize == 0 {
            return Ok(0);
        }

        let mut ts_buf = vec![0i64; n_usize];
        let mut x_buf = vec![0f32; n_usize];
        let mut y_buf = vec![0f32; n_usize];
        let mut c_buf = vec![0f32; n_usize];
        let mut ox_buf = vec![0f32; n_usize];
        let mut oy_buf = vec![0f32; n_usize];
        let mut ov_buf = vec![0u8; n_usize];
        let mut ob_buf = vec![0u8; n_usize];

        env.get_long_array_region(&timestamps_ms, 0, &mut ts_buf)
            .map_err(|_| ERR_JNI_OR_PANIC)?;
        env.get_float_array_region(&xs, 0, &mut x_buf)
            .map_err(|_| ERR_JNI_OR_PANIC)?;
        env.get_float_array_region(&ys, 0, &mut y_buf)
            .map_err(|_| ERR_JNI_OR_PANIC)?;
        env.get_float_array_region(&confidences, 0, &mut c_buf)
            .map_err(|_| ERR_JNI_OR_PANIC)?;

        smooth_batch_slices(
            WristFilterConfig::default(),
            &ts_buf,
            &x_buf,
            &y_buf,
            &c_buf,
            &mut ox_buf,
            &mut oy_buf,
            &mut ov_buf,
            &mut ob_buf,
        )
        .map_err(|_| ERR_LENGTH_MISMATCH)?;

        env.set_float_array_region(&out_xs, 0, &ox_buf)
            .map_err(|_| ERR_JNI_OR_PANIC)?;
        env.set_float_array_region(&out_ys, 0, &oy_buf)
            .map_err(|_| ERR_JNI_OR_PANIC)?;
        env.set_boolean_array_region(&out_valid, 0, ov_buf.as_slice() as &[jboolean])
            .map_err(|_| ERR_JNI_OR_PANIC)?;
        env.set_boolean_array_region(&out_break, 0, ob_buf.as_slice() as &[jboolean])
            .map_err(|_| ERR_JNI_OR_PANIC)?;

        Ok(n)
    }));

    match result {
        Ok(Ok(count)) => count,
        Ok(Err(code)) => code,
        Err(_) => ERR_JNI_OR_PANIC,
    }
}
