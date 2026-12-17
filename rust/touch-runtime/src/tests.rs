use super::*;
use touch_data::{Snapshot, Value};

fn instance(s: &Snapshot) -> ExecutionContext {
    let plan = Arc::new(TaskPlan::compile(s).unwrap());
    ExecutionContext::start(plan, 0).unwrap()
}

#[test]
fn bounded_stack_and_real_business_steps() {
    let plan = Arc::new(TaskPlan::compile(&Snapshot::chain(50_000)).unwrap());
    let mut threads = vec![];
    for i in 1..=8 {
        let run = ExecutionContext::start(plan.clone(), 0).unwrap();
        threads.push(
            std::thread::Builder::new()
                .stack_size(128 * 1024)
                .spawn(move || {
                    let mut expected = 0;
                    loop {
                        let event = run.advance(i).unwrap();
                        expected = (expected + i as u32).min(50_000);
                        assert_eq!(event.steps, expected);
                        if event.status == Status::End {
                            assert_eq!(event.action, -1);
                            assert_eq!(event.steps, 50_000);
                            assert!(event.ops > event.steps as u64);
                            break;
                        }
                        assert_eq!(event.status, Status::Yield);
                        assert_eq!(event.action, event.steps as i32 + 1);
                    }
                    assert_eq!(run.advance(i), Err(Error::Stale));
                })
                .unwrap(),
        );
    }
    drop(plan);
    for t in threads {
        t.join().unwrap();
    }
}

#[test]
fn guard_exactly_past_limit() {
    let mut s = Snapshot::chain(1);
    s.pins[6].links = s.pins[4].links.clone();
    let run = instance(&s);
    assert_eq!(run.advance(0), Err(Error::Invalid));
    assert_eq!(run.advance(199_999).unwrap().steps, 199_999);
    let last = run.advance(1).unwrap();
    assert_eq!((last.status, last.steps), (Status::Yield, 200_000));
    let stop = run.advance(i32::MAX).unwrap();
    assert_eq!(
        (stop.status, stop.action, stop.steps, stop.value),
        (Status::Stopped, 1, 200_001, 1)
    );
}

#[test]
fn wait_dispatch_and_cancellation() {
    let mut s = Snapshot::chain(2);
    let ty = s.values.ty(s.pins[7].value).unwrap();
    s.pins[7].value = s.values.push(ty, Value::Range(10, 10));
    for cancel in [true, false] {
        let run = instance(&s);
        let event = run.advance(1).unwrap();
        assert_eq!(
            (event.status, event.steps, event.action, event.value),
            (Status::Wait, 1, 1, 10)
        );
        assert_eq!(run.advance(1), Err(Error::Busy));
        assert_eq!(run.resume(event.steps, 1), Err(Error::Invalid));
        run.signal(Signal::Pause).unwrap();
        assert_eq!(run.advance(10).unwrap().status, Status::Paused);
        if cancel {
            run.signal(Signal::Stop).unwrap();
            assert_eq!(run.resume(event.steps, 2), Err(Error::Stale));
            assert_eq!(run.signal(Signal::Continue), Err(Error::Stale));
            assert_eq!(run.advance(10).unwrap().status, Status::Stopped);
        } else {
            run.signal(Signal::Continue).unwrap();
            run.resume(event.steps, 2).unwrap();
            assert_eq!(run.resume(event.steps, 2), Err(Error::Stale));
            let end = run.advance(2).unwrap();
            assert_eq!((end.status, end.steps), (Status::End, 2));
        }
    }
}

#[test]
fn late_callback_cannot_resume_same_target() {
    let mut s = Snapshot::chain(1);
    s.pins[6].links = s.pins[4].links.clone();
    let ty = s.values.ty(s.pins[7].value).unwrap();
    s.pins[7].value = s.values.push(ty, Value::Range(5, 5));
    let run = instance(&s);
    let first = run.advance(8).unwrap();
    run.resume(first.steps, 1).unwrap();
    let second = run.advance(8).unwrap();
    assert_eq!(first.action, second.action);
    assert_eq!(run.resume(first.steps, 1), Err(Error::Stale));
    run.resume(second.steps, 1).unwrap();
    assert_eq!(run.advance(8).unwrap().steps, 3);
}

#[test]
fn pause_separate_from_state_lock_and_empty_chain() {
    let run = instance(&Snapshot::chain(0));
    let guard = run.state.lock().unwrap();
    run.signal(Signal::Pause).unwrap();
    assert_eq!(run.advance(1), Err(Error::Busy));
    drop(guard);
    assert_eq!(run.advance(1).unwrap().status, Status::Paused);
    run.signal(Signal::Continue).unwrap();
    let event = run.advance(1).unwrap();
    assert_eq!((event.status, event.steps), (Status::End, 0));
}
