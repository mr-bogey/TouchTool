package top.bogey.touch_tool.script.api;

// 脚本沙箱白名单内的测试辅助类：SafeShutter 只放行 top.bogey.touch_tool.script.api 包
public class TestApi {
    public String greet(String name) {
        return "hello " + name;
    }
}
