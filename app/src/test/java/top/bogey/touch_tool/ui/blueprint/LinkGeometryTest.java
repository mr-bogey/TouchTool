package top.bogey.touch_tool.ui.blueprint;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

// 连线几何：内容坐标 ↔ 屏幕坐标的换算，以及「端点没变就复用路径」的判等
public class LinkGeometryTest {

    @Test
    public void contentAndScreenAreInverse() {
        float offset = 132.5f, pan = -17.25f, scale = 0.75f;
        float content = 240f;
        float screen = LinkGeometry.toScreen(content, offset, pan, scale);
        assertEquals(content, LinkGeometry.toContent(screen, offset, pan, scale), 0.0001f);
        // 屏幕原点对应的内容坐标（内容视口左上角）
        assertEquals(-(offset + pan) / scale, LinkGeometry.toContent(0, offset, pan, scale), 0.0001f);
    }

    @Test
    public void contentViewportMovesWithCameraButContentStaysPut() {
        // 同一张卡的内容坐标与相机的平移缩放无关：这正是「缩放不重建路径」的前提
        float scale = 0.75f, pan = 0f;
        float[] contentPoints = {0f, 120f, 360f};
        for (float cameraOffset : new float[]{0f, -500f, 880f}) {
            for (float content : contentPoints) {
                float screen = LinkGeometry.toScreen(content, cameraOffset, pan, scale);
                assertEquals(content, LinkGeometry.toContent(screen, cameraOffset, pan, scale), 0.0001f);
            }
        }
    }

    @Test
    public void scalingKeepsTheVisibleContentWindowProportional() {
        float offset = 100f;
        float width = 1000f;
        float leftAt1 = LinkGeometry.toContent(0, offset, 0, 1f);
        float rightAt1 = LinkGeometry.toContent(width, offset, 0, 1f);
        float leftAtHalf = LinkGeometry.toContent(0, offset, 0, 0.5f);
        float rightAtHalf = LinkGeometry.toContent(width, offset, 0, 0.5f);
        // 缩小一半时一屏能看到两倍的内容
        assertEquals(2f * (rightAt1 - leftAt1), rightAtHalf - leftAtHalf, 0.01f);
        // 左上角换算同样按缩放放大
        assertEquals(2f * leftAt1, leftAtHalf, 0.01f);
    }

    @Test
    public void sameLineToleratesFloatNoiseOnly() {
        assertTrue(LinkGeometry.sameLine(10f, 20f, 30f, 40f, 10f, 20f, 30f, 40f));
        // 同一套算式重算的浮点误差
        assertTrue(LinkGeometry.sameLine(10f, 20f, 30f, 40f,
                10f + LinkGeometry.POINT_EPSILON / 2f, 20f, 30f, 40f));
        // 真挪了位置：路径必须重建
        assertFalse(LinkGeometry.sameLine(10f, 20f, 30f, 40f,
                10f + LinkGeometry.POINT_EPSILON * 2f, 20f, 30f, 40f));
        assertFalse(LinkGeometry.sameLine(10f, 20f, 30f, 40f, 10f, 20f, 30f, 41f));
    }

    @Test
    public void zeroScaleDoesNotProduceNaN() {
        assertEquals(0f, LinkGeometry.toContent(100f, 10f, 0f, 0f), 0f);
    }
}
