//! 仅供隔离基准构建。委托 Rust System 分配器，统计请求大小，不推算分配器管理开销和驻留页。
use std::alloc::{GlobalAlloc, Layout, System};
use std::sync::atomic::{AtomicU64, Ordering::Relaxed};

#[global_allocator]
static TRACKER: Tracker = Tracker;
static LIVE: AtomicU64 = AtomicU64::new(0);
static PEAK: AtomicU64 = AtomicU64::new(0);
static ALLOCATED: AtomicU64 = AtomicU64::new(0);
static FREED: AtomicU64 = AtomicU64::new(0);
static COUNT: AtomicU64 = AtomicU64::new(0);

struct Tracker;

// 不在分配器内分配、调用 JNI、日志或取得锁，以免重入。失败不计，累计值允许回绕。
fn add(ptr: *mut u8, size: usize) -> *mut u8 {
    if !ptr.is_null() {
        let live = LIVE
            .fetch_add(size as u64, Relaxed)
            .wrapping_add(size as u64);
        PEAK.fetch_max(live, Relaxed);
        ALLOCATED.fetch_add(size as u64, Relaxed);
        COUNT.fetch_add(1, Relaxed);
    }
    ptr
}

fn remove(size: usize) {
    LIVE.fetch_sub(size as u64, Relaxed);
    FREED.fetch_add(size as u64, Relaxed);
}

// SAFETY: 所有地址、尺寸和对齐直接透传给同一 System 分配器。计数只使用原子值，不读取被分配区。
unsafe impl GlobalAlloc for Tracker {
    unsafe fn alloc(&self, layout: Layout) -> *mut u8 {
        // SAFETY: 调用方提供满足 GlobalAlloc 约束的非零布局。
        add(unsafe { System.alloc(layout) }, layout.size())
    }

    unsafe fn alloc_zeroed(&self, layout: Layout) -> *mut u8 {
        // SAFETY: 与 alloc 相同，清零由 System 完成。
        add(unsafe { System.alloc_zeroed(layout) }, layout.size())
    }

    unsafe fn dealloc(&self, ptr: *mut u8, layout: Layout) {
        remove(layout.size());
        // SAFETY: ptr 为当前分配器交付、此前未释放的同布局块，释放后不再访问。
        unsafe { System.dealloc(ptr, layout) }
    }

    unsafe fn realloc(&self, ptr: *mut u8, layout: Layout, size: usize) -> *mut u8 {
        // SAFETY: 旧块来自 System，调用者保证新大小非零、对齐和地址范围符合约定。
        let replacement = unsafe { System.realloc(ptr, layout, size) };
        if !replacement.is_null() {
            remove(layout.size());
        }
        add(replacement, size)
    }
}

// 分配并发时各项为独立瞬时读数。在无在途分配时核对累计差和当前存活量。
pub(super) fn snapshot() -> [i64; 5] {
    [
        LIVE.load(Relaxed),
        PEAK.load(Relaxed),
        ALLOCATED.load(Relaxed),
        FREED.load(Relaxed),
        COUNT.load(Relaxed),
    ]
    .map(|v| v as i64)
}
