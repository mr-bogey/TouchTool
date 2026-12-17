#![forbid(unsafe_code)]
//! TTD1 任务快照。编辑对象、系统资源和持有者留在 Java。
mod store;
mod wire;
pub use store::{Collections, Key, TypeDef, Value, ValueStore};

use std::collections::HashMap;
use std::ops::Range;
use std::sync::Arc;

#[derive(Debug, PartialEq, Eq)]
pub struct Error {
    pub field: &'static str,
    pub index: usize,
}

#[derive(Debug)]
pub struct TaskDef {
    pub id: u32,
    pub uid: u32,
    pub parent: Option<u32>,
    pub flags: u32,
}
#[derive(Debug)]
pub struct ActionDef {
    pub id: u32,
    pub uid: u32,
    pub task: u32,
    pub kind: u32,
    pub flags: u32,
    pub pins: Range<usize>,
}
#[derive(Debug)]
pub struct PinDef {
    pub id: u32,
    pub uid: u32,
    pub action: u32,
    pub out: bool,
    pub vertical: bool,
    pub dynamic: bool,
    pub links: Range<usize>,
    pub value: u32,
}
#[derive(Debug)]
pub struct VariableDef {
    pub id: u32,
    pub uid: u32,
    pub task: u32,
    pub value: u32,
    pub saved: u32,
}

#[derive(Debug, Default)]
pub struct Snapshot {
    pub tasks: Vec<TaskDef>,
    pub actions: Vec<ActionDef>,
    pub pins: Vec<PinDef>,
    pub links: Vec<u32>,
    pub variables: Vec<VariableDef>,
    pub values: ValueStore,
    names: Vec<Arc<str>>,
    by_name: HashMap<Arc<str>, u32>,
    tasks_by_id: HashMap<u32, u32>,
    actions_by_id: HashMap<(u32, u32), u32>,
    pins_by_id: HashMap<(u32, u32), u32>,
    variables_by_id: HashMap<(u32, u32), u32>,
}

impl Snapshot {
    pub fn name(&self, id: u32) -> Option<&str> {
        self.names.get(id as usize).map(|s| s.as_ref())
    }

    pub fn task(&self, id: &str) -> Option<u32> {
        self.tasks_by_id.get(self.by_name.get(id)?).copied()
    }

    pub fn action(&self, task: u32, id: &str) -> Option<u32> {
        self.actions_by_id
            .get(&(task, *self.by_name.get(id)?))
            .copied()
    }

    pub fn pin(&self, action: u32, id: &str) -> Option<u32> {
        self.pins_by_id
            .get(&(action, *self.by_name.get(id)?))
            .copied()
    }

    /// UID 可以重复，按动作原始针脚顺序取首项。
    pub fn pin_by_uid(&self, action: u32, uid: &str) -> Option<u32> {
        let uid = *self.by_name.get(uid)?;
        let mut pins = self.actions.get(action as usize)?.pins.clone();
        pins.find(|&i| self.pins[i].uid == uid).map(|i| i as u32)
    }

    /// 搜索到根仍未命中时交还 Java 的全局变量服务。
    pub fn variable(&self, mut task: u32, id: &str) -> Option<u32> {
        let id = *self.by_name.get(id)?;
        loop {
            if let Some(&v) = self.variables_by_id.get(&(task, id)) {
                return Some(v);
            }
            task = self.tasks.get(task as usize)?.parent?;
        }
    }

    /// 只保留同一任务内的有效目标，顺序已经按 Java String.compareTo 验证。
    pub fn link(&self, pin: &PinDef) -> Option<u32> {
        self.links.get(pin.links.clone())?.first().copied()
    }

    /// 无 Android 环境时使用的纯顺序链。一个手动启动和 n 个零延迟动作。
    pub fn chain(n: usize) -> Self {
        let mut result = Self::default();
        let name = |s: &mut Self, v: &str| {
            if let Some(&i) = s.by_name.get(v) {
                return i;
            }
            let id = s.names.len() as u32;
            let a: Arc<str> = v.into();
            s.names.push(a.clone());
            s.by_name.insert(a, id);
            id
        };
        let id = name(&mut result, "root");
        result.tasks.push(TaskDef {
            id,
            uid: id,
            parent: None,
            flags: 0,
        });
        result.tasks_by_id.insert(id, 0);
        let normal = name(&mut result, "NORMAL");
        for i in 0..=n {
            let action = i as u32;
            let start = i == 0;
            let id = name(&mut result, &format!("a{i}"));
            let kind = name(&mut result, if start { "MANUAL_START" } else { "DELAY" });
            let first = result.pins.len();
            let count = if start { 5 } else { 3 };
            result.actions.push(ActionDef {
                id,
                uid: id,
                task: 0,
                kind,
                flags: 0,
                pins: first..first + count,
            });
            result.actions_by_id.insert((0, id), action);
            for j in 0..count {
                let vertical = if start { j == 4 } else { j < 2 };
                let out = if start { j == 4 } else { j == 1 };
                let pin = result.pins.len() as u32;
                let id = name(&mut result, &format!("p{pin}"));
                let first_link = result.links.len();
                if vertical && out && i < n {
                    result.links.push((first + count) as u32);
                }
                if vertical && !out {
                    result.links.push(pin - if i == 1 { 1 } else { 2 });
                }
                let (kind, v) = if vertical {
                    ("EXECUTE", Value::Execute)
                } else if !start {
                    ("VALUE_AREA", Value::Range(0, 0))
                } else if j == 1 {
                    ("STRING", Value::Null)
                } else {
                    ("BOOLEAN", Value::Bool(j == 0))
                };
                let kind = name(&mut result, kind);
                let value = result.values.push(
                    TypeDef {
                        kind,
                        sub_type: normal,
                    },
                    v,
                );
                result.pins.push(PinDef {
                    id,
                    uid: id,
                    action,
                    out,
                    vertical,
                    dynamic: false,
                    links: first_link..result.links.len(),
                    value,
                });
                result.pins_by_id.insert((action, id), pin);
            }
        }
        result
    }
}

#[cfg(test)]
mod tests;

impl std::fmt::Display for Error {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(f, "{}[{}]", self.field, self.index)
    }
}
impl std::error::Error for Error {}
