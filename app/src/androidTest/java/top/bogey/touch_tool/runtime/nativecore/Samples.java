package top.bogey.touch_tool.runtime.nativecore;

import android.os.SystemClock;

import org.json.JSONObject;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.perf.Bench;

/** R9 各构建共用测量边界。频率不可读时记为 -1，资源快照不计入内核。 */
final class Samples {
    private Samples() {}

    static final int M = 1_000_000;
    static final int[][] MATRIX = {
            {1,M},{1,10*M},{2,M},{2,10*M},{3,M},{4,M},{5,M},{6,M},{7,M},
            {8,10000},{8,100000},{9,10000},{9,100000},{10,32},{10,1024},{10,65536},
            {11,1000},{11,3000},{11,10000},{12,100000},{12,M},
            {13,1024},{13,65536},{13,1024*1024},{13,10*1024*1024},
            {14,M},{15,1},{15,2},{15,4},{15,8}
    };

    record Result(long value, long kernel, long jni, long encode, long decode, long nativeBytes) {
        static Result simple(long value, long start) {
            return new Result(value, System.nanoTime()-start,0,0,0,0);
        }
    }

    static byte[] bytes(int n) {
        byte[] data = new byte[n];
        for (int i=0;i<n;i++) data[i]=(byte)(i*37 + Kernel.SEED);
        return data;
    }

    static int frequency() {
        int max = -1;
        File[] cpus = new File("/sys/devices/system/cpu/cpufreq").listFiles();
        if (cpus == null) return -1;
        for (File cpu : cpus) {
            try {
                String khz = Files.readAllLines(new File(cpu,"scaling_cur_freq").toPath()).get(0);
                max = Math.max(max,Integer.parseInt(khz.trim()));
            } catch (Exception ignored) {
                // 部分 ROM 不允许读取，保持缺测。
            }
        }
        return max;
    }

    // N15 使用预启动的固定线程池。按单实例最长内核时间、所有实例传输合计和并行墙钟分别报告。
    static Result invoke(Callable<Result> work, ExecutorService pool, int instances) throws Exception {
        if (pool == null) return work.call();
        List<Future<Result>> futures = new ArrayList<>();
        for (int i=0;i<instances;i++) futures.add(pool.submit(work));
        Result first = futures.get(0).get();
        long kernel = 0, jni = 0, encode = 0, decode = 0, bytes = 0;
        for (Future<Result> future : futures) {
            Result r = future.get();
            if (r.value != first.value) throw new AssertionError("并发实例结果不同");
            kernel = Math.max(kernel, r.kernel);
            jni += r.jni;
            encode += r.encode;
            decode += r.decode;
            bytes += r.nativeBytes;
        }
        return new Result(first.value,kernel,jni,encode,decode,bytes);
    }

    static void sample(String mode, int op, int n, int round, Callable<Result> work, int repeats) throws Exception {
        ExecutorService pool = null;
        if (op == 15) {
            var threads = (java.util.concurrent.ThreadPoolExecutor) Executors.newFixedThreadPool(n);
            threads.prestartAllCoreThreads();
            pool = threads;
        }
        try {
            JSONObject before = Bench.resources();
            long start = System.nanoTime();
            Result result = invoke(work, pool, n);
            long elapsed = System.nanoTime() - start;
            JSONObject after = Bench.resources();
            for (int i=1;i<repeats;i++) {
                before = after;
                start = System.nanoTime();
                Result next = invoke(work, pool, n);
                long ns = System.nanoTime() - start;
                after = Bench.resources();
                if (result.value != next.value) throw new AssertionError("重复结果不同");
                result = next;
                elapsed = ns;
            }
            emit(mode,op,n,round,result,elapsed,before,after);
        } finally {
            if (pool != null) {
                pool.shutdownNow();
                if (!pool.awaitTermination(30,TimeUnit.SECONDS)) throw new AssertionError("实例没有退出");
            }
        }
    }

    static void emit(String mode,int op,int n,int round,Result r,long ns,JSONObject before,JSONObject after)
            throws Exception {
        var row = new JSONObject().put("kind","r9").put("mode",mode).put("op",op).put("n",n)
                .put("round",round).put("result",Long.toString(r.value)).put("kernelNs",r.kernel)
                .put("ns",ns).put("jniNs",r.jni).put("encodeNs",r.encode).put("decodeNs",r.decode)
                .put("nativeAllocBytes",r.nativeBytes).put("resources",after)
                .put("frequencyKHz",frequency()).put("uptime",SystemClock.elapsedRealtime());
        for (String key : new String[]{"alloc","gc","gcMs","cpuMs","nativeBytes"}) {
            row.put("delta_"+key,after.getLong(key)-before.getLong(key));
        }
        Bench.emit(row);
    }
}
