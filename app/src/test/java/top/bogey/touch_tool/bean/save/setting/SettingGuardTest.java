package top.bogey.touch_tool.bean.save.setting;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import top.bogey.touch_tool.bean.action.ActionMap;

// 设置项守卫：键名必须走 SettingKeys 的 SettingDef 声明表、两套设置布局必须同步、分组枚举必须与数组逐位对应、
// 设置页的分组归属与组内顺序必须与登记的清单一致
public class SettingGuardTest {
    // SettingKeys 里每个 def 的声明（字段名在前、键名在后）
    private static final Pattern KEY_CONSTANT = Pattern.compile("(\\w+) = new SettingDef<>\\(\\s*\"([^\"]+)\"");
    private static final Pattern KEY_REFERENCE = Pattern.compile("SettingKeys\\.(\\w+)");
    // SettingSaver 里按 def 的构造：泛型 <> 内允许任意字符（如 SettingSave<Point>）
    private static final Pattern DEF_CONSTRUCTION = Pattern.compile(
            "new (?:SettingSave<[^)]*>|AppRunTimes|AppHideActivityBackground|AppKeepAliveService|PermissionExactAlarm|DynamicColorOption|DynamicColor|NightMode)\\(\\s*SettingKeys\\.(\\w+)\\s*\\)");
    // 构造还带第二参数的形式（默认值没有收敛到 def 才会出现）
    private static final Pattern DEF_WITH_VALUE = Pattern.compile(
            "new (?:SettingSave<[^)]*>|AppRunTimes|AppHideActivityBackground|AppKeepAliveService|PermissionExactAlarm|DynamicColorOption|DynamicColor|NightMode)\\(\\s*SettingKeys\\.\\w+\\s*,");
    private static final Pattern RAW_KEY = Pattern.compile("new \\w+(?:<>)?\\(\\s*\"[A-Z0-9_]+\"");
    private static final Pattern ID_ATTRIBUTE = Pattern.compile("android:id=\"@\\+id/(\\w+)\"");
    private static final Pattern ARRAY_ITEMS = Pattern.compile("<item>([^<]*)</item>");

    private static final String SETTING_LAYOUT = "src/main/res/layout/view_setting.xml";
    private static final String SETTING_LAYOUT_LAND = "src/main/res/layout-land/view_setting.xml";
    private static final String PERMISSION_LAYOUT = "src/main/res/layout/view_setting_permission_block.xml";
    private static final String PERMISSION_LAYOUT_LAND = "src/main/res/layout-land/view_setting_permission_block.xml";
    private static final String TASK_LAYOUT = "src/main/res/layout/view_setting_task_block.xml";
    private static final String TASK_LAYOUT_LAND = "src/main/res/layout-land/view_setting_task_block.xml";

    // 设置页的分组清单：组名 → 组内设置项 id（数组顺序就是页面上的顺序）。
    // 权限设置、任务设置两组各挂在独立区块布局里，其余四组在设置主页布局里
    private static final Map<String, String[]> SETTING_GROUPS = new LinkedHashMap<>();

    static {
        SETTING_GROUPS.put("权限设置", new String[]{
                "permissionCheckSetting", "compatibilityCheckSetting", "superUserSelect", "notificationTypeSelect",
                "notificationTypeCmd", "appListPermissionSetting", "fileAccessSwitch", "alarmSwitch",
                "bluetoothSwitch", "locationSwitch"});
        SETTING_GROUPS.put("应用设置", new String[]{
                "forgeServiceSwitch", "ignoreBatterySetting", "autoRestartSwitch", "autoStartSwitch",
                "autoBackupSelect", "cleanCacheButton"});
        SETTING_GROUPS.put("任务设置", new String[]{
                "manualPlaySetting", "volumeButtonExitSwitch", "taskTipsSwitch", "showTouchSwitch",
                "showTargetAreaSwitch", "gesturePacingSelect", "branchLimitSelect", "detailLogSwitch",
                "resetLogSwitch", "displaySettingEntry", "llmConfigSetting"});
        SETTING_GROUPS.put("蓝图设置", new String[]{
                "cardTypeSelect", "arrangeCardOffset", "supportFreeFormSwitch"});
        SETTING_GROUPS.put("偏好设置", new String[]{
                "themeSelect", "dynamicColorSwitch", "hideBackSwitch"});
        SETTING_GROUPS.put("系统辅助", new String[]{
                "showTouchesSwitch", "pointerLocationSwitch"});
    }

    private static Path moduleFile(String relative) {
        Path path = Paths.get(relative);
        if (Files.exists(path)) return path;
        return Paths.get("app", relative);
    }

