package top.bogey.touch_tool.runtime.nativecore;

import org.junit.Test;

import java.util.HashMap;

import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinLong;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.utils.GsonUtil;

import static top.bogey.touch_tool.runtime.nativecore.Kernel.mix;

/** 同一测试类安装到原始与优化 Java APK。不能引用 R8 的生产类，避免原版 ART 解析失败。 */
public class ObjectBenchTest {
    @Test public void objectMatrix() throws Exception {
        Bench.require("r9");
        Bench.foreground(true);
        Bench.environment();
        String mode = Bench.args.getString("mode");
        int round = Integer.parseInt(Bench.args.getString("round"));
        for (int[] item : Samples.MATRIX) {
            int op = item[0], n = item[1];
            long[] input = op == 13 ? null : Kernel.input(op,n);
            byte[] bytes = op == 13 ? Samples.bytes(n) : null;
            String json = op == 11 ? GsonUtil.toJson(Bench.chain(n,false)) : null;
            Samples.sample(mode,op,n,round, () -> {
                long start = System.nanoTime();
                long result = reference(op,n,input,json,bytes);
                return Samples.Result.simple(result,start);
            },round == 0 ? 1 : 2);
        }
    }

    // 对象参考侧使用两版 APK 自己的针脚、集合和存档解析器；N12 原型不进入正式调度。
    private static long reference(int op,int n,long[] input,String json,byte[] bytes) {
        long x = 0;
        switch (op) {
            case 1 -> {
                PinInteger v = new PinInteger((int) input[0]);
                for (int i=0;i<n;i++) v.setValue((v.intValue()*1664525+1013904223)^i);
                x = v.intValue();
            }
            case 2 -> {
                PinDouble v = new PinDouble(input[0]);
                for (int i=0;i<n;i++) v.setValue(v.doubleValue()*.999999+(i&255));
                x = Double.doubleToRawLongBits(v.doubleValue());
            }
            case 3 -> {
                PinBoolean v = new PinBoolean((input[0]&1)!=0);
                for (int i=0;i<n;i++) {
                    boolean state = v.getValue();
                    v.setValue((state && i%3!=0) || (!state && (i&3)==0));
                    x = mix(x,v.getValue()?1:0);
                }
            }
            case 4,14,15 -> {
                PinLong[] slots = new PinLong[input.length];
                for (int i=0;i<input.length;i++) slots[i] = new PinLong(input[i]);
                int count = op == 15 ? Samples.M : n;
                for (int i=0;i<count;i++) {
                    int j = (i*37)&255;
                    long v = slots[j].longValue()+slots[(j+1)&255].longValue();
                    if (op!=4) v=(v&1)==0 ? Long.rotateLeft(v,11)^i : v*31;
                    slots[j].setValue(v);
                    x = mix(x,slots[j].longValue());
                }
            }
            case 5 -> {
                PinLong[] values = new PinLong[4096], dest = new PinLong[4096];
                for (int i=0;i<values.length;i++) values[i]=new PinLong(input[i]);
                for (int i=0;i<n;i++) {
                    dest[i&4095]=(PinLong)values[(i*37)&4095].copy();
                    PinLong v = dest[(i*3)&4095];
                    x = mix(x,v==null ? 0 : v.longValue());
                }
            }
            case 6,7 -> {
                Pin[] pins = new Pin[input.length];
                HashMap<String,Pin> index = new HashMap<>();
                for (int i=0;i<pins.length;i++) {
                    pins[i] = new Pin(new PinLong(input[i]));
                    index.put(pins[i].getId(),pins[i]);
                }
                if (op==7) {
                    for (int i=0;i<pins.length;i++) pins[i].getLinks().put(pins[(int)input[i]].getId(),"owner");
                }
                Pin pin = pins[0];
                for (int i=0;i<n;i++) {
                    if (op==6) pin = index.get(pins[(i*37)%input.length].getId());
                    x = mix(x,pin.getValue(PinLong.class).longValue());
                    if (op==7) pin = index.get(pin.getLinks().keySet().iterator().next());
                }
            }
            case 8 -> {
                PinList list = new PinList(new PinLong());
                for (long v:input) list.add(new PinLong(v));
                for (int i=0;i<n;i++) x=mix(x,((PinLong)list.get(i)).longValue());
            }
            case 9 -> {
                PinMap map = new PinMap(new PinLong(), new PinLong());
                for (int i=0;i<n;i++) map.put(new PinLong(input[i]),new PinLong(i));
                for (int i=0;i<n;i++) x=mix(x,((PinLong)map.get(new PinLong(input[(i*37)%n]))).longValue());
            }
            case 10 -> {
                StringBuilder chars = new StringBuilder(n);
                for (long value:input) chars.append((char)value);
                PinString text = new PinString(chars.toString());
                for (int i=0;i<n;i++) x=mix(x,text.getValue().charAt(i));
            }
            case 11 -> {
                Task task = GsonUtil.gson.fromJson(json, Task.class);
                DelayAction card = (DelayAction)task.getActions().get(1);
                for (int i=0;i<n;i++) {
                    if (task.getActions().get(i+1) != card) throw new AssertionError("链顺序异常");
                    x=mix(x,i);
                    Pin next = card.getOutPin().getLinkedPin(task);
                    card=next==null ? null : (DelayAction)task.getAction(next.getOwnerId());
                }
                if (card!=null) throw new AssertionError("结束位置异常");
            }
            case 12 -> {
                PinInteger[] ops = new PinInteger[input.length];
                for (int i=0;i<input.length;i++) ops[i] = new PinInteger((int)input[i]);
                for (int i=0;i<n;i++) {
                    switch (ops[i&1023].intValue()) {
                        case 0 -> x+=i;
                        case 1 -> x^=i;
                        case 2 -> x=Long.rotateLeft(x,3);
                        case 3 -> x*=13;
                        default -> throw new AssertionError();
                    }
                }
            }
            case 13 -> x = java.util.Arrays.hashCode(bytes.clone());
            default -> throw new AssertionError();
        }
        return x;
    }
}
