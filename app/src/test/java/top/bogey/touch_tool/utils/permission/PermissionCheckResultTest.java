package top.bogey.touch_tool.utils.permission;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

// 必要权限自检结果：状态码、缺失清单与单项状态
public class PermissionCheckResultTest {

    // 四项都已授予：整体通过，缺失清单为空
    @Test
    public void allGrantedReturnsOkCode() {
        List<PermissionCheckResult.Item> items = Arrays.asList(
                item(PermissionCheckResult.Type.ACCESSIBILITY, true),
                item(PermissionCheckResult.Type.NOTIFICATION, true),
                item(PermissionCheckResult.Type.OVERLAY, true),
                item(PermissionCheckResult.Type.ALL_FILES, true)
        );

        PermissionCheckResult result = PermissionCheckResult.of(items);

        assertTrue(result.isAllGranted());
        assertEquals(PermissionCheckResult.CODE_OK, result.getCode());
        assertTrue(result.getMissing().isEmpty());
        assertEquals(4, result.grantedCount());
    }

    // 缺一项：失败码，缺失清单只留未授予的那项
    @Test
    public void missingItemReturnsMissingCodeAndList() {
        List<PermissionCheckResult.Item> items = Arrays.asList(
                item(PermissionCheckResult.Type.ACCESSIBILITY, true),
                item(PermissionCheckResult.Type.NOTIFICATION, false),
                item(PermissionCheckResult.Type.OVERLAY, true),
                item(PermissionCheckResult.Type.ALL_FILES, true)
        );

        PermissionCheckResult result = PermissionCheckResult.of(items);

        assertFalse(result.isAllGranted());
        assertEquals(PermissionCheckResult.CODE_MISSING, result.getCode());
        assertEquals(1, result.getMissing().size());
        assertEquals(PermissionCheckResult.Type.NOTIFICATION, result.getMissing().get(0).type());
        assertEquals(3, result.grantedCount());
    }

    // 全部缺失时缺失清单按传入顺序保留
    @Test
    public void allMissingKeepsInputOrder() {
        List<PermissionCheckResult.Item> items = Arrays.asList(
                item(PermissionCheckResult.Type.ACCESSIBILITY, false),
                item(PermissionCheckResult.Type.NOTIFICATION, false)
        );

        PermissionCheckResult result = PermissionCheckResult.of(items);

        assertEquals(PermissionCheckResult.CODE_MISSING, result.getCode());
        assertEquals(2, result.getMissing().size());
        assertEquals(PermissionCheckResult.Type.ACCESSIBILITY, result.getMissing().get(0).type());
        assertEquals(PermissionCheckResult.Type.NOTIFICATION, result.getMissing().get(1).type());
        assertEquals(0, result.grantedCount());
    }

    // 单项状态码：授予为 0，未授予为 1
    @Test
    public void itemStateReflectsGrant() {
        assertEquals(PermissionCheckResult.STATE_GRANTED, item(PermissionCheckResult.Type.OVERLAY, true).state());
        assertEquals(PermissionCheckResult.STATE_DENIED, item(PermissionCheckResult.Type.OVERLAY, false).state());
    }

    // 空清单按「无必要权限缺失」处理
    @Test
    public void emptyItemsIsTreatedAsOk() {
        PermissionCheckResult result = PermissionCheckResult.of(List.of());

        assertTrue(result.isAllGranted());
        assertEquals(PermissionCheckResult.CODE_OK, result.getCode());
        assertTrue(result.getMissing().isEmpty());
    }

    private static PermissionCheckResult.Item item(PermissionCheckResult.Type type, boolean granted) {
        return new PermissionCheckResult.Item(type, granted, 0, 0);
    }
}