    private static String read(String relative) throws IOException {
        return new String(Files.readAllBytes(moduleFile(relative)), StandardCharsets.UTF_8);
    }

    // SettingSaver 里不能再出现裸键字符串，且引用到的键都必须在 SettingKeys 声明
    @Test
    public void settingSaverUsesRegisteredKeys() throws IOException {
        String keys = read("src/main/java/top/bogey/touch_tool/bean/save/setting/SettingKeys.java");
        String saver = read("src/main/java/top/bogey/touch_tool/bean/save/setting/SettingSaver.java");

        Set<String> declaredNames = new LinkedHashSet<>();
        Set<String> declaredValues = new LinkedHashSet<>();
        Matcher constantMatcher = KEY_CONSTANT.matcher(keys);
        while (constantMatcher.find()) {
            declaredNames.add(constantMatcher.group(1));
            assertTrue("键值重复：" + constantMatcher.group(2), declaredValues.add(constantMatcher.group(2)));
        }
        assertTrue("SettingKeys 没有声明任何键", declaredNames.size() > 0);

        Set<String> usedNames = new TreeSet<>();
        Matcher referenceMatcher = KEY_REFERENCE.matcher(saver);
        while (referenceMatcher.find()) usedNames.add(referenceMatcher.group(1));
        assertTrue("SettingSaver 没有引用 SettingKeys", usedNames.size() > 0);

        Set<String> unknown = new TreeSet<>(usedNames);
        unknown.removeAll(declaredNames);
        assertTrue("SettingSaver 引用了未登记的键：" + unknown, unknown.isEmpty());

        Matcher rawMatcher = RAW_KEY.matcher(saver);
        assertTrue("SettingSaver 里还有裸键字面量，请改用 SettingKeys 常量", !rawMatcher.find());
    }

    // 设置页两套布局的行 id 必须完全一致：只往一套里加行会在另一套上空指针崩溃
    @Test
    public void settingLayoutsStayInSync() throws IOException {
        assertLayoutsInSync(SETTING_LAYOUT, SETTING_LAYOUT_LAND, "设置页");
    }

    // 权限区块两套布局同样必须一致
    @Test
    public void permissionLayoutsStayInSync() throws IOException {
        assertLayoutsInSync(PERMISSION_LAYOUT, PERMISSION_LAYOUT_LAND, "权限设置区块");
    }

    // 任务区块两套布局同样必须一致
    @Test
    public void taskLayoutsStayInSync() throws IOException {
        assertLayoutsInSync(TASK_LAYOUT, TASK_LAYOUT_LAND, "任务设置区块");
    }

    // 同一套布局里设置项只能出现一次，跨区块也不能重复
    @Test
    public void settingRowsAreUnique() throws IOException {
        for (String layout : new String[]{SETTING_LAYOUT, SETTING_LAYOUT_LAND,
                PERMISSION_LAYOUT, PERMISSION_LAYOUT_LAND, TASK_LAYOUT, TASK_LAYOUT_LAND}) {
            List<String> ids = orderedIds(read(layout));
            Set<String> seen = new LinkedHashSet<>();
            Set<String> duplicated = new TreeSet<>();
            for (String id : ids) {
                if (!seen.add(id)) duplicated.add(id);
            }
            assertTrue(layout + " 里重复声明了 id：" + duplicated, duplicated.isEmpty());
        }

        for (boolean landscape : new boolean[]{false, true}) {
            Set<String> seen = new LinkedHashSet<>();
            Set<String> duplicated = new TreeSet<>();
            for (String layout : settingLayouts(landscape)) {
                for (String id : orderedIds(read(layout))) {
                    if (!seen.add(id)) duplicated.add(id);
                }
            }
            assertTrue((landscape ? "横屏" : "竖屏") + "设置页跨区块重复了 id：" + duplicated, duplicated.isEmpty());
        }
    }

