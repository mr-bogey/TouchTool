package top.bogey.touch_tool.ui;

import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.w3c.dom.Element;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Set;

import javax.xml.parsers.DocumentBuilderFactory;

// 扫描默认和横屏布局。动态文字、复合控件和装饰性拖柄不要求重复朗读。
public class IconLabelGuardTest {
    private static final Set<String> RUNTIME_LABELS = Set.of(
            "item_screen_title/more", "float_picker_image_preview/threshold",
            "float_picker_image_preview/spinner", "float_picker_node/typeButton",
            "float_picker_node/filterButton", "pin_left_custom/keySlot", "pin_left_custom/valueSlot",
            "pin_right_custom/keySlot", "pin_right_custom/valueSlot",
            "pin_widget_select/spinner", "pin_widget_multi_select_dropdown/field");

    @Test public void iconActionsHaveLabels() throws Exception {
        var parser = DocumentBuilderFactory.newInstance().newDocumentBuilder();
        var missing = new ArrayList<String>();
        Path res = Path.of("src/main/res");
        if (!Files.isDirectory(res)) res = Path.of("app/src/main/res");
        int scanned = 0;
        try (var paths = Files.walk(res, 2)) {
            for (Path file : paths.filter(p -> p.getParent().getFileName().toString().startsWith("layout")
                    && p.toString().endsWith(".xml")).toList()) {
                var nodes = parser.parse(file.toFile()).getElementsByTagName("*");
                for (int i = 0; i < nodes.getLength(); i++) {
                    Element el = (Element) nodes.item(i);
                    String name = el.getTagName();
                    if (!(name.endsWith(".MaterialButton") || name.endsWith("FloatingActionButton")
                            || name.endsWith("ImageButton") || name.endsWith(".BlueprintIconButton"))) continue;
                    if (!el.hasAttribute("app:icon") && !el.hasAttribute("android:src")
                            && !el.hasAttribute("app:srcCompat")) continue;
                    scanned++;
                    if (!el.getAttribute("android:text").isBlank() || !el.getAttribute("android:contentDescription").isBlank()) continue;
                    if ("no".equals(el.getAttribute("android:importantForAccessibility"))
                            && "false".equals(el.getAttribute("android:clickable"))) continue;
                    String key = file.getFileName().toString().replace(".xml","") + "/"
                            + el.getAttribute("android:id").replace("@+id/","");
                    if (!RUNTIME_LABELS.contains(key)) missing.add(key);
                }
            }
        }
        assertTrue(scanned > 0);
        assertTrue("图标缺少操作说明 " + missing, missing.isEmpty());
    }
}
