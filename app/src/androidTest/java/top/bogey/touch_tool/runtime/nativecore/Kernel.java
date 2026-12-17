package top.bogey.touch_tool.runtime.nativecore;

import java.util.Arrays;

/** B′ 与 C 共用的确定性数据。摘要按运算次序滚动，算术溢出按 Java 位宽。 */
final class Kernel {
    static final int SEED = 0x52390001;

    // 固定一组自相关输入，禁止将运行轮次当作不同工作量。
    static long[] input(int op, int n) {
        int size = switch (op) {
            case 1,2,3 -> 1;
            case 4,14,15 -> 256;
            case 5 -> 4096;
            case 6,7 -> 10_000;
            case 8,9,10,11 -> n;
            case 12 -> 1024;
            default -> throw new IllegalArgumentException();
        };
        long[] data = new long[size];
        int random = SEED;
        String text = "蓝图\u0000🧭-TouchTool";
        for (int i = 0; i < size; i++) {
            random = random * 1664525 + 1013904223;
            data[i] = switch (op) {
                case 1,2,3 -> SEED;
                case 7 -> (i + 37) % size;
                case 9 -> random & 0x7fffffff;
                case 10 -> text.charAt(i % text.length());
                case 11 -> i + 1 == n ? -1 : i + 1;
                case 12 -> random >>> 30;
                default -> random;
            };
        }
        return data;
    }

    static long mix(long x, long v) { return Long.rotateLeft(x, 7) ^ v; }

    static int hash(long key, int mask) {
        int t = (int) key * 0x9e3779b9;
        return (t ^ (t >>> 16)) & mask;
    }

    // 与 touch-bench::run 保持相同算法、槽数、探测顺序及终止条件。
    static long run(int op, int n, long[] input) {
        long x = 0;
        int size = input.length;
        switch (op) {
            case 1 -> {
                int v = (int) input[0];
                for (int i = 0; i < n; i++) v = (v * 1664525 + 1013904223) ^ i;
                x = v;
            }
            case 2 -> {
                double v = input[0];
                for (int i = 0; i < n; i++) v = v * 0.999999 + (i & 255);
                x = Double.doubleToRawLongBits(v);
            }
            case 3 -> {
                boolean state = (input[0] & 1) != 0;
                for (int i = 0; i < n; i++) {
                    state = (state && i % 3 != 0) || (!state && (i & 3) == 0);
                    x = mix(x, state ? 1 : 0);
                }
            }
            case 4,14,15 -> {
                long[] slots = input.clone();
                for (int i = 0; i < n; i++) {
                    int j = (i * 37) & 255;
                    long value = slots[j] + slots[(j+1)&255];
                    if (op != 4) value = (value & 1) == 0 ? Long.rotateLeft(value,11) ^ i : value * 31;
                    slots[j] = value;
                    x = mix(x,value);
                }
            }
            case 5 -> {
                long[] dest = new long[4096];
                for (int i = 0; i < n; i++) {
                    dest[i & 4095] = input[(i * 37) & 4095];
                    x = mix(x, dest[(i * 3) & 4095]);
                }
            }
            case 6 -> { for (int i = 0; i < n; i++) x = mix(x, input[(i*37)%size]); }
            case 7 -> {
                int index = 0;
                for (int i = 0; i < n; i++) {
                    index = Math.toIntExact(input[index]);
                    if (index < 0 || index >= size) throw new IllegalArgumentException();
                    x = mix(x, index);
                }
            }
            case 8,10 -> { for (long value : input) x = mix(x, value); }
            case 9 -> {
                int len = Integer.highestOneBit(2*n-1) << 1;
                int mask = len-1;
                long[] keys = new long[len], values = new long[len];
                Arrays.fill(keys, -1);
                for (int i = 0; i < n; i++) {
                    long k = input[i];
                    if (k < 0) throw new IllegalArgumentException();
                    int index = hash(k, mask);
                    while (keys[index] != -1) {
                        if (keys[index] == k) throw new IllegalArgumentException();
                        index = (index+1)&mask;
                    }
                    keys[index] = k;
                    values[index] = i;
                }
                for (int i = 0; i < n; i++) {
                    long k = input[(i*37)%n];
                    int index = hash(k, mask);
                    while (keys[index] != k) index = (index+1)&mask;
                    x = mix(x, values[index]);
                }
            }
            case 11 -> {
                int[] next = new int[n];
                for (int i = 0; i < n; i++) {
                    long v = input[i];
                    if (v < -1 || v >= n) throw new IllegalArgumentException();
                    next[i] = (int) v;
                }
                int pc = 0;
                for (int i = 0; i < n; i++) {
                    if (pc < 0) throw new IllegalArgumentException();
                    x = mix(x, pc);
                    pc = next[pc];
                }
                if (pc != -1) throw new IllegalArgumentException();
            }
            case 12 -> {
                int pc = 0;
                for (int i = 0; i < n; i++) {
                    switch ((int) input[pc]) {
                        case 0 -> x += i;
                        case 1 -> x ^= i;
                        case 2 -> x = Long.rotateLeft(x,3);
                        case 3 -> x *= 13;
                        default -> throw new IllegalArgumentException();
                    }
                    pc = (pc+1)&1023;
                }
            }
            default -> throw new IllegalArgumentException();
        }
        return x;
    }
}