    // 35 个普通设置项一个不少、一个不多：每个 id 只出现在它所属的区块里
    @Test
    public void settingRowsAreComplete() throws IOException {
        int total = 0;
        Set<String> declared = new LinkedHashSet<>();
        for (Map.Entry<String, String[]> entry : SETTING_GROUPS.entrySet()) {
            total += entry.getValue().length;
            for (String row : entry.getValue()) {
                assertTrue("分组里重复声明了设置项：" + row, declared.add(row));
            }
        }
        assertEquals("普通设置项数量", 35, total);

        for (boolean landscape : new boolean[]{false, true}) {
            String direction = landscape ? "横屏" : "竖屏";
            for (String group : SETTING_GROUPS.keySet()) {
                String owner = layoutOf(group, landscape);
                Set<String> ownIds = ids(read(owner));
                Set<String> missing = new TreeSet<>();
                for (String row : SETTING_GROUPS.get(group)) {
                    if (!ownIds.contains(row)) missing.add(row);
                }
                assertTrue(direction + group + "缺少设置项：" + missing, missing.isEmpty());

                // 别的区块里不能再出现这一组的设置项（跨区块搬动时两边都要改）
                for (String other : settingLayouts(landscape)) {
                    if (other.equals(owner)) continue;
                    Set<String> extra = new TreeSet<>();
                    for (String row : SETTING_GROUPS.get(group)) {
                        if (ids(read(other)).contains(row)) extra.add(row);
                    }
                    assertTrue(direction + "设置项出现在错误的区块 " + other + "：" + extra, extra.isEmpty());
                }
            }
        }
    }

    // 分组归属与页面顺序：功能启用 → 权限设置 → 应用设置 → 任务设置 → 蓝图设置 → 偏好设置 → 系统辅助
    @Test
    public void settingGroupsMatch() throws IOException {
        List<String> portrait = orderedIds(read(SETTING_LAYOUT));
        assertInOrder(SETTING_LAYOUT, portrait, pageOrder(false));
        // 横屏左栏（权限 / 应用 / 系统辅助）在前、右栏（任务 / 蓝图 / 偏好）在后
        List<String> landscape = orderedIds(read(SETTING_LAYOUT_LAND));
        assertInOrder(SETTING_LAYOUT_LAND, landscape, pageOrder(true));
    }

    // 同组条目的组内顺序横竖屏一致，且与登记的清单逐位对应
    @Test
    public void settingRowOrderMatches() throws IOException {
        for (Map.Entry<String, String[]> entry : SETTING_GROUPS.entrySet()) {
            List<String> expected = Arrays.asList(entry.getValue());
            for (boolean landscape : new boolean[]{false, true}) {
                String layout = layoutOf(entry.getKey(), landscape);
                List<String> actual = rowsInOrder(read(layout), entry.getValue());
                assertEquals((landscape ? "横屏" : "竖屏") + entry.getKey() + "组内顺序", expected.toString(), actual.toString());
            }
        }
    }

    // 两个自检共享一行，四组折叠项的子控件必须仍在对应容器里。
    @Test
    public void collapsedSettingsHave29RowsAnd35Controls() throws Exception {
        Map<String, List<String>> groups = new LinkedHashMap<>();
        groups.put("selfCheckRow", Arrays.asList("permissionCheckSetting", "compatibilityCheckSetting"));
        groups.put("notificationGroup", Arrays.asList("notificationTypeSelect", "notificationTypeCmd"));
        groups.put("startupGroup", Arrays.asList("autoRestartSwitch", "autoStartSwitch"));
        groups.put("feedbackGroup", Arrays.asList("taskTipsSwitch", "showTouchSwitch", "showTargetAreaSwitch"));
        groups.put("logGroup", Arrays.asList("detailLogSwitch", "resetLogSwitch"));
        Set<String> controls = new LinkedHashSet<>();
        for (String[] group : SETTING_GROUPS.values()) controls.addAll(Arrays.asList(group));
        for (boolean landscape : new boolean[]{false, true}) {
            Map<String, List<String>> grouped = new LinkedHashMap<>();
            Set<String> rows = new LinkedHashSet<>();
            for (String path : settingLayouts(landscape)) {
                NodeList nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                        .parse(moduleFile(path).toFile()).getElementsByTagName("*");
                for (int i = 0; i < nodes.getLength(); i++) {
                    Element view = (Element) nodes.item(i);
                    String id = view.getAttribute("android:id").replace("@+id/", "");
                    if (groups.containsKey(id)) {
                        assertTrue(id, id.equals("selfCheckRow") || view.getTagName().endsWith(".SettingWidgetGroup"));
                        grouped.put(id, new ArrayList<>());
                        rows.add(id);
                    } else if (controls.contains(id)) {
                        Node parent = view.getParentNode();
                        while (parent instanceof Element container) {
                            String owner = container.getAttribute("android:id").replace("@+id/", "");
                            if (grouped.containsKey(owner)) {
                                grouped.get(owner).add(id);
                                break;
                            }
                            parent = parent.getParentNode();
                        }
                        if (!(parent instanceof Element)) rows.add(id);
                    }
                }
            }
            assertEquals(groups, grouped);
            assertEquals("普通设置收起时的行数", 29, rows.size());
        }
    }

