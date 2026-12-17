//! 只接收单层闭合循环，数据源为局部数值、当前值及单层算术。未知作用域在启动前拒绝。
use super::*;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Slot {
    Integer(i32),
    Double(u64),
}

impl Slot {
    fn read(s: &Snapshot, index: u32) -> Option<Self> {
        match s.values.get(index)? {
            Value::I32(i) => Some(Self::Integer(i)),
            Value::F64(v) => Some(Self::Double(v.to_bits())),
            _ => None,
        }
    }
    fn same_type(self, other: Self) -> bool {
        std::mem::discriminant(&self) == std::mem::discriminant(&other)
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Operand {
    Constant(Slot),
    Current,
    Load(u32),
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Operation {
    Add,
    Sub,
    Mul,
    Div,
    Mod,
}

#[derive(Debug, PartialEq, Eq)]
pub struct Formula {
    pub op: Operation,
    pub inputs: Box<[Operand]>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Source {
    Direct(Operand),
    Formula(u32),
}

#[derive(Debug, PartialEq, Eq)]
pub struct Store {
    pub target: u32,
    pub source: Source,
}

#[derive(Debug, PartialEq, Eq)]
pub struct Loop {
    pub from: i32,
    pub to: i32,
    pub step: i32,
    pub body: i32,
    pub initial: Box<[Slot]>,
    pub stores: Box<[Store]>,
    pub formulas: Box<[Formula]>,
}

impl Loop {
    pub(super) fn retained_bytes(&self) -> usize {
        size_of::<Self>()
            + size_of_val(self.initial.as_ref())
            + size_of_val(self.stores.as_ref())
            + size_of_val(self.formulas.as_ref())
            + self
                .formulas
                .iter()
                .map(|f| size_of_val(f.inputs.as_ref()) + 32)
                .sum::<usize>()
            + 128
    }
}

struct Bindings<'a> {
    snapshot: &'a Snapshot,
    initial: Vec<Slot>,
    formulas: Vec<Formula>,
    by_action: Vec<Option<u32>>,
}

impl Bindings<'_> {
    // UID 只作变量引用。仅接受当前根任务中声明且保存值类型一致的变量。
    fn variable(&self, pin: &PinDef) -> Option<u32> {
        let s = self.snapshot;
        let var = s.variable(0, s.name(pin.uid)?)?;
        self.initial[var as usize]
            .same_type(Slot::read(s, pin.value)?)
            .then_some(var)
    }

    fn input(&self, pin: &PinDef) -> Option<(Operand, Slot)> {
        let s = self.snapshot;
        if pin.out || pin.vertical {
            return None;
        }
        if pin.links.is_empty() {
            let slot = Slot::read(s, pin.value)?;
            return Some((Operand::Constant(slot), slot));
        }
        let index = s.link(pin)? as usize;
        let source = s.pins.get(index)?;
        let action = s.actions.get(source.action as usize)?;
        if !source.out || source.vertical {
            return None;
        }
        match s.name(action.kind)? {
            "FOR_LOGIC" if index == action.pins.start + 6 => {
                Some((Operand::Current, Slot::Integer(0)))
            }
            "GET_VARIABLE" if index == action.pins.start => {
                let var = self.variable(source)?;
                Some((Operand::Load(var), self.initial[var as usize]))
            }
            _ => None,
        }
    }

    fn source(&self, pin: &PinDef) -> Option<(Source, Slot)> {
        let s = self.snapshot;
        if let Some(i) = s.link(pin) {
            let result = s.pins.get(i as usize)?;
            let action = s.actions.get(result.action as usize)?;
            if let Some(id) = self.by_action[result.action as usize] {
                if i as usize == action.pins.start + 2 && result.out {
                    return Some((Source::Formula(id), Slot::Double(0)));
                }
                return None;
            }
        }
        self.input(pin).map(|(op, ty)| (Source::Direct(op), ty))
    }

    // 每次使用都重新读取槽位，不合并、排序或提前求值。
    fn bind_formula(&mut self, pc: usize, op: Operation) -> Result<()> {
        let s = self.snapshot;
        let span = &s.actions[pc].pins;
        let error = |i| Diagnostic::at(pc as i32, Reason::Dependency).pin(span.start + i);
        let pins = &s.pins[span.clone()];
        let dynamic = matches!(op, Operation::Add | Operation::Mul);
        if (dynamic && !(4..=1026).contains(&pins.len())) || (!dynamic && pins.len() != 3) {
            return Err(error(0));
        }
        if !pins[2].out || !matches!(s.values.get(pins[2].value), Some(Value::F64(_))) {
            return Err(error(2));
        }
        let limit = pins.len() - dynamic as usize;
        if dynamic && (!pins[limit].links.is_empty() || pins[limit].out) {
            return Err(error(limit));
        }
        let mut inputs = vec![];
        for (i, pin) in pins[..limit].iter().enumerate() {
            if i != 2 {
                inputs.push(self.input(pin).ok_or_else(|| error(i))?.0);
            }
        }
        self.by_action[pc] = Some(self.formulas.len() as u32);
        self.formulas.push(Formula {
            op,
            inputs: inputs.into_boxed_slice(),
        });
        Ok(())
    }
}

pub(super) fn compile(s: &Snapshot) -> Result<TaskPlan> {
    let scope = Diagnostic::at(-1, Reason::Scope);
    let mut initial = Vec::with_capacity(s.variables.len());
    for var in &s.variables {
        let Some(default) = Slot::read(s, var.value) else {
            return Err(scope);
        };
        let Some(saved) = Slot::read(s, var.saved) else {
            return Err(scope);
        };
        if var.task != 0 || !default.same_type(saved) {
            return Err(scope);
        }
        initial.push(saved);
    }
    let n = s.actions.len();
    let mut bindings = Bindings {
        snapshot: s,
        initial,
        formulas: vec![],
        by_action: vec![None; n],
    };
    let mut start = None;
    let mut frame = None;
    let mut code = Vec::with_capacity(n);
    let mut setters = vec![];
    for (pc, a) in s.actions.iter().enumerate() {
        let bad = |reason| Diagnostic::at(pc as i32, reason);
        let error = |i| bad(Reason::Pin).pin(a.pins.start + i);
        let pins = s.pins.get(a.pins.clone()).ok_or_else(|| bad(Reason::Pin))?;
        let kind = s.name(a.kind).ok_or_else(|| bad(Reason::Action))?;
        if a.task != 0 {
            return Err(bad(Reason::Scope));
        }
        for (i, pin) in pins.iter().enumerate() {
            if pin.action as usize != pc
                || (pin.dynamic && !matches!(kind, "NUMBER_ADD" | "NUMBER_MUL"))
            {
                return Err(error(i));
            }
        }
        let exit = |i: usize| {
            if !execute(s, &pins[i], true) {
                return Err(error(i));
            }
            destination(s, &pins[i]).ok_or_else(|| error(i))
        };
        let (op, next) = match kind {
            "MANUAL_START" => {
                if start.replace(pc as u32).is_some()
                    || pins.len() != 13
                    || !matches!(s.values.get(pins[2].value), Some(Value::Bool(_)))
                {
                    return Err(bad(Reason::Start));
                }
                for (i, p) in pins.iter().enumerate() {
                    if i != 4 && !p.links.is_empty() {
                        return Err(error(i));
                    }
                }
                (Op::Start, exit(4)?)
            }
            "FOR_LOGIC" => {
                if frame.is_some()
                    || pins.len() != 8
                    || !execute(s, &pins[0], false)
                    || !execute(s, &pins[2], false)
                    || !pins[2].links.is_empty()
                    || exit(7)? != END
                {
                    return Err(bad(Reason::Dependency));
                }
                let fixed = |i: usize| match bindings.input(&pins[i]) {
                    Some((Operand::Constant(Slot::Integer(v)), _)) => Ok(v),
                    _ => Err(error(i)),
                };
                if !pins[6].out || !matches!(s.values.get(pins[6].value), Some(Value::I32(_))) {
                    return Err(error(6));
                }
                let body = exit(1)?;
                frame = Some((pc as i32, fixed(3)?, fixed(4)?, fixed(5)?, body));
                (Op::Loop, body)
            }
            "SET_VARIABLE" => {
                if pins.len() != 4
                    || !execute(s, &pins[0], false)
                    || pins[2].out
                    || pins[3].out
                    || !pins[3].links.is_empty()
                    || !matches!(s.values.get(pins[3].value), Some(Value::Bool(false)))
                {
                    return Err(bad(Reason::Dependency));
                }
                let id = setters.len() as u32;
                setters.push(pc);
                (Op::Store(id), exit(1)?)
            }
            "GET_VARIABLE" => {
                if pins.len() != 1 || !pins[0].out || bindings.variable(&pins[0]).is_none() {
                    return Err(error(0));
                }
                (Op::Data, END)
            }
            _ => {
                let op = match kind {
                    "NUMBER_ADD" => Operation::Add,
                    "NUMBER_SUB" => Operation::Sub,
                    "NUMBER_MUL" => Operation::Mul,
                    "NUMBER_DIV" => Operation::Div,
                    "NUMBER_MOD" => Operation::Mod,
                    _ => return Err(bad(Reason::Action)),
                };
                bindings.bind_formula(pc, op)?;
                (Op::Data, END)
            }
        };
        code.push(Instruction {
            op,
            next,
            first_pin: a.pins.start as u32,
        });
    }

    let Some(start) = start else {
        return Err(scope);
    };
    let Some((pc, from, to, step, body)) = frame else {
        return Err(scope);
    };
    if code[start as usize].next != pc || body == END {
        return Err(scope);
    }
    // 闭合循环的执行链必须经过所有写入一次。发现回边或空转体则保持 Java。
    let mut walk = body;
    for _ in 0..setters.len() {
        let Some(Instruction {
            op: Op::Store(_),
            next,
            ..
        }) = code.get(walk as usize)
        else {
            return Err(scope);
        };
        walk = *next;
    }
    if walk != END {
        return Err(scope);
    }
    let mut stores = Vec::with_capacity(setters.len());
    for pc in setters {
        let idx = s.actions[pc].pins.start + 2;
        let pin = &s.pins[idx];
        let error = || Diagnostic::at(pc as i32, Reason::Dependency).pin(idx);
        let target = bindings.variable(pin).ok_or_else(error)?;
        let (source, ty) = bindings.source(pin).ok_or_else(error)?;
        if !ty.same_type(bindings.initial[target as usize]) {
            return Err(error());
        }
        stores.push(Store { target, source });
    }
    Ok(TaskPlan {
        code: code.into_boxed_slice(),
        start,
        compute: Some(Box::new(Loop {
            from,
            to,
            step,
            body,
            initial: bindings.initial.into_boxed_slice(),
            formulas: bindings.formulas.into_boxed_slice(),
            stores: stores.into_boxed_slice(),
        })),
    })
}
