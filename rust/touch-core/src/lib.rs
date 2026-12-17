#![deny(unsafe_op_in_unsafe_fn)]

use jni_sys::*;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::{Arc, LazyLock};
use touch_bridge::{payload, Error, Registry, Result, LIMIT, VERSION};

use touch_compiler::{Reason, TaskPlan};
use touch_runtime::frames::Frames;
use touch_runtime::{ExecutionContext, Signal};
#[cfg(feature = "bench")]
mod allocations;
static HANDLES: LazyLock<Registry> = LazyLock::new(Registry::new);
const FEATURES: i64 = 0b111111111 | 1024 | if cfg!(feature = "bench") { 512 } else { 0 };
struct Session(i64);

// 所有 JNI 入口共用负值错误约定，绝不允许 panic 越过 FFI 边界。
macro_rules! export {
    ($name:ident, $env:ident $(, $arg:ident : $ty:ty)* => $body:block) => {
        #[no_mangle]
        extern "system" fn $name($env: *mut JNIEnv, _: jclass, $($arg:$ty),*) -> jlong {
            let result = catch_unwind(AssertUnwindSafe(|| -> Result<i64> { $body }));
            match result {
                Ok(Ok(value)) => value,
                Ok(Err(err)) => err as i64,
                Err(_) => Error::Panic as i64,
            }
        }
    }
}

// JVM 保证同线程 JNIEnv 与局部引用在本次 native 方法返回前有效。
// 不持有 Java 指针，不跨调用缓存 JNIEnv，数组读写仅走 Region API。
struct Call {
    env: *mut JNIEnv,
}

impl Call {
    fn api(&self) -> &JNINativeInterface_ {
        // SAFETY: Call 只由 JVM 当前 native 调用栈上的 env 创建。
        unsafe { &**self.env }
    }

    fn check(&self) -> Result<()> {
        // SAFETY: JNI 1.2 及以上提供 ExceptionCheck，异常保留给 Java。
        if unsafe { self.api().ExceptionCheck.unwrap()(self.env) } != 0 {
            return Err(Error::Invalid);
        }
        Ok(())
    }

    fn length(&self, array: jarray, element: usize) -> Result<usize> {
        if array.is_null() {
            return Err(Error::Bounds);
        }
        // SAFETY: Java 签名限定为相应的基础类型数组，已排除 null。
        let length = unsafe { self.api().GetArrayLength.unwrap()(self.env, array) };
        self.check()?;
        if length < 0 || length as usize > LIMIT / element {
            return Err(Error::Bounds);
        }
        Ok(length as usize)
    }

    fn bytes(&self, input: jbyteArray) -> Result<Vec<u8>> {
        let n = self.length(input, 1)?;
        let mut copy = vec![0u8; n];
        if n > 0 {
            // SAFETY: n 为实际数组长度，Vec 有 n 字节，读取期间无别名写。
            unsafe {
                self.api().GetByteArrayRegion.unwrap()(
                    self.env,
                    input,
                    0,
                    n as i32,
                    copy.as_mut_ptr().cast(),
                );
            }
            self.check()?;
        }
        Ok(copy)
    }

    fn write_bytes(&self, output: jbyteArray, data: &[u8]) -> Result<()> {
        if self.length(output, 1)? != data.len() {
            return Err(Error::Bounds);
        }
        if !data.is_empty() {
            // SAFETY: Java 数组与 Rust 切片长度相同，来源数据在复制完成前存活。
            unsafe {
                self.api().SetByteArrayRegion.unwrap()(
                    self.env,
                    output,
                    0,
                    data.len() as i32,
                    data.as_ptr().cast(),
                );
            }
            self.check()?;
        }
        Ok(())
    }

    fn longs(&self, input: jlongArray) -> Result<Vec<i64>> {
        let n = self.length(input, 8)?;
        let mut data = vec![0i64; n];
        if n > 0 {
            // SAFETY: jlong 等价于 i64，n 已按元素数和字节预算校验。
            unsafe {
                self.api().GetLongArrayRegion.unwrap()(
                    self.env,
                    input,
                    0,
                    n as i32,
                    data.as_mut_ptr(),
                );
            }
            self.check()?;
        }
        Ok(data)
    }

    fn write_longs(&self, output: jlongArray, data: &[i64]) -> Result<()> {
        if self.length(output, 8)? != data.len() {
            return Err(Error::Bounds);
        }
        if !data.is_empty() {
            // SAFETY: 目标长度与切片长度一致，复制期间切片不可变。
            unsafe {
                self.api().SetLongArrayRegion.unwrap()(
                    self.env,
                    output,
                    0,
                    data.len() as i32,
                    data.as_ptr(),
                );
            }
            self.check()?;
        }
        Ok(())
    }
}