    // 分组枚举与数组逐位对应，改名/增删必须两边同步
    @Test
    public void actionGroupsMatchArray() throws IOException {
        String arrays = read("src/main/res/values/string_array.xml");
        int count = countArrayItems(arrays, "action_group");
        assertEquals("ActionMap.ActionGroupType 数量与 R.array.action_group 不一致",
                ActionMap.ActionGroupType.values().length, count);
    }

    // 反射 SettingKeys：每个 public static 字段都是非空 SettingDef，键名与字段名一致、分类与默认值非空。
    // SettingKeys 是纯 Java 类（标题资源与 Color.BLACK 都是编译期常量、不触碰 R/Color，Point 默认值靠单测桩返回默认值），
    // 反射初始化绝不会加载 SettingSave（其 MMKV 静态字段是 native 的，JVM 里不能初始化）
    @Test
    public void settingDefsAreComplete() throws Exception {
        Class<?> clazz = Class.forName("top.bogey.touch_tool.bean.save.setting.SettingKeys");
        Field[] fields = clazz.getDeclaredFields();
        int count = 0;
        for (Field field : fields) {
            if (!Modifier.isPublic(field.getModifiers()) || !Modifier.isStatic(field.getModifiers())) continue;
            count++;
            Object value = field.get(null);
            assertNotNull("字段值不是 SettingDef：" + field.getName(), value);
            assertTrue("字段类型不是 SettingDef：" + field.getName(), value instanceof SettingDef);
            SettingDef<?> def = (SettingDef<?>) value;
            assertEquals("def.getKey() 与字段名不一致：" + field.getName(), field.getName(), def.getKey());
            assertTrue("分类为空：" + field.getName(), def.getCategory() != null && !def.getCategory().isEmpty());
            assertNotNull("默认值为空：" + field.getName(), def.getDefaultValue());
        }
        assertTrue("SettingKeys 没有声明任何 def", count > 0);
    }

    // 源码级核对：SettingSaver 里每个 def 恰好被构造一次，且构造不再带第二参数（默认值单一事实源在 SettingKeys）
    @Test
    public void settingDefsAllConstructedOnce() throws Exception {
        String saver = read("src/main/java/top/bogey/touch_tool/bean/save/setting/SettingSaver.java");

        // 反射 SettingKeys 取字段集合（只读字段名，不读取字段值）
        Class<?> clazz = Class.forName("top.bogey.touch_tool.bean.save.setting.SettingKeys", false, getClass().getClassLoader());
        Set<String> declared = new LinkedHashSet<>();
        for (Field field : clazz.getDeclaredFields()) {
            if (Modifier.isPublic(field.getModifiers()) && Modifier.isStatic(field.getModifiers())) declared.add(field.getName());
        }
        assertTrue("SettingKeys 没有声明任何键", declared.size() > 0);

        Map<String, Integer> constructed = new LinkedHashMap<>();
        Matcher constructionMatcher = DEF_CONSTRUCTION.matcher(saver);
        while (constructionMatcher.find()) {
            constructed.merge(constructionMatcher.group(1), 1, Integer::sum);
        }
        assertTrue("SettingSaver 没有按 def 构造任何设置项", constructed.size() > 0);

        Set<String> missing = new TreeSet<>(declared);
        missing.removeAll(constructed.keySet());
        Set<String> unknown = new TreeSet<>(constructed.keySet());
        unknown.removeAll(declared);
        Set<String> duplicated = new TreeSet<>();
        for (Map.Entry<String, Integer> entry : constructed.entrySet()) {
            if (entry.getValue() != 1) duplicated.add(entry.getKey() + "(" + entry.getValue() + "次)");
        }

        assertTrue("声明了但 SettingSaver 未构造的 def：" + missing, missing.isEmpty());
        assertTrue("SettingSaver 构造了未声明的 def：" + unknown, unknown.isEmpty());
        assertTrue("被重复构造的 def：" + duplicated, duplicated.isEmpty());

        Matcher withValueMatcher = DEF_WITH_VALUE.matcher(saver);
        boolean hasWithValue = withValueMatcher.find();
        String sample = hasWithValue ? "，如 " + withValueMatcher.group(0) : "";
        assertTrue("构造还带第二参数（默认值没有收敛到 def）" + sample, !hasWithValue);
    }

