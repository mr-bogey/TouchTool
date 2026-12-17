//! 复合动作均在 Rust 持有继续位置，Java 只读入口参数、写回当前值和关闭日志。
use super::{Error, Kind, Program, Result, State, END};

enum StateKind {
    Sequence(usize),
    Loop {
        current: i32,
        to: i32,
        step: i32,
        ascending: bool,
        broken: bool,
    },
}

pub(super) struct Control {
    pc: i32,
    state: StateKind,
}

impl State {
    fn ready(&mut self, kind: Kind, pc: i32, value: i32) {
        self.pending = Some(kind);
        self.pc = pc;
        self.value = value;
    }

    /// 控制帧与调用帧分离。进入子任务后，只能修改本层控制状态。
    pub(super) fn begin(&mut self, program: &Program, kind: Kind, range: [i32; 3]) -> Result<bool> {
        let row = &program.0[self.pc as usize];
        if kind == Kind::Break {
            let base = self.frames.last().ok_or(Error::Invalid)?.base;
            for item in self.controls[base..].iter_mut().rev() {
                if item.pc == row.outputs[0] {
                    if let StateKind::Loop { broken, .. } = &mut item.state {
                        *broken = true;
                    }
                    break;
                }
            }
            self.pc = END;
            return Ok(true);
        }
        if !matches!(kind, Kind::Sequence | Kind::Loop) {
            return Ok(false);
        }
        if self.controls.len() >= 1024 {
            return Err(Error::Recursion);
        }
        let pc = self.pc;
        if kind == Kind::Sequence {
            self.controls.push(Control {
                pc,
                state: StateKind::Sequence(0),
            });
            self.pc = END;
        } else {
            let [current, to, step] = range;
            let step = if step == 0 { 1 } else { step.wrapping_abs() };
            self.controls.push(Control {
                pc,
                state: StateKind::Loop {
                    current,
                    to,
                    step,
                    ascending: current <= to,
                    broken: false,
                },
            });
            self.ready(Kind::Repeat, pc, current);
        }
        Ok(true)
    }

    /// 只有分支自然结束才走下一分支。显式子任务返回由调用栈直接清除该层上的控制帧。
    pub(super) fn proceed(&mut self, program: &Program) -> Result<()> {
        let base = self.frames.last().ok_or(Error::Invalid)?.base;
        if self.pc != END || self.controls.len() <= base {
            return Ok(());
        }
        let top = self.controls.last_mut().ok_or(Error::Invalid)?;
        let pc = top.pc;
        match &mut top.state {
            StateKind::Sequence(next) => {
                let outputs = &program.0[pc as usize].outputs;
                while *next + 1 < outputs.len() {
                    self.pc = outputs[*next];
                    *next += 1;
                    if self.pc != END {
                        return Ok(());
                    }
                }
            }
            StateKind::Loop {
                current,
                to,
                step,
                ascending,
                broken,
            } => {
                let v = if *ascending {
                    current.wrapping_add(*step)
                } else {
                    current.wrapping_sub(*step)
                };
                if !*broken && (if *ascending { v <= *to } else { v >= *to }) {
                    *current = v;
                    self.ready(Kind::Repeat, pc, v);
                    return Ok(());
                }
            }
        }
        self.controls.pop();
        self.ready(Kind::Complete, pc, 0);
        Ok(())
    }
}
