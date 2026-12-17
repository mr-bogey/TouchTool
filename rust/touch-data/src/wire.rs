use super::*;

type Read<T> = Result<T, Error>;

struct Reader<'a> {
    data: &'a [u8],
    pos: usize,
}

impl<'a> Reader<'a> {
    fn take(&mut self, n: usize) -> Read<&'a [u8]> {
        let rest = self
            .data
            .get(self.pos..)
            .and_then(|r| r.get(..n))
            .ok_or(Error {
                field: "length",
                index: self.pos,
            })?;
        self.pos += n;
        Ok(rest)
    }
    fn word(&mut self) -> Read<u32> {
        Ok(u32::from_le_bytes(self.take(4)?.try_into().unwrap()))
    }
    fn long(&mut self) -> Read<u64> {
        Ok(u64::from_le_bytes(self.take(8)?.try_into().unwrap()))
    }
    fn idx(&mut self, limit: usize, field: &'static str, index: usize) -> Read<u32> {
        let v = self.word()?;
        if (v as usize) < limit {
            Ok(v)
        } else {
            Err(Error { field, index })
        }
    }
    fn span(
        &mut self,
        first: usize,
        limit: usize,
        field: &'static str,
        index: usize,
    ) -> Read<Range<usize>> {
        let end = first
            .checked_add(self.word()? as usize)
            .filter(|&n| n <= limit)
            .ok_or(Error { field, index })?;
        Ok(first..end)
    }

    /// 文本长度是 UTF-16 码元数，不能调用会替换孤立代理项的 UTF-8 转换。
    fn value(&mut self, tag: u32, index: usize, limit: usize) -> Read<Value> {
        Ok(match tag {
            0 => Value::Null,
            1 => Value::Execute,
            2 => Value::Bool(self.idx(2, "bool", index)? != 0),
            3 => Value::I32(self.word()? as i32),
            4 => Value::I64(self.long()? as i64),
            5 => Value::F32(f32::from_bits(self.word()?)),
            6 => Value::F64(f64::from_bits(self.long()?)),
            7 => Value::Range(self.word()? as i32, self.word()? as i32),
            8 => {
                let n = self.word()? as usize;
                let raw = self.take(n.checked_mul(2).ok_or(Error {
                    field: "text",
                    index,
                })?)?;
                Value::Text(
                    raw.chunks_exact(2)
                        .map(|b| u16::from_le_bytes([b[0], b[1]]))
                        .collect(),
                )
            }
            9 => Value::External(self.idx(limit, "resource", index)?),
            _ => {
                return Err(Error {
                    field: "tag",
                    index,
                })
            }
        })
    }
}

