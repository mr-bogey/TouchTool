use super::*;

#[test]
fn releases_compiler_indexes_and_preserves_action_order() {
    let s = Snapshot::chain(10000);
    let p = TaskPlan::compile(&s).unwrap();
    assert_eq!(p, TaskPlan::compile(&s).unwrap());
    drop(s);
    assert_eq!(p.start(), 0);
    for i in 0..=10000 {
        let inst = p.instruction(i).unwrap();
        assert_eq!(inst.op, if i == 0 { Op::Start } else { Op::Delay(0) });
        assert_eq!(inst.first_pin, if i == 0 { 0 } else { 5 + 3 * (i - 1) });
        assert_eq!(inst.next, if i == 10000 { END } else { i as i32 + 1 });
    }
    assert!(p.retained_bytes() < 200_000);
}

#[test]
fn diagnostics_precede_any_execution() {
    let mut s = Snapshot::chain(3);
    s.pins[4].links = 0..0;
    s.pins[13].dynamic = true;
    assert_eq!(
        TaskPlan::compile(&s),
        Err(Diagnostic {
            action: 3,
            pin: 13,
            reason: Reason::Dynamic
        })
    );
    s.pins[13].dynamic = false;
    s.pins[13].links = 0..1;
    assert_eq!(
        TaskPlan::compile(&s).unwrap_err().reason,
        Reason::Dependency
    );
    s.pins[13].links = 0..0;
    s.actions[1].kind = u32::MAX;
    assert_eq!(TaskPlan::compile(&s).unwrap_err().reason, Reason::Action);
    assert_eq!(TaskPlan::decode(&[]).unwrap_err().reason, Reason::Wire);
}

#[test]
fn parameters_and_links_are_frozen() {
    let mut s = Snapshot::chain(2);
    let original = TaskPlan::compile(&s).unwrap();
    let ty = s.values.ty(s.pins[7].value).unwrap();
    s.pins[7].value = s.values.push(ty, Value::Range(12, 12));
    s.pins[6].links = 0..0;
    let new = TaskPlan::compile(&s).unwrap();
    assert_eq!(new.instruction(1).unwrap().op, Op::Delay(12));
    assert_eq!(new.instruction(1).unwrap().next, END);
    assert_eq!(original.instruction(1).unwrap().op, Op::Delay(0));
    assert_eq!(original.instruction(1).unwrap().next, 2);
    s.pins[7].value = s.values.push(ty, Value::Range(12, 10));
    assert_eq!(TaskPlan::compile(&s).unwrap_err().reason, Reason::Random);
    s.pins[7].value = s.values.push(ty, Value::Range(-1, -1));
    assert_eq!(
        TaskPlan::compile(&s).unwrap().instruction(1).unwrap().op,
        Op::Delay(0)
    );
    s.links[0] = 6;
    assert_eq!(
        TaskPlan::compile(&s).unwrap_err().reason,
        Reason::Destination
    );
}
