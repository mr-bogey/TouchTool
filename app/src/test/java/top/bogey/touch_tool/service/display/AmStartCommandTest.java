package top.bogey.touch_tool.service.display;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

// 自定义 Intent 到虚拟屏的 am 命令拼装
public class AmStartCommandTest {
    @Test
    public void quotesForShell() {
        assertEquals("'plain'", AmStartCommand.quote("plain"));
        assertEquals("'a'\\''b'", AmStartCommand.quote("a'b"));
        assertEquals("''", AmStartCommand.quote(null));
    }

    @Test
    public void buildsFullCommand() {
        Map<String, Object> extras = new LinkedHashMap<>();
        extras.put("text", "hello world");
        extras.put("count", 3);
        extras.put("longValue", 10L);
        extras.put("enabled", true);
        extras.put("ratio", 1.5d);
        extras.put("scale", 2.5f);

        String command = AmStartCommand.build(2,
                "android.intent.action.VIEW",
                "com.example.app/.MainActivity",
                "https://example.com/a?b=c",
                Arrays.asList("android.intent.category.LAUNCHER", "android.intent.category.BROWSABLE"),
                0x10000000,
                extras);

        assertTrue(command.startsWith("am start --display 2"));
        assertTrue(command.contains("-a 'android.intent.action.VIEW'"));
        assertTrue(command.contains("-n com.example.app/.MainActivity"));
        assertTrue(command.contains("-d 'https://example.com/a?b=c'"));
        assertTrue(command.contains("-c 'android.intent.category.LAUNCHER'"));
        assertTrue(command.contains("-c 'android.intent.category.BROWSABLE'"));
        assertTrue(command.contains("-f 268435456"));
        assertTrue(command.contains("--es 'text' 'hello world'"));
        assertTrue(command.contains("--ei 'count' 3"));
        assertTrue(command.contains("--el 'longValue' 10"));
        assertTrue(command.contains("--ez 'enabled' true"));
        assertTrue(command.contains("--ed 'ratio' 1.5"));
        assertTrue(command.contains("--ef 'scale' 2.5"));
    }

    @Test
    public void buildsMinimalCommand() {
        String command = AmStartCommand.build(3, null, null, null, null, 0, null);
        assertEquals("am start --display 3 -f 0", command);
        assertTrue(!command.contains(" -a "));
        assertTrue(!command.contains(" -d "));
        assertTrue(!command.contains(" -c "));
    }
}
