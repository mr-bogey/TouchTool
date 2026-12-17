#![forbid(unsafe_code)]

// R9 只接受公开的固定工作量，所有循环返回顺序相关的摘要。
// 返回值分别为摘要和额外工作区字节。不把小型栈变量计作堆分配。
pub fn run(op: i32, n: usize, input: &[i64]) -> Option<(i64, usize)> {
    let size = match op {
        1..=3 => 1,
        4 | 14 | 15 => 256,
        5 => 4096,
        6 | 7 => 10_000,
        8..=11 => n,
        12 => 1024,
        _ => return None,
    };
    if n == 0 || n > 10_000_000 || input.len() != size {
        return None;
    }
    let mut x = 0_i64;
    let mut extra = 0;
    match op {
        1 => {
            let mut v = input[0] as i32;
            for i in 0..n {
                v = v.wrapping_mul(1_664_525).wrapping_add(1_013_904_223) ^ i as i32;
            }
            x = v as i64;
        }
        2 => {
            let mut v = input[0] as f64;
            for i in 0..n {
                v = v * 0.999_999 + (i & 255) as f64;
            }
            x = v.to_bits() as i64;
        }
        3 => {
            let mut state = input[0] & 1 != 0;
            for i in 0..n {
                state = (state && i % 3 != 0) || (!state && i & 3 == 0);
                x = mix(x, state as i64);
            }
        }
        4 | 14 | 15 => {
            let mut slots = input.to_vec();
            extra = slots.capacity() * 8;
            for i in 0..n {
                let j = (i * 37) & 255;
                let mut value = slots[j].wrapping_add(slots[(j + 1) & 255]);
                if op != 4 {
                    value = if value & 1 == 0 {
                        value.rotate_left(11) ^ i as i64
                    } else {
                        value.wrapping_mul(31)
                    };
                }
                slots[j] = value;
                x = mix(x, value);
            }
        }
        5 => {
            let mut dest = vec![0i64; 4096];
            extra = dest.capacity() * 8;
            for i in 0..n {
                dest[i & 4095] = input[(i * 37) & 4095];
                x = mix(x, dest[(i * 3) & 4095]);
            }
        }
        6 => {
            for i in 0..n {
                x = mix(x, input[(i * 37) % size]);
            }
        }
        7 => {
            let mut index = 0;
            for _ in 0..n {
                index = usize::try_from(*input.get(index)?).ok()?;
                if index >= size {
                    return None;
                }
                x = mix(x, index as i64);
            }
        }
        8 | 10 => {
            for value in input {
                x = mix(x, *value);
            }
        }
        9 => {
            // 线性探测，负一是空槽；键为非负、互异的 i32。
            let len = (2 * n).next_power_of_two();
            let mask = len - 1;
            let mut keys = vec![-1i64; len];
            let mut values = vec![0i64; len];
            extra = 8 * (keys.capacity() + values.capacity());
            for (i, &k) in input.iter().enumerate() {
                if k < 0 {
                    return None;
                }
                let mut index = hash(k) & mask;
                while keys[index] != -1 {
                    if keys[index] == k {
                        return None;
                    }
                    index = (index + 1) & mask;
                }
                keys[index] = k;
                values[index] = i as i64;
            }
            for i in 0..n {
                let k = input[(i * 37) % n];
                let mut index = hash(k) & mask;
                while keys[index] != k {
                    index = (index + 1) & mask;
                }
                x = mix(x, values[index]);
            }
        }
        11 => {
            let mut next = Vec::with_capacity(n);
            extra = next.capacity() * 4;
            for &v in input {
                if v < -1 || v >= n as i64 {
                    return None;
                }
                next.push(v as i32);
            }
            let mut pc = 0i32;
            for _ in 0..n {
                x = mix(x, pc as i64);
                pc = *next.get(pc as usize)?;
            }
            if pc != -1 {
                return None;
            }
        }
        12 => {
            let mut pc = 0;
            for i in 0..n {
                match input[pc] {
                    0 => x = x.wrapping_add(i as i64),
                    1 => x ^= i as i64,
                    2 => x = x.rotate_left(3),
                    3 => x = x.wrapping_mul(13),
                    _ => return None,
                }
                pc = (pc + 1) & 1023;
            }
        }
        _ => return None,
    }
    Some((x, extra))
}

fn hash(key: i64) -> usize {
    let t = (key as u32).wrapping_mul(0x9e3779b9);
    (t ^ (t >> 16)) as usize
}

fn mix(x: i64, v: i64) -> i64 {
    x.rotate_left(7) ^ v
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn malformed() {
        assert_eq!(run(11, 2, &[2, -1]), None);
        assert_eq!(run(11, 2, &[1, 0]), None);
        assert_eq!(run(9, 2, &[2, 2]), None);
        assert_eq!(run(7, 1, &[12345; 10000]), None);
        assert_eq!(run(12, 1, &[-1; 1024]), None);
        assert_eq!(run(1, 0, &[1]), None);
    }
    #[test]
    fn valid() {
        assert_eq!(run(11, 2, &[1, -1]), Some((1, 8)));
        assert_eq!(run(9, 2, &[3, 5]), Some((1, 64)));
        assert_eq!(run(1, 1, &[1]), Some((1_015_568_748, 0)));
    }
}
