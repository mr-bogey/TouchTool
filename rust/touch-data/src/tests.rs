use super::*;

#[test]
fn copy_bits_and_utf16() {
    let ty = TypeDef {
        kind: 1,
        sub_type: 2,
    };
    let mut store = ValueStore::default();
    let mut utf: Vec<u16> = "中文🙂".encode_utf16().collect();
    utf.push(0xd800);
    let text: Arc<[u16]> = utf.into();
    let cases = [
        Value::Bool(false),
        Value::I32(i32::MIN),
        Value::I64(i64::MAX),
        Value::Range(-9, 4),
        Value::F32(f32::INFINITY),
        Value::F64(f64::NEG_INFINITY),
        Value::Point(12, -1),
        Value::Rect(2, 4, 8, 11),
        Value::Null,
        Value::Text(text.clone()),
        Value::Text(Arc::default()),
    ];
    for v in cases {
        let i = store.push(ty, v.clone());
        assert_eq!(store.ty(i), Some(ty));
        assert_eq!(store.get(i), Some(v));
    }
    let f = store.push(ty, Value::F64(f64::from_bits(0x7ff8000000000042)));
    let Value::F64(v) = store.get(f).unwrap() else {
        panic!()
    };
    assert_eq!(v.to_bits(), 0x7ff8000000000042);
    let mut run = store.clone();
    assert!(run.set(1, Value::I32(23)));
    assert!(!run.set(1, Value::I64(23)));
    assert_eq!(store.get(1), Some(Value::I32(i32::MIN)));
    assert_eq!(run.get(1), Some(Value::I32(23)));
    let Value::Text(ref v) = run.get(9).unwrap() else {
        panic!()
    };
    assert!(Arc::ptr_eq(&text, v));
    assert_eq!(v.len(), 5);
    assert_eq!(v.get(2..3), Some([0xd83d].as_slice()));
    assert_eq!(v.get(5..5), Some([].as_slice()));
    assert_eq!(v.get(5..6), None);
    assert_eq!(store.get(u32::MAX), None);
}

#[test]
fn collection_aliases_do_not_escape_runs() {
    let mut c = Collections::default();
    let a = c.list(vec![Value::I32(1)]);
    let map = c.map();
    c.entries(&map).unwrap().insert(Key::I32(0), a.clone());
    let mut other = c.clone();
    let alias = c.entries(&map).unwrap()[&Key::I32(0)].clone();
    c.items(&alias).unwrap().push(Value::I32(2));
    assert_eq!(c.items(&a).unwrap().len(), 2);
    assert_eq!(other.items(&a).unwrap().len(), 1);
    assert!(other.items(&map).is_none());
}

#[test]
fn ten_thousand_actions() {
    let s = Snapshot::chain(9999);
    assert_eq!(s.tasks.len(), 1);
    assert_eq!(s.actions.len(), 10000);
    assert_eq!(s.task("unknown"), None);
    assert_eq!(s.action(0, "unknown"), None);
    for (i, a) in s.actions.iter().enumerate() {
        assert_eq!(s.action(a.task, s.name(a.id).unwrap()), Some(i as u32));
        for p in a.pins.clone() {
            let pin = &s.pins[p];
            assert_eq!(s.pin(i as u32, s.name(pin.id).unwrap()), Some(p as u32));
            if pin.vertical && pin.out && i < 9999 {
                let target = &s.pins[s.link(pin).unwrap() as usize];
                assert_eq!(target.action, i as u32 + 1);
                assert_eq!(s.link(target), Some(p as u32));
            }
        }
    }
}

fn words(data: &mut Vec<u8>, values: &[u32]) {
    for v in values {
        data.extend_from_slice(&v.to_le_bytes());
    }
}

#[test]
fn scope_bounds_and_bad_payloads() {
    let mut data = b"TTD1".to_vec();
    words(&mut data, &[8, 3, 0, 0, 2, 0, 4]);
    for s in [
        "root", "child", "sibling", "id", "v1", "v2", "NUMBER", "INTEGER",
    ] {
        words(&mut data, &[s.len() as u32]);
        data.extend_from_slice(s.as_bytes());
    }
    words(&mut data, &[0, 0, u32::MAX, 0, 1, 1, 0, 0, 2, 2, 0, 0]);
    words(&mut data, &[3, 4, 0, 0, 1, 3, 5, 1, 2, 3]);
    for _ in 0..4 {
        words(&mut data, &[6, 7, 3]);
    }
    words(&mut data, &[0, 1, 2, 3]);
    let s = Snapshot::decode(&data).unwrap();
    assert_eq!(s.variable(0, "id"), Some(0));
    assert_eq!(s.variable(1, "id"), Some(1));
    assert_eq!(s.variable(2, "id"), Some(0));
    assert_eq!(s.variable(3, "id"), None);
    for end in 0..data.len() {
        assert!(Snapshot::decode(&data[..end]).is_err());
    }
    for index in 0..data.len() {
        let mut changed = data.clone();
        changed[index] = 0xff;
        let _ = Snapshot::decode(&changed);
    }
    data.push(0);
    assert_eq!(Snapshot::decode(&data).unwrap_err().field, "trailing");
}
