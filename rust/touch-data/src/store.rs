use std::sync::Arc;

/// 原始槽位值。字符串保留 UTF-16 码元，允许单独的代理项。
#[derive(Clone, Debug, PartialEq)]
pub enum Value {
    Null,
    Execute,
    Bool(bool),
    I32(i32),
    I64(i64),
    F32(f32),
    F64(f64),
    Range(i32, i32),
    Text(Arc<[u16]>),
    External(u32),
    Point(i32, i32),
    Rect(i32, i32, i32, i32),
    List(u32),
    Map(u32),
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct TypeDef {
    pub kind: u32,
    pub sub_type: u32,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Slot {
    Null,
    Execute,
    Bool(u32),
    I32(u32),
    I64(u32),
    F32(u32),
    F64(u32),
    Range(u32),
    Text(u32),
    External(u32),
    Point(u32),
    Rect(u32),
    List(u32),
    Map(u32),
}

/// 每个实例复制类型分区和可变集合，文本引用只读共享。External 仅在 Java 持有者内有效。
#[derive(Clone, Debug, Default)]
pub struct ValueStore {
    types: Vec<TypeDef>,
    slots: Vec<Slot>,
    booleans: Vec<bool>,
    ints: Vec<i32>,
    longs: Vec<i64>,
    floats: Vec<f32>,
    doubles: Vec<f64>,
    ranges: Vec<(i32, i32)>,
    texts: Vec<Arc<[u16]>>,
    points: Vec<(i32, i32)>,
    rects: Vec<(i32, i32, i32, i32)>,
}

fn append<T>(values: &mut Vec<T>, value: T) -> u32 {
    let i = values.len() as u32;
    values.push(value);
    i
}

impl ValueStore {
    /// 计划创建后原常量表只借读，创建实例时再复制。
    pub fn push(&mut self, ty: TypeDef, value: Value) -> u32 {
        let slot = match value {
            Value::Null => Slot::Null,
            Value::Execute => Slot::Execute,
            Value::Bool(v) => Slot::Bool(append(&mut self.booleans, v)),
            Value::I32(v) => Slot::I32(append(&mut self.ints, v)),
            Value::I64(v) => Slot::I64(append(&mut self.longs, v)),
            Value::F32(v) => Slot::F32(append(&mut self.floats, v)),
            Value::F64(v) => Slot::F64(append(&mut self.doubles, v)),
            Value::Range(a, b) => Slot::Range(append(&mut self.ranges, (a, b))),
            Value::Text(v) => Slot::Text(append(&mut self.texts, v)),
            Value::Point(x, y) => Slot::Point(append(&mut self.points, (x, y))),
            Value::Rect(l, t, r, b) => Slot::Rect(append(&mut self.rects, (l, t, r, b))),
            Value::External(i) => Slot::External(i),
            Value::List(i) => Slot::List(i),
            Value::Map(i) => Slot::Map(i),
        };
        self.types.push(ty);
        append(&mut self.slots, slot)
    }

    pub fn len(&self) -> usize {
        self.slots.len()
    }
    pub fn is_empty(&self) -> bool {
        self.slots.is_empty()
    }
    pub fn ty(&self, index: u32) -> Option<TypeDef> {
        self.types.get(index as usize).copied()
    }

    /// 按槽号读取，越界不会落到第零项。
    pub fn get(&self, index: u32) -> Option<Value> {
        Some(match *self.slots.get(index as usize)? {
            Slot::Null => Value::Null,
            Slot::Execute => Value::Execute,
            Slot::Bool(i) => Value::Bool(self.booleans[i as usize]),
            Slot::I32(i) => Value::I32(self.ints[i as usize]),
            Slot::I64(i) => Value::I64(self.longs[i as usize]),
            Slot::F32(i) => Value::F32(self.floats[i as usize]),
            Slot::F64(i) => Value::F64(self.doubles[i as usize]),
            Slot::Range(i) => {
                let (a, b) = self.ranges[i as usize];
                Value::Range(a, b)
            }
            Slot::Text(i) => Value::Text(self.texts[i as usize].clone()),
            Slot::Point(i) => {
                let (x, y) = self.points[i as usize];
                Value::Point(x, y)
            }
            Slot::Rect(i) => {
                let (l, t, r, b) = self.rects[i as usize];
                Value::Rect(l, t, r, b)
            }
            Slot::External(i) => Value::External(i),
            Slot::List(i) => Value::List(i),
            Slot::Map(i) => Value::Map(i),
        })
    }

    /// 同类型赋值不新增槽位。动态类型和跨类转换由独立指令处理。
    pub fn set(&mut self, index: u32, value: Value) -> bool {
        let Some(&slot) = self.slots.get(index as usize) else {
            return false;
        };
        match (slot, value) {
            (Slot::Bool(i), Value::Bool(v)) => self.booleans[i as usize] = v,
            (Slot::I32(i), Value::I32(v)) => self.ints[i as usize] = v,
            (Slot::I64(i), Value::I64(v)) => self.longs[i as usize] = v,
            (Slot::F32(i), Value::F32(v)) => self.floats[i as usize] = v,
            (Slot::F64(i), Value::F64(v)) => self.doubles[i as usize] = v,
            (Slot::Range(i), Value::Range(a, b)) => self.ranges[i as usize] = (a, b),
            (Slot::Text(i), Value::Text(v)) => self.texts[i as usize] = v,
            (Slot::Point(i), Value::Point(x, y)) => self.points[i as usize] = (x, y),
            (Slot::Rect(i), Value::Rect(l, t, r, b)) => self.rects[i as usize] = (l, t, r, b),
            (Slot::List(_), Value::List(i)) => self.slots[index as usize] = Slot::List(i),
            (Slot::Map(_), Value::Map(i)) => self.slots[index as usize] = Slot::Map(i),
            _ => return false,
        }
        true
    }
}

/// 仅存储已验证的同类键。复杂键和对 Java 的写回由原 PinMap/PinList 路径完成。
#[derive(Clone, Debug, PartialEq, Eq, Hash)]
pub enum Key {
    Bool(bool),
    I32(i32),
    I64(i64),
    Text(Arc<[u16]>),
}

#[derive(Clone, Debug, Default)]
pub struct Collections {
    lists: Vec<Vec<Value>>,
    maps: Vec<std::collections::HashMap<Key, Value>>,
}

impl Collections {
    pub fn list(&mut self, items: Vec<Value>) -> Value {
        Value::List(append(&mut self.lists, items))
    }
    pub fn map(&mut self) -> Value {
        Value::Map(append(&mut self.maps, Default::default()))
    }
    pub fn items(&mut self, reference: &Value) -> Option<&mut Vec<Value>> {
        let Value::List(i) = reference else {
            return None;
        };
        self.lists.get_mut(*i as usize)
    }
    pub fn entries(
        &mut self,
        reference: &Value,
    ) -> Option<&mut std::collections::HashMap<Key, Value>> {
        let Value::Map(i) = reference else {
            return None;
        };
        self.maps.get_mut(*i as usize)
    }
}
