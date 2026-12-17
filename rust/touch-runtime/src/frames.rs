//! 子任务与并行分支的独立控制栈。Java 处理参数、系统业务和线程池，Rust 选择下一入口。
use std::collections::HashSet;
use std::sync::{Arc, Mutex};

#[derive(Debug, PartialEq, Eq)]
pub enum Error {
    Invalid,
    Stale,
    Recursion,
}

type Result<T> = std::result::Result<T, Error>;
const END: i32 = -1;
const DEPTH: usize = 64;
mod control;

#[derive(Debug, PartialEq, Eq, Clone, Copy)]
#[repr(i32)]
pub enum Kind {
    Action = 0,
    Call,
    Enter,
    Return,
    Parallel,
    Leave,
    Done,
    Sequence,
    Loop,
    Break,
    Repeat,
    Complete,
    Conditional,
}

struct Node {
    task: i32,
    kind: Kind,
    outputs: Box<[i32]>,
}

struct Program(Vec<Node>);

impl Program {
    /// 每个执行入口一行，内容为任务下标、动作类别、出口数量、目标表。-1 表示本层结束。
    fn decode(data: &[i64]) -> Result<Self> {
        fn take(data: &[i64], i: &mut usize) -> Result<i32> {
            let value = *data.get(*i).ok_or(Error::Invalid)?;
            *i += 1;
            value.try_into().map_err(|_| Error::Invalid)
        }
        let mut rows = vec![];
        let mut i = 0;
        while i < data.len() {
            let task = take(data, &mut i)?;
            let kind = match take(data, &mut i)? {
                0 => Kind::Action,
                1 => Kind::Call,
                2 => Kind::Enter,
                3 => Kind::Return,
                4 => Kind::Parallel,
                7 => Kind::Sequence,
                8 => Kind::Loop,
                9 => Kind::Break,
                12 => Kind::Conditional,
                _ => return Err(Error::Invalid),
            };
            let count = take(data, &mut i)?;
            if task < 0
                || !(0..=65536).contains(&count)
                || rows.len() >= 500_000
                || (count == 0) != (kind == Kind::Return)
                || (kind == Kind::Call && count < 2)
                || (matches!(kind, Kind::Enter | Kind::Break) && count != 1)
                || (matches!(kind, Kind::Loop | Kind::Conditional) && count != 2)
                || count as usize > data.len() - i
            {
                return Err(Error::Invalid);
            }
            let outputs = (0..count)
                .map(|_| take(data, &mut i))
                .collect::<Result<Vec<_>>>()?;
            rows.push(Node {
                task,
                kind,
                outputs: outputs.into_boxed_slice(),
            });
        }
        for row in &rows {
            for (index, &target) in row.outputs.iter().enumerate() {
                let enter = row.kind == Kind::Call && index == 0;
                if target == END
                    && (row.kind == Kind::Break || row.kind == Kind::Loop && index == 0)
                {
                    return Err(Error::Invalid);
                }
                if target == END && !enter {
                    continue;
                }
                let next = rows.get(target as usize).ok_or(Error::Invalid)?;
                if row.kind == Kind::Break && next.kind != Kind::Loop {
                    return Err(Error::Invalid);
                }
                if enter != (next.kind == Kind::Enter) || enter != (row.task != next.task) {
                    return Err(Error::Invalid);
                }
            }
        }
        Ok(Self(rows))
    }
}

#[derive(Debug, PartialEq, Eq, Clone, Copy)]
pub struct Event {
    pub ticket: i64,
    pub pc: i32,
    pub kind: Kind,
    pub caller: i32,
    pub depth: usize,
    pub steps: u32,
    pub value: i32,
}

// 任务、调用点和出口映射来自只读计划，Java 在相同深度保留参数、运行副本和日志。
struct CallFrame {
    base: usize,
    task: i32,
    caller: i32,
}

struct State {
    frames: Vec<CallFrame>,
    controls: Vec<control::Control>,
    pending: Option<Kind>,
    value: i32,
    pc: i32,
    ticket: i64,
    closed: bool,
    steps: u32,
    branches: HashSet<usize>,
}

pub struct Frames {
    plan: Arc<Program>,
    state: Mutex<State>,
}

impl Frames {
    pub fn open(data: &[i64], entry: i32) -> Result<Self> {
        let plan = Arc::new(Program::decode(data)?);
        if entry != END
            && !plan
                .0
                .get(entry as usize)
                .is_some_and(|r| r.task == 0 && r.kind != Kind::Enter)
        {
            return Err(Error::Invalid);
        }
        Ok(Self::new(plan, entry, 0))
    }

    fn new(plan: Arc<Program>, entry: i32, task: i32) -> Self {
        Self {
            plan,
            state: Mutex::new(State {
                frames: vec![CallFrame {
                    task,
                    caller: END,
                    base: 0,
                }],
                controls: vec![],
                pending: None,
                value: 0,
                pc: entry,
                ticket: 0,
                closed: false,
                steps: 0,
                branches: HashSet::new(),
            }),
        }
    }