    private static void assertLayoutsInSync(String portraitLayout, String landscapeLayout, String label) throws IOException {
        Set<String> portrait = ids(read(portraitLayout));
        Set<String> landscape = ids(read(landscapeLayout));

        assertTrue(label + "竖屏布局没有可用的行 id", portrait.size() > 0);
        assertTrue(label + "横屏布局没有可用的行 id", landscape.size() > 0);

        Set<String> onlyPortrait = new TreeSet<>(portrait);
        onlyPortrait.removeAll(landscape);
        Set<String> onlyLandscape = new TreeSet<>(landscape);
        onlyLandscape.removeAll(portrait);

        assertTrue("只存在于竖屏布局：" + onlyPortrait, onlyPortrait.isEmpty());
        assertTrue("只存在于横屏布局：" + onlyLandscape, onlyLandscape.isEmpty());
    }

    // 所在区块布局：权限设置与任务设置各自独立成区，其余四组都在设置主页布局里
    private static String layoutOf(String group, boolean landscape) {
        if ("权限设置".equals(group)) return landscape ? PERMISSION_LAYOUT_LAND : PERMISSION_LAYOUT;
        if ("任务设置".equals(group)) return landscape ? TASK_LAYOUT_LAND : TASK_LAYOUT;
        return landscape ? SETTING_LAYOUT_LAND : SETTING_LAYOUT;
    }

    // 一套屏幕方向下的三个区块布局
    private static List<String> settingLayouts(boolean landscape) {
        if (landscape) return Arrays.asList(SETTING_LAYOUT_LAND, PERMISSION_LAYOUT_LAND, TASK_LAYOUT_LAND);
        return Arrays.asList(SETTING_LAYOUT, PERMISSION_LAYOUT, TASK_LAYOUT);
    }

    /**
     * 主页布局里各组依次出现的 id：竖屏是权限 → 应用 → 任务 → 蓝图 → 偏好 → 系统辅助，
     * 横屏是左栏（权限 / 应用 / 系统辅助）在前、右栏（任务 / 蓝图 / 偏好）在后
     */
    private static String[] pageOrder(boolean landscape) {
        List<String> order = new ArrayList<>();
        order.add("enableHero");
        order.add("permissionBlockStub");
        order.add("versionText");
        order.addAll(Arrays.asList(SETTING_GROUPS.get("应用设置")));
        if (landscape) {
            order.addAll(Arrays.asList(SETTING_GROUPS.get("系统辅助")));
            order.add("taskBlockStub");
            order.addAll(Arrays.asList(SETTING_GROUPS.get("蓝图设置")));
            order.addAll(Arrays.asList(SETTING_GROUPS.get("偏好设置")));
        } else {
            order.add("taskBlockStub");
            order.addAll(Arrays.asList(SETTING_GROUPS.get("蓝图设置")));
            order.addAll(Arrays.asList(SETTING_GROUPS.get("偏好设置")));
            order.addAll(Arrays.asList(SETTING_GROUPS.get("系统辅助")));
        }
        return order.toArray(new String[0]);
    }

    // 按出现顺序切出布局里全部 android:id
    private static List<String> orderedIds(String layout) {
        List<String> ids = new ArrayList<>();
        Matcher matcher = ID_ATTRIBUTE.matcher(layout);
        while (matcher.find()) ids.add(matcher.group(1));
        return ids;
    }

    // 指定的一组 id 在布局里的出现顺序（只保留出现过的）
    private static List<String> rowsInOrder(String layout, String[] rows) {
        Set<String> wanted = new LinkedHashSet<>(Arrays.asList(rows));
        List<String> ordered = new ArrayList<>();
        for (String id : orderedIds(layout)) {
            if (wanted.contains(id) && !ordered.contains(id)) ordered.add(id);
        }
        return ordered;
    }

    private static void assertInOrder(String label, List<String> ids, String[] expected) {
        int last = -1;
        String previous = null;
        for (String id : expected) {
            int index = ids.indexOf(id);
            assertTrue(label + " 里缺少 " + id, index >= 0);
            assertTrue(label + " 里 " + id + " 排在了 " + previous + " 之前", index > last);
            last = index;
            previous = id;
        }
    }

    private static Set<String> ids(String layout) {
        Set<String> ids = new TreeSet<>();
        Matcher matcher = ID_ATTRIBUTE.matcher(layout);
        while (matcher.find()) ids.add(matcher.group(1));
        return ids;
    }

    private static int countArrayItems(String xml, String name) {
        int start = xml.indexOf("<string-array name=\"" + name + "\">");
        if (start < 0) return -1;
        int end = xml.indexOf("</string-array>", start);
        if (end < 0) return -1;
        String body = xml.substring(start, end);
        int count = 0;
        Matcher matcher = ARRAY_ITEMS.matcher(body);
        while (matcher.find()) count++;
        return count;
    }
}
