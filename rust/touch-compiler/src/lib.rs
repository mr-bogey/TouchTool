#![forbid(unsafe_code)]
//! TTD1 校验后将动作和执行出口压缩成不可变指令。下标与 Java 快照严格一致。
use touch_data::{PinDef, Snapshot, Value};

mod compute;
pub use compute::{Formula, Loop, Operand, Operation, Slot, Source, Store};

pub const VERSION: u32 = 1;
pub const END: i32 = -1;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Op {
    Start,
    Delay(i32),
    Loop,
    Store(u32),
    Data,
    Request { alternate: Option<i32> },
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Instruction {
    pub op: Op,
    pub next: i32,
    pub first_pin: u32,
}

#[derive(Debug, PartialEq, Eq)]
pub struct TaskPlan {
    code: Box<[Instruction]>,
    start: u32,
    compute: Option<Box<Loop>>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[repr(i32)]
pub enum Reason {
    Wire = 1,
    Scope,
    Action,
    Start,
    Pin,
    Dynamic,
    Dependency,
    Random,
    Destination,
}

#[derive(Debug, PartialEq, Eq)]
pub struct Diagnostic {
    pub action: i32,
    pub pin: i32,
    pub reason: Reason,
}

impl Diagnostic {
    fn at(action: i32, reason: Reason) -> Self {
        Self {
            action,
            pin: -1,
            reason,
        }
    }

    fn pin(mut self, index: usize) -> Self {
        self.pin = index as i32;
        self
    }
}

type Result<T> = std::result::Result<T, Diagnostic>;

impl TaskPlan {
    /// 原始 ID、UID 由 Java 快照按动作和针脚下标回查，释放临时字符串和哈希索引。
    pub fn decode(data: &[u8]) -> Result<Self> {
        let snapshot = Snapshot::decode(data).map_err(|err| {
            let mut problem = Diagnostic::at(-1, Reason::Wire);
            if err.field.starts_with("action") {
                problem.action = err.index as i32;
            } else if err.field.starts_with("pin") {
                problem.pin = err.index as i32;
            }
            problem
        })?;
        Self::compile(&snapshot)
    }

    /// 全量预检包括不可达动作，遇未知依赖时不能留下半个可执行计划。
    pub fn compile(s: &Snapshot) -> Result<Self> {
        if s.tasks.len() == 1 && !s.variables.is_empty() {
            return compute::compile(s);
        }
        if s.tasks.len() != 1 {
            return Err(Diagnostic::at(-1, Reason::Scope));
        }
        let mut start = None;
        let mut code = Vec::with_capacity(s.actions.len());
        for (pc, action) in s.actions.iter().enumerate() {
            let issue = |reason| Diagnostic::at(pc as i32, reason);
            let pins = s
                .pins
                .get(action.pins.clone())
                .ok_or_else(|| issue(Reason::Pin))?;
            let first = action.pins.start;
            let error = |i, reason| issue(reason).pin(first + i);
            if action.task != 0 {
                return Err(issue(Reason::Scope));
            }
            for (i, pin) in pins.iter().enumerate() {
                if pin.action as usize != pc {
                    return Err(error(i, Reason::Pin));
                }
                if pin.dynamic {
                    return Err(error(i, Reason::Dynamic));
                }
            }
            let (op, output) = match s.name(action.kind) {
                Some("MANUAL_START") => {
                    if start.replace(pc as u32).is_some() || !matches!(pins.len(), 5 | 13) {
                        return Err(issue(Reason::Start));
                    }
                    // 手动入口的条件由 Java 按原时机检查。拒绝任何运行时数据依赖。
                    for (i, pin) in pins.iter().enumerate() {
                        if i != 4 && !pin.links.is_empty() {
                            return Err(error(i, Reason::Dependency));
                        }
                    }
                    if !matches!(s.values.get(pins[2].value), Some(Value::Bool(_))) {
                        return Err(error(2, Reason::Pin));
                    }
                    (Op::Start, 4)
                }
                Some("DELAY") => {
                    if pins.len() != 3 || !execute(s, &pins[0], false) {
                        return Err(error(0, Reason::Pin));
                    }
                    let value = &pins[2];
                    if value.out || !value.links.is_empty() {
                        return Err(error(2, Reason::Dependency));
                    }
                    let Some(Value::Range(a, b)) = s.values.get(value.value) else {
                        return Err(error(2, Reason::Pin));
                    };
                    if a != b {
                        return Err(error(2, Reason::Random));
                    }
                    (Op::Delay(a.max(0)), 1)
                }
                Some(kind) if adapter_pins(kind).is_some() => {
                    if adapter_pins(kind) != Some(pins.len()) || !execute(s, &pins[0], false) {
                        return Err(error(0, Reason::Pin));
                    }
                    let mut alternate = None;
                    for (i, pin) in pins.iter().enumerate().skip(2) {
                        if kind == "MOVE_APP_DISPLAY" && i == 5 {
                            if !execute(s, pin, true) {
                                return Err(error(i, Reason::Pin));
                            }
                            alternate = Some(
                                destination(s, pin).ok_or_else(|| error(i, Reason::Destination))?,
                            );
                        } else if pin.vertical || !pin.links.is_empty() {
                            return Err(error(i, Reason::Dependency));
                        }
                    }
                    (Op::Request { alternate }, 1)
                }
                _ => return Err(issue(Reason::Action)),
            };
            let pin = &pins[output];
            if !execute(s, pin, true) {
                return Err(error(output, Reason::Pin));
            }
            let next = destination(s, pin).ok_or_else(|| error(output, Reason::Destination))?;
            code.push(Instruction {
                op,
                next,
                first_pin: first as u32,
            });
        }
        let start = start.ok_or_else(|| Diagnostic::at(-1, Reason::Start))?;
        Ok(Self {
            compute: None,
            code: code.into_boxed_slice(),
            start,
        })
    }

    pub fn compute(&self) -> Option<&Loop> {
        self.compute.as_deref()
    }

    pub fn start(&self) -> u32 {
        self.start
    }

    pub fn instruction(&self, pc: u32) -> Option<Instruction> {
        self.code.get(pc as usize).copied()
    }

    /// 另留 Arc 控制块、登记项和分配器对齐余量；Java 缓存另计快照与图索引。
    pub fn retained_bytes(&self) -> usize {
        size_of::<Self>()
            + size_of_val(self.code.as_ref())
            + 128
            + self.compute().map_or(0, Loop::retained_bytes)
    }
}

/// 仅批准确切形状。数据和系统权限由持有原始动作的 Java 适配器检查。
fn adapter_pins(kind: &str) -> Option<usize> {
    match kind {
        "LOG" => Some(7),
        "SEND_TOAST" | "COPY_FILE" | "SWITCH_TASK" => Some(4),
        "TOUCH" | "WS_CLOSE" => Some(5),
        "MOVE_APP_DISPLAY" | "CROP_IMAGE" => Some(6),
        "READ_SCREEN_TEXT" => Some(3),
        _ => None,
    }
}

fn execute(s: &Snapshot, pin: &PinDef, out: bool) -> bool {
    pin.out == out && matches!(s.values.get(pin.value), Some(Value::Execute))
}

/// 取按 Java 字符串最小 ID 排好的首个有效入口，断连自然结束。
fn destination(s: &Snapshot, pin: &PinDef) -> Option<i32> {
    if pin.links.is_empty() {
        return Some(END);
    }
    let next = s.link(pin)?;
    let target = s.pins.get(next as usize)?;
    let action = s.actions.get(target.action as usize)?;
    (execute(s, target, false) && action.pins.start == next as usize)
        .then_some(target.action as i32)
}

#[cfg(test)]
mod tests;