    /// 每个分支编号每批只能消费一次。子实例共享计划，独立保存当前位置与调用栈。
    pub fn fork(&self, ticket: i64, index: i32) -> Result<Self> {
        let mut state = self.state.lock().map_err(|_| Error::Invalid)?;
        if state.closed || ticket <= 0 || state.ticket != ticket || index <= 0 {
            return Err(Error::Stale);
        }
        let row = self.plan.0.get(state.pc as usize).ok_or(Error::Invalid)?;
        if row.kind != Kind::Parallel {
            return Err(Error::Invalid);
        }
        let entry = *row.outputs.get(index as usize).ok_or(Error::Invalid)?;
        if !state.branches.insert(index as usize) {
            return Err(Error::Stale);
        }
        Ok(Self::new(self.plan.clone(), entry, row.task))
    }

    pub fn cancel(&self) -> Result<()> {
        self.state.lock().map_err(|_| Error::Invalid)?.closed = true;
        Ok(())
    }

    /// 票据只在本次运行和本次请求内有效。错误或取消后不允许重放已产生副作用的动作。
    pub fn advance(&self, ticket: i64, edge: i32) -> Result<Event> {
        self.control(ticket, edge, [0; 3])
    }

    pub fn control(&self, ticket: i64, edge: i32, range: [i32; 3]) -> Result<Event> {
        let mut s = self.state.lock().map_err(|_| Error::Invalid)?;
        if s.closed || ticket != s.ticket {
            return Err(Error::Stale);
        }
        s.closed = true;
        if ticket != 0 {
            self.resume(&mut s, edge, range)?;
            s.proceed(&self.plan)?;
        } else if edge != 0 {
            return Err(Error::Invalid);
        }
        let frame = s.frames.last().ok_or(Error::Invalid)?;
        let caller = frame.caller;
        let kind = if let Some(action) = s.pending {
            action
        } else if s.pc == END {
            if caller == END {
                Kind::Done
            } else {
                Kind::Leave
            }
        } else {
            let node = self.plan.0.get(s.pc as usize).ok_or(Error::Invalid)?;
            if node.task != frame.task {
                return Err(Error::Invalid);
            }
            s.steps += 1;
            node.kind
        };
        s.branches.clear();
        s.ticket += 1;
        s.closed = kind == Kind::Done;
        Ok(Event {
            ticket: s.ticket,
            pc: s.pc,
            kind,
            caller,
            depth: s.frames.len(),
            steps: s.steps,
            value: s.value,
        })
    }