export!(Java_top_bogey_touch_1tool_runtime_nativecore_RustBridge_version, _env => { Ok(VERSION as i64) });
export!(Java_top_bogey_touch_1tool_runtime_nativecore_RustBridge_features, _env => { Ok(FEATURES) });
export!(Java_top_bogey_touch_1tool_runtime_nativecore_RustBridge_ping, _env, value:jlong => { Ok(value.rotate_left(11) ^ 0x544352) });
export!(Java_top_bogey_touch_1tool_runtime_nativecore_RustBridge_create, _env, seed:jlong => {
    if seed < 0 { return Err(Error::Invalid); }
    HANDLES.insert(Session(seed))
});
export!(Java_top_bogey_touch_1tool_runtime_nativecore_RustBridge_read, _env, key:jlong => {
    let session: Arc<Session> = HANDLES.acquire(key)?;
    Ok(session.0)
});
export!(Java_top_bogey_touch_1tool_runtime_nativecore_RustBridge_close, _env, key:jlong => { HANDLES.close(key)?; Ok(0) });
export!(Java_top_bogey_touch_1tool_runtime_nativecore_RustBridge_live, _env => { Ok(HANDLES.live()? as i64) });
export!(Java_top_bogey_touch_1tool_runtime_nativecore_RustBridge_copyFrame, env, input:jbyteArray, output:jbyteArray => {
    let call = Call{env};
    let bytes = call.bytes(input)?;
    let data = payload(&bytes)?;
    call.write_bytes(output, data)?;
    Ok(data.len() as i64)
});
export!(Java_top_bogey_touch_1tool_runtime_nativecore_RustBridge_copyLongs, env, input:jlongArray, output:jlongArray => {
    let call = Call{env};
    let data = call.longs(input)?;
    call.write_longs(output, &data)?;
    Ok(data.len() as i64)
});

// 只公布完整的计划。失败在提交句柄前回传动作和针脚下标。
export!(Java_top_bogey_touch_1tool_runtime_nativecore_RustBridge_compile, env, input:jbyteArray, out:jlongArray => {
    let call = Call{env};
    if call.length(out,8)? != 3 { return Err(Error::Bounds); }
    let bytes = call.bytes(input)?;
    let plan = TaskPlan::decode(payload(&bytes)?).map_err(|e| {
        let kind = if e.reason == Reason::Wire { Error::Protocol } else { Error::Unsupported };
        call.write_longs(out, &[e.action as i64,e.pin as i64,e.reason as i64]).err().unwrap_or(kind)
    })?;
    HANDLES.insert(plan)
});
export!(Java_top_bogey_touch_1tool_runtime_nativecore_RustBridge_retainedBytes, _env, key:jlong => {
    let plan: Arc<TaskPlan> = HANDLES.acquire(key)?;
    Ok(plan.retained_bytes() as i64)
});

export!(Java_top_bogey_touch_1tool_runtime_nativecore_RustBridge_start, _env, key:jlong, entry:jint => {
    let run=ExecutionContext::start(HANDLES.acquire(key)?, entry).map_err(vm_error)?;
    HANDLES.insert(run)
});
export!(Java_top_bogey_touch_1tool_runtime_nativecore_RustBridge_advance, env, key:jlong, budget:jint, out:jlongArray => {
    let call=Call{env};
    if call.length(out,8)? != 5 {return Err(Error::Bounds);}
    let run: Arc<ExecutionContext> = HANDLES.acquire(key)?;
    let event=run.advance(budget).map_err(vm_error)?;
    call.write_longs(out,&[event.status as i64,event.action as i64,event.value,event.steps as i64,event.ops as i64])?;
    Ok(0)
});
export!(Java_top_bogey_touch_1tool_runtime_nativecore_RustBridge_resumeChecked, _env, key:jlong, step:jlong, next:jint => {
    let run: Arc<ExecutionContext> = HANDLES.acquire(key)?;
    let ticket=u32::try_from(step).map_err(|_| Error::Stale)?;
    run.resume(ticket,next).map_err(vm_error)?;
    Ok(0)
});
export!(Java_top_bogey_touch_1tool_runtime_nativecore_RustBridge_signal, _env, key:jlong, command:jint => {
    let run: Arc<ExecutionContext> = HANDLES.acquire(key)?;
    let signal=match command {
        0=>Signal::Continue, 1=>Signal::Pause, 2=>Signal::Stop, _=>return Err(Error::Invalid)
    };
    run.signal(signal).map_err(vm_error)?;
    Ok(0)
});