impl Snapshot {
    /// 所有长度、下标和父子关系在向编译器交付前检查。诊断 index 为对应表行号。
    pub fn decode(payload: &[u8]) -> Read<Self> {
        let mut r = Reader {
            data: payload,
            pos: 0,
        };
        if payload.len() > 64 * 1024 * 1024 || r.take(4)? != b"TTD1" {
            return Err(Error {
                field: "header",
                index: 0,
            });
        }
        let mut counts = [0usize; 7];
        let mut min_size = 32u64;
        for (i, width) in [5, 16, 24, 20, 20, 4, 12].into_iter().enumerate() {
            let n = r.word()? as usize;
            min_size += (n as u64) * width;
            if min_size > payload.len() as u64 || n > 2_000_000 {
                return Err(Error {
                    field: "count",
                    index: i,
                });
            }
            counts[i] = n;
        }
        let [names, tasks, actions, pins, vars, links, values] = counts;
        if tasks == 0 || pins + 2 * vars != values {
            return Err(Error {
                field: "counts",
                index: 0,
            });
        }
        let mut s = Self::default();
        for i in 0..names {
            let len = r.word()? as usize;
            let name = std::str::from_utf8(r.take(len)?).map_err(|_| Error {
                field: "utf8",
                index: i,
            })?;
            let name: Arc<str> = name.into();
            if name.is_empty() || s.by_name.insert(name.clone(), i as u32).is_some() {
                return Err(Error {
                    field: "name",
                    index: i,
                });
            }
            s.names.push(name);
        }
        for i in 0..tasks {
            let id = r.idx(names, "task.id", i)?;
            let uid = r.idx(names, "task.uid", i)?;
            let parent = r.word()?;
            if (i == 0 && parent != u32::MAX)
                || (i != 0 && parent as usize >= i)
                || s.tasks_by_id.insert(id, i as u32).is_some()
            {
                return Err(Error {
                    field: "task",
                    index: i,
                });
            }
            s.tasks.push(TaskDef {
                id,
                uid,
                parent: (i != 0).then_some(parent),
                flags: r.word()?,
            });
        }
        let mut next = 0;
        for i in 0..actions {
            let id = r.idx(names, "action.id", i)?;
            let uid = r.idx(names, "action.uid", i)?;
            let task = r.idx(tasks, "action.task", i)?;
            let kind = r.idx(names, "action.kind", i)?;
            let flags = r.word()?;
            let pins = r.span(next, pins, "action.pins", i)?;
            next = pins.end;
            if s.actions_by_id.insert((task, id), i as u32).is_some() {
                return Err(Error {
                    field: "action.duplicate",
                    index: i,
                });
            }
            s.actions.push(ActionDef {
                id,
                uid,
                task,
                kind,
                flags,
                pins,
            });
        }
        if next != pins {
            return Err(Error {
                field: "pins",
                index: next,
            });
        }
        next = 0;
        for (owner, act) in s.actions.iter().enumerate() {
            let action = owner as u32;
            for i in act.pins.clone() {
                let id = r.idx(names, "pin.id", i)?;
                let uid = r.idx(names, "pin.uid", i)?;
                let flags = r.word()?;
                let links = r.span(next, links, "pin.links", i)?;
                next = links.end;
                let value = r.word()?;
                if value as usize != i
                    || flags > 7
                    || s.pins_by_id.insert((action, id), i as u32).is_some()
                {
                    return Err(Error {
                        field: "pin",
                        index: i,
                    });
                }
                s.pins.push(PinDef {
                    id,
                    uid,
                    action,
                    out: flags & 1 != 0,
                    vertical: flags & 2 != 0,
                    dynamic: flags & 4 != 0,
                    links,
                    value,
                });
            }
        }
        if next != links {
            return Err(Error {
                field: "links",
                index: next,
            });
        }
        for i in 0..vars {
            let id = r.idx(names, "var.id", i)?;
            let uid = r.idx(names, "var.uid", i)?;
            let task = r.idx(tasks, "var.task", i)?;
            let value = r.word()?;
            let saved = r.word()?;
            if value as usize != pins + 2 * i
                || saved != value + 1
                || s.variables_by_id.insert((task, id), i as u32).is_some()
            {
                return Err(Error {
                    field: "variable",
                    index: i,
                });
            }
            s.variables.push(VariableDef {
                id,
                uid,
                task,
                value,
                saved,
            });
        }
        for (i, pin) in s.pins.iter().enumerate() {
            let mut previous: Option<&str> = None;
            for _ in pin.links.clone() {
                let link = r.idx(pins, "link.pin", i)?;
                let target = &s.pins[link as usize];
                let id = &s.names[target.id as usize];
                if s.actions[target.action as usize].task != s.actions[pin.action as usize].task
                    || previous.is_some_and(|p| p.encode_utf16().cmp(id.encode_utf16()).is_ge())
                {
                    return Err(Error {
                        field: "link.order",
                        index: i,
                    });
                }
                previous = Some(id);
                s.links.push(link);
            }
        }
        let mut meta = Vec::with_capacity(values);
        for i in 0..values {
            let kind = r.idx(names, "type", i)?;
            let sub_type = r.idx(names, "subType", i)?;
            let tag = r.word()?;
            let ty = s.name(kind).unwrap();
            let sub = s.name(sub_type).unwrap();
            let expected = match (ty, sub) {
                ("EXECUTE", _) => 1,
                ("BOOLEAN", "NORMAL") => 2,
                ("NUMBER", "INTEGER") => 3,
                ("NUMBER", "LONG") => 4,
                ("NUMBER", "FLOAT") => 5,
                ("NUMBER", "DOUBLE") => 6,
                ("VALUE_AREA", "NORMAL") => 7,
                ("STRING", _) => 8,
                _ => 9,
            };
            if (tag != expected && tag != 0 && tag != 9)
                || (i < pins && s.pins[i].vertical != (ty == "EXECUTE"))
            {
                return Err(Error {
                    field: "type.tag",
                    index: i,
                });
            }
            meta.push((TypeDef { kind, sub_type }, tag));
        }
        for (i, (ty, tag)) in meta.into_iter().enumerate() {
            s.values.push(ty, r.value(tag, i, values)?);
        }
        if r.pos != payload.len() {
            return Err(Error {
                field: "trailing",
                index: r.pos,
            });
        }
        Ok(s)
    }
}
