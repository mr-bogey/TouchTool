#![forbid(unsafe_code)]

use std::any::Any;
use std::sync::{Arc, Mutex};

pub const VERSION: u32 = 1;
pub const HEADER: usize = 16;
pub const LIMIT: usize = 64 * 1024 * 1024;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(i32)]
pub enum Error {
    Stale = -1,
    Bounds = -2,
    Protocol = -3,
    Exhausted = -4,
    Panic = -5,
    Type = -6,
    Invalid = -7,
    Unsupported = -9,
    Busy = -10,
}

pub type Result<T> = std::result::Result<T, Error>;

// TTCR 外层固定位宽，小端序。偏移允许保留扩展头，不允许未声明的尾随字节。
pub fn payload(bytes: &[u8]) -> Result<&[u8]> {
    if !(HEADER..=LIMIT).contains(&bytes.len()) {
        return Err(Error::Bounds);
    }
    let field = |i| u32::from_le_bytes(bytes[i..i + 4].try_into().unwrap());
    if &bytes[..4] != b"TTCR" || field(4) != VERSION {
        return Err(Error::Protocol);
    }
    let offset = field(8) as usize;
    let length = field(12) as usize;
    if offset < HEADER || offset.checked_add(length) != Some(bytes.len()) {
        return Err(Error::Bounds);
    }
    Ok(&bytes[offset..])
}

type Object = Arc<dyn Any + Send + Sync>;

struct Entry {
    generation: u32,
    value: Option<Object>,
}

#[derive(Default)]
struct Table {
    slots: Vec<Entry>,
    free: Vec<usize>,
    live: usize,
}

// 下标加一存入低 32 位；高 31 位保存代次，负数留给错误码。
pub struct Registry(Mutex<Table>);

impl Registry {
    pub fn new() -> Self {
        Self(Mutex::default())
    }

    pub fn insert<T: Any + Send + Sync>(&self, value: T) -> Result<i64> {
        let value = Arc::new(value);
        let mut table = self.0.lock().map_err(|_| Error::Panic)?;
        let i = if let Some(i) = table.free.pop() {
            i
        } else {
            if table.slots.len() == u32::MAX as usize {
                return Err(Error::Exhausted);
            }
            table.slots.push(Entry {
                generation: 1,
                value: None,
            });
            table.slots.len() - 1
        };
        table.slots[i].value = Some(value);
        table.live += 1;
        Ok(((table.slots[i].generation as i64) << 32) | (i + 1) as i64)
    }

    fn locate(table: &Table, key: i64) -> Result<usize> {
        if key <= 0 {
            return Err(Error::Stale);
        }
        let i = (key as u32).checked_sub(1).ok_or(Error::Stale)? as usize;
        let entry = table.slots.get(i).ok_or(Error::Stale)?;
        if entry.generation != (key >> 32) as u32 || entry.value.is_none() {
            return Err(Error::Stale);
        }
        Ok(i)
    }

    // 已经取得的租约可完成本轮调用，后续请求必须重新校验代次和类型。
    pub fn acquire<T: Any + Send + Sync>(&self, key: i64) -> Result<Arc<T>> {
        let table = self.0.lock().map_err(|_| Error::Panic)?;
        let i = Self::locate(&table, key)?;
        let object = table.slots[i].value.as_ref().ok_or(Error::Stale)?.clone();
        object.downcast::<T>().map_err(|_| Error::Type)
    }

    pub fn close(&self, key: i64) -> Result<()> {
        let released = {
            let mut table = self.0.lock().map_err(|_| Error::Panic)?;
            let i = Self::locate(&table, key)?;
            let entry = &mut table.slots[i];
            let released = entry.value.take();
            // 代次用尽的槽不再复用，避免很早的回调重新有效。
            if entry.generation < i32::MAX as u32 {
                entry.generation += 1;
                table.free.push(i);
            }
            table.live -= 1;
            released
        };
        drop(released);
        Ok(())
    }

    pub fn live(&self) -> Result<usize> {
        Ok(self.0.lock().map_err(|_| Error::Panic)?.live)
    }
}

impl Default for Registry {
    fn default() -> Self {
        Self::new()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn envelope() {
        let mut bytes = b"TTCR\x01\0\0\0\x10\0\0\0\x03\0\0\0abc".to_vec();
        assert_eq!(payload(&bytes), Ok(&b"abc"[..]));
        for len in 0..bytes.len() {
            assert!(payload(&bytes[..len]).is_err());
        }
        bytes[8..12].copy_from_slice(&u32::MAX.to_le_bytes());
        assert_eq!(payload(&bytes), Err(Error::Bounds));
        bytes[4] = 2;
        assert_eq!(payload(&bytes), Err(Error::Protocol));
    }

    #[test]
    fn lease_and_close() {
        let table = Registry::new();
        let old = table.insert(77u32).unwrap();
        let lease = table.acquire::<u32>(old).unwrap();
        assert_eq!(table.acquire::<u64>(old), Err(Error::Type));
        std::thread::scope(|s| {
            s.spawn(|| table.close(old).unwrap());
        });
        assert_eq!(*lease, 77);
        assert_eq!(table.close(old), Err(Error::Stale));
        for i in 0..10000 {
            let k = table.insert(i).unwrap();
            assert_eq!(table.acquire::<u32>(old), Err(Error::Stale));
            table.close(k).unwrap();
        }
        assert_eq!(table.live(), Ok(0));
    }
}
