package top.bogey.touch_tool.runtime.nativecore;

/** 高版本能力允许添加，未知协议必须回退。 */
public record RustCapabilities(int version, long features) {
    public static final int VERSION = 1;
    public static final long HANDLES = 1;
    public static final long ARRAYS = 2;
    public static final long SNAPSHOTS = 4;
    public static final long COMPILER = 8;
    public static final long VM = 16;
    public static final long ADAPTERS = 32;
    public static final long COMPUTE = 64;
    public static final long FRAMES = 128;
    public static final long CONTROL = 256;
    public static final long ALLOCATIONS = 512;
    public static final long TICKET = 1024;

    public boolean supports(long requested) {
        return version == VERSION && (features & requested) == requested;
    }
}
