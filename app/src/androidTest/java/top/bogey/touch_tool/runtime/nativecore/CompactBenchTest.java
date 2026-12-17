package top.bogey.touch_tool.runtime.nativecore;

import android.os.SystemClock;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.concurrent.Callable;

import top.bogey.touch_tool.perf.Bench;

/** 同一进程、输入与计时边界，B′/C 交替，首次调用单列。 */
public class CompactBenchTest {
    private static Samples.Result compute(boolean rust,int op,int n,long[] input) {
        if (op == 15) n = Samples.M;
        if (!rust) {
            long start = System.nanoTime();
            return Samples.Result.simple(Kernel.run(op,n,input), start);
        }
        long[] result = new long[4];
        long start = System.nanoTime();
        RustError.check(RustBridge.measure(op,n,input,result),"R9 计算");
        long elapsed = System.nanoTime() - start;
        return new Samples.Result(result[0],result[1],elapsed,0,0,result[2]+result[3]);
    }

    private static Samples.Result transfer(boolean rust, byte[] bytes) {
        long start = System.nanoTime();
        if (!rust) {
            byte[] copy = bytes.clone();
            return Samples.Result.simple(Arrays.hashCode(copy), start);
        }
        byte[] frame = RustBuffer.encode(bytes);
        byte[] out = new byte[RustBuffer.size(frame)];
        long encoded = System.nanoTime();
        RustError.check(RustBridge.copyFrame(frame,out), "R9 传输");
        long returned = System.nanoTime();
        if (!Arrays.equals(out,bytes)) throw new AssertionError("传输内容不一致");
        long hash = Arrays.hashCode(out);
        return new Samples.Result(hash,0,returned-encoded,encoded-start,System.nanoTime()-returned,frame.length);
    }

    // 负例必须由两侧拒绝，避免把漏检的路径计入加速。
    private static void invalid(int op, int n, long[] data) {
        try {
            Kernel.run(op,n,data);
            throw new AssertionError("Java 未拒绝非法输入");
        } catch (IllegalArgumentException expected) {
            if (RustBridge.measure(op,n,data,new long[4]) != RustError.INVALID)
                throw new AssertionError("Rust 未拒绝非法输入");
        }
    }

    private static long init() throws Exception {
        Bench.require("r9");
        Bench.foreground(true);
        Bench.environment();
        long start = System.nanoTime();
        if (!RustCore.isAvailable()) throw new AssertionError("未加载原生库");
        long nanos = System.nanoTime()-start;
        invalid(9,2,new long[]{17,17});
        invalid(11,2,new long[]{2,-1});
        invalid(11,2,new long[]{1,0});
        long[] ops = new long[1024];
        ops[0] = 10;
        invalid(12,1,ops);
        long live = RustCore.activeHandles();
        Bench.emit(new JSONObject().put("kind","r9").put("case","init")
                .put("initNs",nanos).put("live",live).put("invalid",4));
        return live;
    }

    @Test public void compare() throws Exception {
        long live = init();
        int round = Integer.parseInt(Bench.args.getString("round"));
        for (int[] item : Samples.MATRIX) {
            int op = item[0], n = item[1];
            long[] input = op == 13 ? null : Kernel.input(op,n);
            byte[] bytes = op == 13 ? Samples.bytes(n) : null;
            for (int side = 0; side < 2; side++) {
                boolean rust = ((round + side) & 1) != 0;
                Callable<Samples.Result> work = op == 13 ? () -> transfer(rust,bytes)
                        : () -> compute(rust,op,n,input);
                Samples.sample(rust ? "C" : "J",op,n,round,work,round == 0 ? 1 : 2);
            }
        }
        if (RustCore.activeHandles()!=live) throw new AssertionError("句柄未释放");
    }

    // 每次两侧工作量固定。按整分钟采集，J/C 轮换先后次序，包含 JNI。
    @Test public void soak() throws Exception {
        long live = init();
        int seconds = Integer.parseInt(Bench.args.getString("seconds","1800"));
        long[] input = Kernel.input(14,Samples.M);
        long expected = Kernel.run(14,Samples.M,input);
        long start = SystemClock.elapsedRealtime();
        for (int mark=60; mark<=seconds; mark+=60) {
            JSONObject before = Bench.resources();
            long[] elapsed = new long[2], kernel = new long[2];
            int count=0;
            while (SystemClock.elapsedRealtime()-start < mark*1000L) {
                for (int j=0;j<2;j++) {
                    int side = (j+count)&1;
                    long t = System.nanoTime();
                    Samples.Result result = compute(side==1,14,Samples.M,input);
                    elapsed[side]+=System.nanoTime()-t;
                    kernel[side]+=result.kernel();
                    if (result.value()!=expected) throw new AssertionError("混合计算结果异常");
                }
                count++;
            }
            JSONObject after = Bench.resources();
            if (count == 0 || RustCore.activeHandles()!=live) throw new AssertionError("无结果或在途资源残留");
            Bench.emit(new JSONObject().put("kind","r9").put("case","soak")
                    .put("seconds",mark).put("elapsedMs",SystemClock.elapsedRealtime()-start)
                    .put("pairs",count).put("result",Long.toString(expected)).put("live",live)
                    .put("jNs",elapsed[0]).put("cNs",elapsed[1]).put("jKernel",kernel[0])
                    .put("cKernel",kernel[1]).put("frequencyKHz",Samples.frequency())
                    .put("before",before).put("resources",after));
        }
    }
}
