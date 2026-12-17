package top.bogey.touch_tool.service.display;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

// 顶层窗口解析（C3）：从真实 dumpsys window windows 片段里取屏、包名与 FLAG_SECURE
public class WindowDumpParserTest {
    private static final String DUMP = String.join("\n",
            "WINDOW MANAGER WINDOWS (dumpsys window windows)",
            "  Window #0 Window{b04e393 u0 com.example.secure}:",
            "    mDisplayId=2 mSession=Session{9a156c0 14780:u0a10309} mClient=android.os.BinderProxy@1886082",
            "    mAttrs={(1314,1169)(wrapxwrap) ty=APPLICATION fmt=RGBA_8888",
            "      fl=SECURE LAYOUT_IN_SCREEN HARDWARE_ACCELERATED",
            "      bhv=DEFAULT}",
            "    mViewVisibility=0x0 mHaveFrame=true mObscured=false",
            "    isVisible=true",
            "  Window #1 Window{c422378 u0 com.example.app}:",
            "    mDisplayId=2 mSession=Session{65e9db8 21245:u0a10356} mClient=android.os.BinderProxy@8a66ef8",
            "    mAttrs={(0,0)(fillxfill) ty=APPLICATION fmt=TRANSLUCENT",
            "      fl=NOT_FOCUSABLE HARDWARE_ACCELERATED",
            "      bhv=DEFAULT}",
            "    mViewVisibility=0x0 mHaveFrame=true",
            "    isVisible=true",
            "  Window #2 Window{7cffd1 u0 com.example.hidden}:",
            "    mDisplayId=2 mSession=Session{7cffd1 1:u0a1}",
            "    mAttrs={(0,0)(fillxfill) fl=SECURE",
            "    mViewVisibility=0x4 mHaveFrame=true",
            "    isVisible=false");
    private static final String EMPTY = "WINDOW MANAGER WINDOWS (dumpsys window windows)\n";

    @Test
    public void parsesDisplayPackageAndSecureFlag() {
        assertEquals(3, WindowDumpParser.parse(DUMP).size());
        WindowDumpParser.WindowInfo top = WindowDumpParser.topWindow(DUMP, 2);
        assertNotNull(top);
        assertEquals("com.example.secure", top.packageName);
        assertTrue(top.secure);
        assertTrue(WindowDumpParser.isTopWindowSecure(DUMP, 2));
    }

    @Test
    public void unknownOrEmptyDisplayHasNoWindow() {
        assertNull(WindowDumpParser.topWindow(EMPTY, 0));
        assertNull(WindowDumpParser.topWindow(DUMP, 7));
        assertFalse(WindowDumpParser.isTopWindowSecure(EMPTY, 0));
        assertFalse(WindowDumpParser.isTopWindowSecure(null, 0));
    }

    @Test
    public void invisibleSecureWindowIsNotMistakenForTop() {
        // 第 3 个窗口是 SECURE 但不可见，不应被当作顶层安全页
        WindowDumpParser.WindowInfo third = WindowDumpParser.parse(DUMP).get(2);
        assertEquals("com.example.hidden", third.packageName);
        assertFalse(third.visible);
        assertTrue(third.secure);
        // 若把该屏最上层换成普通窗口，就不应判定为安全页
        String withoutSecure = DUMP.replace("fl=SECURE LAYOUT_IN_SCREEN", "fl=LAYOUT_IN_SCREEN");
        assertFalse(WindowDumpParser.isTopWindowSecure(withoutSecure, 2));
    }
}