export!(Java_top_bogey_touch_1tool_runtime_nativecore_RustBridge_traceSize, _env, key:jlong => {
    let run: Arc<ExecutionContext> = HANDLES.acquire(key)?;
    Ok(run.trace_size().map_err(vm_error)? as i64)
});
export!(Java_top_bogey_touch_1tool_runtime_nativecore_RustBridge_trace, env, key:jlong, out:jlongArray => {
    let run: Arc<ExecutionContext> = HANDLES.acquire(key)?;
    let trace=run.trace().map_err(vm_error)?;
    Call{env}.write_longs(out,&trace)?;
    Ok(0)
});

export!(Java_top_bogey_touch_1tool_runtime_nativecore_RustBridge_frames, env, data:jlongArray, entry:jint => {
    let table=Call{env}.longs(data)?;
    HANDLES.insert(Frames::open(&table,entry).map_err(frame_error)?)
});
export!(Java_top_bogey_touch_1tool_runtime_nativecore_RustBridge_fork, _env, key:jlong, ticket:jlong, branch:jint => {
    let frames:Arc<Frames>=HANDLES.acquire(key)?;
    HANDLES.insert(frames.fork(ticket,branch).map_err(frame_error)?)
});
export!(Java_top_bogey_touch_1tool_runtime_nativecore_RustBridge_cancel, _env, key:jlong => {
    let frames:Arc<Frames>=HANDLES.acquire(key)?;
    frames.cancel().map_err(frame_error)?;
    Ok(0)
});
export!(Java_top_bogey_touch_1tool_runtime_nativecore_RustBridge_dispatch, env, key:jlong, ticket:jlong, edge:jint, out:jlongArray => {
    let call=Call{env};
    if call.length(out,8)?!=6 {return Err(Error::Bounds);}
    let frames:Arc<Frames>=HANDLES.acquire(key)?;
    let event=frames.advance(ticket,edge).map_err(frame_error)?;
    call.write_longs(out,&[event.ticket,event.pc as i64,event.kind as i64,event.caller as i64,event.depth as i64,event.steps as i64])?;
    Ok(0)
});

export!(Java_top_bogey_touch_1tool_runtime_nativecore_RustBridge_control, env, key:jlong, ticket:jlong, edge:jint, from:jint, to:jint, step:jint, out:jlongArray => {
    let call=Call{env};
    if call.length(out,8)?!=7 {return Err(Error::Bounds);}
    let frames:Arc<Frames>=HANDLES.acquire(key)?;
    let event=frames.control(ticket,edge,[from,to,step]).map_err(frame_error)?;
    call.write_longs(out,&[event.ticket,event.pc as i64,event.kind as i64,event.caller as i64,event.depth as i64,event.steps as i64,event.value as i64])?;
    Ok(0)
});

fn frame_error(err: touch_runtime::frames::Error) -> Error {
    use touch_runtime::frames::Error::*;
    match err {
        Stale => Error::Stale,
        Invalid => Error::Invalid,
        Recursion => Error::Exhausted,
    }
}

fn vm_error(err: touch_runtime::Error) -> Error {
    match err {
        touch_runtime::Error::Stale => Error::Stale,
        touch_runtime::Error::Busy => Error::Busy,
        touch_runtime::Error::Invalid => Error::Invalid,
    }
}

#[cfg(feature = "bench")]
export!(Java_top_bogey_touch_1tool_runtime_nativecore_RustBridge_allocations, env, out:jlongArray => {
    Call{env}.write_longs(out,&allocations::snapshot())?;
    Ok(0)
});

#[cfg(test)]
mod tests {
    use super::*;

    // 仅单元测试构建包含此符号。执行与 JNI 入口相同的捕获逻辑，不需要虚构 JNIEnv。
    export!(touch_test_panic, _env, fail:jint => {
        if fail != 0 { panic!("test boundary") }
        Ok(123)
    });

    #[test]
    fn panic_becomes_error_code_and_next_call_still_works() {
        use std::ptr::null_mut;
        assert_eq!(
            touch_test_panic(null_mut(), null_mut(), 1),
            Error::Panic as i64
        );
        assert_eq!(touch_test_panic(null_mut(), null_mut(), 0), 123);
        assert_ne!(vm_error(touch_runtime::Error::Busy), Error::Invalid);
    }
}

// R9 专用原型仅编入隔离测试构建，保留负值数据的完整位模式。
#[cfg(feature = "bench")]
export!(Java_top_bogey_touch_1tool_runtime_nativecore_RustBridge_measure, env, op:jint, n:jint, input:jlongArray, out:jlongArray => {
    let call = Call{env};
    let data = call.longs(input)?;
    let start = std::time::Instant::now();
    let (value, workspace) = touch_bench::run(op,n as usize,&data).ok_or(Error::Invalid)?;
    let nanos = start.elapsed().as_nanos() as i64;
    call.write_longs(out,&[value,nanos,workspace as i64,(data.capacity()*8) as i64])?;
    Ok(0)
});
