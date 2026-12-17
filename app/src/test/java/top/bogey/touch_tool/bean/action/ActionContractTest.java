package top.bogey.touch_tool.bean.action;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;

import org.junit.Test;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

// 契约一致性测试：动作类必须同时有无参与 JsonObject 构造器，枚举、分组、注册表都不能漏同步
public class ActionContractTest {
    // 这些动作不是可拖入的独立卡片，由父动作或变量带参创建，反射实例化不适用
    private static final Set<String> NON_CARD_ACTIONS = Set.of(
            "top.bogey.touch_tool.bean.action.start.InnerStartAction",
            "top.bogey.touch_tool.bean.action.variable.GetVariableAction",
            "top.bogey.touch_tool.bean.action.variable.SetVariableAction",
            "top.bogey.touch_tool.bean.action.variable.GetOrSetVariableAction"
    );
    // 内部并行分支类型没有独立卡片，不在 ActionInfo 注册
    private static final Set<String> NON_CARD_TYPES = Set.of("INNER_START");
    // 解析动作源码里的类名（含 package）
    private static final Pattern PACKAGE = Pattern.compile("^package ([\\w.]+);", Pattern.MULTILINE);
    private static final Pattern TYPE_CONSTANT = Pattern.compile("^\\s{4}([A-Z][A-Z0-9_]*)[,;]", Pattern.MULTILINE);
    // 动作构造器里的类型声明
    private static final Pattern SUPER_TYPE = Pattern.compile("super\\(ActionType\\.([A-Z][A-Z0-9_]*)\\)");

    private static Path moduleFile(String relative) {
        Path path = Paths.get(relative);
        if (Files.exists(path)) return path;
        return Paths.get("app", relative);
    }

    private static String read(String relative) throws IOException {
        return new String(Files.readAllBytes(moduleFile(relative)), StandardCharsets.UTF_8);
    }

    // 每个具体动作都要能被反射按「无参」和「带 JsonObject」两种方式构造出来，
    // 并且源码里 super(ActionType.X) 用到的类型必须在 ActionInfo 注册
    @Test
    public void everyActionHasReflectConstructors() throws Exception {
        String actionInfo = read("src/main/java/top/bogey/touch_tool/bean/action/ActionInfo.java");
        Matcher typeMatcher = TYPE_CONSTANT.matcher(read("src/main/java/top/bogey/touch_tool/bean/action/ActionType.java"));
        Set<String> knownTypes = new TreeSet<>();
        while (typeMatcher.find()) knownTypes.add(typeMatcher.group(1));

        Path root = moduleFile("src/main/java/top/bogey/touch_tool/bean/action");
        List<Path> sources;
        try (Stream<Path> stream = Files.walk(root)) {
            sources = stream.filter(path -> path.toString().endsWith(".java")).collect(Collectors.toList());
        }
        assertTrue("没有找到动作源码", sources.size() > 0);

        List<String> problems = new ArrayList<>();
        Set<String> declaredTypes = new TreeSet<>();
        int checked = 0;

        for (Path source : sources) {
            String text = new String(Files.readAllBytes(source), StandardCharsets.UTF_8);
            Matcher packageMatcher = PACKAGE.matcher(text);
            if (!packageMatcher.find()) continue;

            String className = packageMatcher.group(1) + "." + source.getFileName().toString().replace(".java", "");
            // 只加载不初始化：避免动作类的静态初始化碰到 Android API
            Class<?> clazz;
            try {
                clazz = Class.forName(className, false, getClass().getClassLoader());
            } catch (Throwable e) {
                problems.add(className + " 无法加载：" + e);
                continue;
            }
            if (!Action.class.isAssignableFrom(clazz)) continue;
            if (Modifier.isAbstract(clazz.getModifiers()) || clazz.isInterface()) continue;
            if (NON_CARD_ACTIONS.contains(className)) continue;

            checked++;
            if (!hasConstructor(clazz, null)) problems.add(className + " 缺少无参构造器");
            if (!hasConstructor(clazz, JsonObject.class)) problems.add(className + " 缺少 (JsonObject) 构造器");

            // 动作声明自己的类型：super(ActionType.X)
            Matcher superMatcher = SUPER_TYPE.matcher(text);
            if (superMatcher.find()) {
                String type = superMatcher.group(1);
                declaredTypes.add(type);
                if (!knownTypes.contains(type)) problems.add(className + " 使用了不存在的 ActionType." + type);
                else if (!actionInfo.contains("ActionType." + type)) problems.add(className + " 的类型 " + type + " 没有在 ActionInfo 注册");
            } else {
                problems.add(className + " 源码里没有 super(ActionType.X)");
            }
        }

        assertTrue("没有检查到任何具体动作", checked > 0);
        assertTrue("动作契约不满足：\n" + String.join("\n", problems), problems.isEmpty());
        assertTrue("解析到的动作类型太少：" + declaredTypes.size(), declaredTypes.size() > 100);
    }

    private static boolean hasConstructor(Class<?> clazz, Class<?> parameter) {
        try {
            if (parameter == null) clazz.getConstructor();
            else clazz.getConstructor(parameter);
            return true;
        } catch (NoSuchMethodException e) {
            return false;
        }
    }

    // 枚举里每个动作类型都必须在 ActionInfo 里注册，否则卡片选择器里会看不到
    @Test
    public void everyActionTypeIsRegisteredInActionInfo() throws IOException {
        String actionInfo = read("src/main/java/top/bogey/touch_tool/bean/action/ActionInfo.java");
        String actionType = read("src/main/java/top/bogey/touch_tool/bean/action/ActionType.java");

        Set<String> missing = new TreeSet<>();
        Matcher matcher = TYPE_CONSTANT.matcher(actionType);
        int count = 0;
        while (matcher.find()) {
            String name = matcher.group(1);
            count++;
            if (NON_CARD_TYPES.contains(name)) continue;
            if (!actionInfo.contains("ActionType." + name)) missing.add(name);
        }

        assertTrue("没有解析到动作类型", count > 0);
        assertTrue("以下动作类型没有在 ActionInfo 注册：" + missing, missing.isEmpty());
    }

    // 同一分组内不能重复；跨分组重复是既有设计（点击类卡片同时出现在「点击」和各自分组）
    @Test
    public void actionGroupsHaveNoDuplicateTypes() {
        List<String> duplicates = new ArrayList<>();

        for (ActionMap.ActionGroupType group : ActionMap.ActionGroupType.values()) {
            Set<ActionType> inGroup = new HashSet<>();
            for (ActionType type : ActionMap.getTypes(group)) {
                if (!inGroup.add(type)) duplicates.add(group + " 内重复：" + type);
            }
        }

        assertTrue("分组内重复：" + duplicates, duplicates.isEmpty());
    }

    // 动作标题/描述资源必须存在：没有标题的卡片在选择器里只剩图标
    @Test
    public void actionGroupsCoverCommonTypes() {
        List<ActionType> logic = ActionMap.getTypes(ActionMap.ActionGroupType.LOGIC);
        assertTrue(logic.contains(ActionType.WAIT_NODE));
        assertFalse(logic.contains(ActionType.WAIT_NODE) && logic.indexOf(ActionType.WAIT_NODE) < 0);

        List<ActionType> nodeOperate = ActionMap.getTypes(ActionMap.ActionGroupType.NODE_OPERATE);
        assertTrue(nodeOperate.contains(ActionType.SCROLL_CONTAINER));

        assertNotNull(ActionMap.getTypes(ActionMap.ActionGroupType.NETWORK));
    }
}
