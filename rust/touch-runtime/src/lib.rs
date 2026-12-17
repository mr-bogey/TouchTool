#![forbid(unsafe_code)]
//! 单实例调度，工作锁只由短批次持有。Java 业务回调与等待均在退出 JNI 后处理。
use std::sync::atomic::{AtomicU8, Ordering};
use std::sync::{Arc, Mutex};
use touch_compiler::{Op, TaskPlan, END};

pub const MAX_STEPS: u32 = 200_000;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[repr(i32)]
pub enum Status {
    Yield,
    Request,
    Wait,
    End,
    Paused,
    Stopped,
    Error,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[repr(u8)]
pub enum Signal {
    Continue,
    Pause,
    Stop,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Event {
    pub status: Status,
    pub action: i32,
    pub value: i64,
    pub steps: u32,
    pub ops: u64,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Error {
    Invalid,
    Busy,
    Stale,
}

#[derive(Clone, Copy)]
enum Phase {
    Ready,
    Waiting(i32, Option<i32>),
    Done,
}

mod compute;
pub mod frames;

struct Cursor {
    compute: Option<compute::Frame>,
    pc: i32,
    phase: Phase,
    steps: u32,
    ops: u64,
}

impl Cursor {
    fn event(&mut self, status: Status, value: i64) -> Event {
        if matches!(status, Status::Stopped | Status::End | Status::Error) {
            self.phase = Phase::Done;
        }
        Event {
            status,
            action: self.pc,
            value,
            steps: self.steps,
            ops: self.ops,
        }
    }
}

pub struct ExecutionContext {
    plan: Arc<TaskPlan>,
    signal: AtomicU8,
    state: Mutex<Cursor>,
}

impl ExecutionContext {
    /// 启动后独立持有计划，缓存逐出或外部关闭计划句柄不影响执行。
    pub fn start(plan: Arc<TaskPlan>, entry: i32) -> Result<Self, Error> {
        if entry < 0 || entry as u32 != plan.start() {
            return Err(Error::Invalid);
        }
        let compute = plan.compute().map(compute::Frame::new);
        Ok(Self {
            plan,
            signal: AtomicU8::new(0),
            state: Mutex::new(Cursor {
                compute,
                pc: entry,
                phase: Phase::Ready,
                steps: 0,
                ops: 0,
            }),
        })
    }

    /// 停止优先且不可撤销。控制线程无需等待执行锁。
    pub fn signal(&self, signal: Signal) -> Result<(), Error> {
        self.signal
            .fetch_update(Ordering::AcqRel, Ordering::Acquire, |old| {
                (old != Signal::Stop as u8).then_some(signal as u8)
            })
            .map(|_| ())
            .map_err(|_| Error::Stale)
    }

    /// 等待期间不重复派发。只有等待状态和合法出口同时成立才消费回调。
    pub fn resume(&self, ticket: u32, next: i32) -> Result<(), Error> {
        let mut state = self.state.try_lock().map_err(|_| Error::Busy)?;
        if state.steps != ticket || self.signal.load(Ordering::Acquire) == Signal::Stop as u8 {
            return Err(Error::Stale);
        }
        let Phase::Waiting(expected, alternate) = state.phase else {
            return Err(Error::Stale);
        };
        if next != expected && alternate != Some(next) {
            return Err(Error::Invalid);
        }
        state.pc = next;
        state.phase = Phase::Ready;
        Ok(())
    }

    pub fn trace_size(&self) -> Result<usize, Error> {
        let state = self.state.try_lock().map_err(|_| Error::Busy)?;
        state
            .compute
            .as_ref()
            .map(|frame| frame.trace.len())
            .ok_or(Error::Invalid)
    }

    // 在 JNI 输出前释放锁；只让调度方读该批已经完成的赋值。
    pub fn trace(&self) -> Result<Vec<i64>, Error> {
        let state = self.state.try_lock().map_err(|_| Error::Busy)?;
        state
            .compute
            .as_ref()
            .map(|frame| frame.trace.clone())
            .ok_or(Error::Invalid)
    }

    /// 每个动作检查停止与暂停。进入第 200001 步后按原执行器结束，不再进入后续动作。
    pub fn advance(&self, budget: i32) -> Result<Event, Error> {
        if budget <= 0 {
            return Err(Error::Invalid);
        }
        let mut state = self.state.try_lock().map_err(|_| Error::Busy)?;
        if matches!(state.phase, Phase::Done) {
            return Err(Error::Stale);
        }
        let budget = if let Some(frame) = state.compute.as_mut() {
            frame.trace.clear();
            budget.min(4096)
        } else {
            budget
        };
        let limit = state.steps + budget as u32;
        loop {
            match self.signal.load(Ordering::Acquire) {
                1 => return Ok(state.event(Status::Paused, 0)),
                2 => return Ok(state.event(Status::Stopped, 0)),
                _ => {}
            }
            if !matches!(state.phase, Phase::Ready) {
                return Err(Error::Busy);
            }
            if state.pc == END {
                state.ops += 1;
                return Ok(state.event(Status::End, 0));
            }
            if state.steps >= limit {
                return Ok(state.event(Status::Yield, 0));
            }
            let Some(inst) = self.plan.instruction(state.pc as u32) else {
                return Ok(state.event(Status::Error, 1));
            };
            state.ops += 1;
            if inst.op != Op::Start {
                state.steps += 1;
                if state.steps > MAX_STEPS && !matches!(inst.op, Op::Store(_)) {
                    return Ok(state.event(Status::Stopped, 1));
                }
            }
            match inst.op {
                Op::Start => {}
                Op::Data => return Ok(state.event(Status::Error, 2)),
                Op::Loop => {
                    let pc = state.pc;
                    let Some(frame) = state.compute.as_mut() else {
                        return Ok(state.event(Status::Error, 3));
                    };
                    frame.enter(pc);
                }
                Op::Store(index) => {
                    let pc = state.pc;
                    let Some(plan) = self.plan.compute() else {
                        return Ok(state.event(Status::Error, 3));
                    };
                    let Some(frame) = state.compute.as_mut() else {
                        return Ok(state.event(Status::Error, 3));
                    };
                    let ops = frame.store(plan, pc, index);
                    state.ops += ops;
                    if state.steps > MAX_STEPS {
                        return Ok(state.event(Status::Stopped, 1));
                    }
                    if inst.next == END {
                        state.ops += 1;
                        if state.compute.as_mut().is_some_and(|frame| frame.next(plan)) {
                            state.pc = plan.body;
                            continue;
                        }
                    }
                }
                Op::Delay(ms) if ms > 0 => {
                    state.phase = Phase::Waiting(inst.next, None);
                    state.ops += 1;
                    return Ok(state.event(Status::Wait, ms as i64));
                }
                Op::Delay(_) => {}
                Op::Request { alternate } => {
                    state.phase = Phase::Waiting(inst.next, alternate);
                    return Ok(state.event(Status::Request, inst.first_pin as i64));
                }
            }
            state.ops += 1;
            state.pc = inst.next;
        }
    }
}

#[cfg(test)]
mod tests;
