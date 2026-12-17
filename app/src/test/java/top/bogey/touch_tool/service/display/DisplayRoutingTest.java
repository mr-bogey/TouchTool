package top.bogey.touch_tool.service.display;

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

// 按屏路由守卫（G2）：凡直接读窗口/节点的动作，必须同时出现 requireDisplay()。
// 反射看不到方法体，这里扫描动作源码（缺 requireDisplay() 的新动作会让本测试失败）。
public class DisplayRoutingTest {
    // 读屏入口：出现任意一个就必须按屏路由
    private static final String[] NODE_ENTRIES = new String[]{
            "NodeInfo.getWindows(",
            "AppUtil.getWindows(",
            "getRootInActiveWindow(",
            "NodeInfo.getActiveWindow(",
            "AppUtil.getActiveWindow("
    };
    private static final String ROUTING = "requireDisplay()";
    // 白名单：固定读主屏的选择器/预览类动作（目前动作包里没有，保留清单便于将来登记）
    private static final Set<String> WHITELIST = Set.of(
            // "bean/action/xxx/MainScreenOnlyAction.java"
    );

    @Test
    public void actionsReadingWindowsMustRouteByDisplay() throws IOException {
        Path actionDir = locateActionSourceDirectory();
        List<String> violations = new ArrayList<>();
        List<Path> files;
        try (Stream<Path> stream = Files.walk(actionDir)) {
            files = stream.filter(Files::isRegularFile)
                    .filter(file -> file.toString().endsWith(".java"))
                    .toList();
        }
        for (Path path : files) {
            String source = Files.readString(path, StandardCharsets.UTF_8);
            boolean readsNodes = false;
            for (String entry : NODE_ENTRIES) {
                if (source.contains(entry)) {
                    readsNodes = true;
                    break;
                }
            }
            if (!readsNodes) continue;
            String relative = actionDir.relativize(path).toString().replace(File.separatorChar, '/');
            if (WHITELIST.contains(relative)) continue;
            if (!source.contains(ROUTING)) violations.add(relative);
        }
        if (!violations.isEmpty()) {
            fail("以下动作直接读窗口/节点却没有 requireDisplay()：" + violations
                    + "；若确属固定主屏用途，请在 DisplayRoutingTest.WHITELIST 登记");
        }
        assertTrue("动作目录扫描结果为空，检查源码目录是否找对：" + actionDir, actionDir.toFile().isDirectory());
    }

    // Gradle 单测工作目录可能是模块目录，也可能是工程根目录：逐个候选找
    private static Path locateActionSourceDirectory() {
        String relative = "top/bogey/touch_tool/bean/action";
        List<Path> candidates = List.of(
                Path.of("src/main/java", relative),
                Path.of("app/src/main/java", relative),
                Path.of("../app/src/main/java", relative)
        );
        for (Path candidate : candidates) {
            if (Files.isDirectory(candidate)) return candidate;
        }
        throw new IllegalStateException("找不到动作源码目录，候选：" + candidates);
    }
}