    fn resume(&self, s: &mut State, edge: i32, range: [i32; 3]) -> Result<()> {
        if s.steps > super::MAX_STEPS {
            return Err(Error::Stale);
        }
        let pc = s.pc;
        s.value = 0;
        if let Some(pending) = s.pending.take() {
            if edge != 0 {
                return Err(Error::Invalid);
            }
            let outputs = &self.plan.0[pc as usize].outputs;
            s.pc = if pending == Kind::Repeat {
                outputs[0]
            } else {
                *outputs.last().ok_or(Error::Invalid)?
            };
            return Ok(());
        }
        let kind = if pc == END {
            Kind::Leave
        } else {
            self.plan.0[pc as usize].kind
        };
        if matches!(kind, Kind::Return | Kind::Leave) {
            if s.frames.len() < 2 || edge <= 0 {
                return Err(Error::Invalid);
            }
            let parent = s.frames.pop().ok_or(Error::Invalid)?;
            s.controls.truncate(parent.base);
            let call = &self.plan.0[parent.caller as usize];
            s.pc = *call.outputs.get(edge as usize).ok_or(Error::Invalid)?;
        } else {
            let row = &self.plan.0[pc as usize];
            if matches!(
                kind,
                Kind::Parallel | Kind::Call | Kind::Loop | Kind::Sequence | Kind::Break
            ) && edge != 0
            {
                return Err(Error::Invalid);
            }
            if s.begin(&self.plan, kind, range)? {
                return Ok(());
            }
            let edge = if kind == Kind::Conditional && (0..=1).contains(&edge) {
                1 - edge
            } else {
                edge
            };
            s.pc = *row.outputs.get(edge as usize).ok_or(Error::Invalid)?;
            if kind == Kind::Call {
                let task = self.plan.0[s.pc as usize].task;
                if s.frames.len() >= DEPTH || s.frames.iter().any(|f| f.task == task) {
                    return Err(Error::Recursion);
                }
                s.frames.push(CallFrame {
                    task,
                    caller: pc,
                    base: s.controls.len(),
                });
            }
        }
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn nested_call_with_alternate_return_and_implicit_leave() {
        let data = [
            0, 1, 3, 1, -1, 6, 1, 2, 1, 2, 1, 1, 2, 3, 5, 2, 2, 1, -1, 2, 3, 0, 1, 3, 0, 0, 0, 1,
            -1,
        ];
        let frames = Frames::open(&data, 0).unwrap();
        let mut event = frames.advance(0, 0).unwrap();
        for (edge, kind, depth, pc) in [
            (0, Kind::Enter, 2, 1),
            (0, Kind::Call, 2, 2),
            (0, Kind::Enter, 3, 3),
            (0, Kind::Leave, 3, -1),
            (1, Kind::Return, 2, 5),
            (2, Kind::Action, 1, 6),
            (0, Kind::Done, 1, -1),
        ] {
            let last = event.ticket;
            event = frames.advance(last, edge).unwrap();
            assert_eq!((event.kind, event.depth, event.pc), (kind, depth, pc));
            assert_eq!(frames.advance(last, edge), Err(Error::Stale));
        }
        assert_eq!(event.steps, 6);
        assert_eq!(frames.advance(event.ticket, 0), Err(Error::Stale));
    }

    #[test]
    fn branches_share_readonly_code_and_expire_on_resume() {
        let mut data = vec![0, 4, 9, -1];
        data.extend([1; 8]);
        data.extend([0, 0, 1, -1]);
        let frames = Arc::new(Frames::open(&data, 0).unwrap());
        let ticket = frames.advance(0, 0).unwrap().ticket;
        let mut workers = vec![];
        for i in 1..=8 {
            let f = frames.clone();
            workers.push(std::thread::spawn(move || {
                let branch = f.fork(ticket, i).unwrap();
                assert!(matches!(f.fork(ticket, i), Err(Error::Stale)));
                assert_eq!(branch.advance(0, 0).unwrap().pc, 1);
                if i % 2 == 0 {
                    branch.cancel().unwrap();
                    assert_eq!(branch.advance(1, 0), Err(Error::Stale));
                } else {
                    assert_eq!(branch.advance(1, 0).unwrap().kind, Kind::Done);
                }
            }));
        }
        for w in workers {
            w.join().unwrap();
        }
        assert_eq!(frames.advance(ticket, 0).unwrap().kind, Kind::Done);
        assert!(matches!(frames.fork(ticket, 1), Err(Error::Stale)));
    }

    #[test]
    fn nested_loop_break_and_sequence_complete_once() {
        let data = [
            0, 7, 4, 1, -1, 6, 7, // 顺序 → 正向外层、空分支、分支 6、完成 7
            0, 8, 2, 2, 5, // 外层 body → 2，完成 5
            0, 8, 2, 3, -1, // 倒序内层 body → 3
            0, 12, 2, 4, -1, // 条件为真时中断内层循环
            0, 9, 1, 2, 0, 0, 1, -1, 0, 0, 1, -1, 0, 0, 1, -1,
        ];
        let frames = Frames::open(&data, 0).unwrap();
        let mut sequence = vec![];
        let mut event = frames.advance(0, 0).unwrap();
        let mut inner = 0;
        let mut steps = 0;
        while event.kind != Kind::Done {
            let mut range = [0; 3];
            let mut edge = 0;
            match event.kind {
                Kind::Loop => range = if event.pc == 1 { [1, 2, 0] } else { [5, 1, -2] },
                Kind::Conditional => edge = i32::from(inner == 3),
                Kind::Repeat => {
                    if event.pc == 2 {
                        inner = event.value;
                    }
                    sequence.push(event.value);
                }
                Kind::Complete => sequence.push(100 + event.pc),
                Kind::Action => sequence.push(200 + event.pc),
                _ => {}
            }
            if !matches!(event.kind, Kind::Repeat | Kind::Complete) {
                steps += 1;
            }
            assert_eq!(event.steps, steps);
            assert!(event.ticket < 40);
            event = frames.control(event.ticket, edge, range).unwrap();
        }
        assert_eq!(
            sequence,
            [1, 5, 3, 102, 2, 5, 3, 102, 101, 205, 206, 100, 207]
        );
    }

    #[test]
    fn recursion_guard_and_bounds() {
        assert!(Frames::open(&[0, 1, 2, 0, -1], 0).is_err());
        assert!(Frames::open(&[0, 4, i64::MAX], 0).is_err());
        let frames = Frames::open(
            &[0, 1, 2, 1, -1, 1, 2, 1, 2, 1, 1, 2, 3, -1, 0, 2, 1, -1],
            0,
        )
        .unwrap();
        for ticket in 0..3 {
            frames.advance(ticket, 0).unwrap();
        }
        assert_eq!(frames.advance(3, 0), Err(Error::Recursion));
        assert_eq!(frames.advance(3, 0), Err(Error::Stale));
    }
}
