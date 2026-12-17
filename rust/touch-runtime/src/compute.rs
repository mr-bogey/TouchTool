//! 每个实例独立保存循环当前值、本地变量和待交付通知。每批最多 4096 步。
use touch_compiler::{Formula, Loop, Operand, Operation, Slot, Source};

pub(super) struct Frame {
    current: i32,
    variables: Box<[Slot]>,
    pub(super) trace: Vec<i64>,
}

impl Frame {
    pub(super) fn new(plan: &Loop) -> Self {
        Self {
            current: plan.from,
            variables: plan.initial.clone(),
            trace: Vec::new(),
        }
    }

    pub(super) fn enter(&mut self, pc: i32) {
        self.trace
            .extend_from_slice(&[pc as i64, -1, 0, self.current as i64]);
    }

    fn load(&self, op: Operand) -> Slot {
        match op {
            Operand::Constant(v) => v,
            Operand::Load(i) => self.variables[i as usize],
            Operand::Current => Slot::Integer(self.current),
        }
    }

    fn eval(&self, formula: &Formula) -> Slot {
        let mut values = formula.inputs.iter().map(|v| match self.load(*v) {
            Slot::Integer(i) => i as f64,
            Slot::Double(bits) => f64::from_bits(bits),
        });
        let result = match formula.op {
            Operation::Add => values.fold(0.0, |a, b| a + b),
            Operation::Mul => values.fold(1.0, |a, b| a * b),
            Operation::Sub | Operation::Div | Operation::Mod => {
                // 已在编译时确认二元运算的针脚形状。除零时返回 Java 重置后的正零。
                let a = values.next().unwrap();
                let b = values.next().unwrap();
                match formula.op {
                    Operation::Sub => a - b,
                    _ if b == 0.0 => 0.0,
                    Operation::Div => a / b,
                    _ => a % b,
                }
            }
        };
        Slot::Double(result.to_bits())
    }

    pub(super) fn store(&mut self, plan: &Loop, pc: i32, id: u32) -> u64 {
        let assignment = &plan.stores[id as usize];
        let (value, ops) = match assignment.source {
            Source::Direct(op) => (self.load(op), 1),
            Source::Formula(index) => {
                let f = &plan.formulas[index as usize];
                (self.eval(f), 2 * f.inputs.len() as u64)
            }
        };
        self.variables[assignment.target as usize] = value;
        let raw = match value {
            Slot::Integer(i) => i as i64,
            Slot::Double(bits) => bits as i64,
        };
        self.trace.extend_from_slice(&[
            pc as i64,
            assignment.target as i64,
            raw,
            self.current as i64,
        ]);
        ops + 1
    }

    /// 与 Java int 溢出及 Math.abs(MIN_VALUE) 一致。每次迭代至少消耗一个业务步。
    pub(super) fn next(&mut self, plan: &Loop) -> bool {
        let step = if plan.step == 0 {
            1
        } else {
            plan.step.wrapping_abs()
        };
        let ascending = plan.from <= plan.to;
        let next = if ascending {
            self.current.wrapping_add(step)
        } else {
            self.current.wrapping_sub(step)
        };
        if (ascending && next <= plan.to) || (!ascending && next >= plan.to) {
            self.current = next;
            true
        } else {
            false
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn evaluate(op: Operation, values: &[f64]) -> f64 {
        let frame = Frame {
            current: 0,
            variables: Box::new([]),
            trace: vec![],
        };
        let inputs = values
            .iter()
            .map(|v| Operand::Constant(Slot::Double(v.to_bits())))
            .collect();
        let Slot::Double(bits) = frame.eval(&Formula { op, inputs }) else {
            panic!("公式结果必须为 double")
        };
        f64::from_bits(bits)
    }

    #[test]
    fn division_modulo_signed_zero_and_special_values() {
        for op in [Operation::Mod, Operation::Div] {
            for zero in [0.0, -0.0] {
                assert_eq!(evaluate(op, &[-5.0, zero]).to_bits(), 0);
                assert_eq!(evaluate(op, &[f64::NAN, zero]).to_bits(), 0);
            }
            assert!(evaluate(op, &[f64::NAN, 2.0]).is_nan());
        }
        assert_eq!(evaluate(Operation::Mod, &[-5.0, 3.0]), -2.0);
        assert_eq!(
            evaluate(Operation::Mod, &[-6.0, 3.0]).to_bits(),
            (-0.0f64).to_bits()
        );
        assert_eq!(
            evaluate(Operation::Div, &[f64::INFINITY, -1.0]),
            f64::NEG_INFINITY
        );
        assert_eq!(
            evaluate(Operation::Sub, &[-0.0, 0.0]).to_bits(),
            (-0.0f64).to_bits()
        );
        assert!(evaluate(Operation::Mul, &[0.0, f64::INFINITY]).is_nan());
    }

    #[test]
    fn dynamic_order_changes_rounding() {
        assert_eq!(evaluate(Operation::Add, &[1e30, 1.0, -1e30]), 0.0);
        assert_eq!(evaluate(Operation::Add, &[1e30, -1e30, 1.0]), 1.0);
        for n in [10, 50, 100, 1024] {
            let values: Vec<f64> = (1..=n).map(f64::from).collect();
            assert_eq!(
                evaluate(Operation::Add, &values),
                f64::from(n * (n + 1)) / 2.0
            );
        }
    }
}
