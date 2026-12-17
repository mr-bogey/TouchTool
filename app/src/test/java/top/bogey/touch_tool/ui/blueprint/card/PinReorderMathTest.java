package top.bogey.touch_tool.ui.blueprint.card;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

// 针脚拖动排序：让位进度、相邻格位、默认针脚守卫与重排后的顺序写回
public class PinReorderMathTest {

    @Test
    public void progressIsClampedToOneRow() {
        // 指尖刚好在本行内：进度就是走过本行的比例
        assertEquals(0f, PinReorderMath.progress(0f, 100f), 0.0001f);
        assertEquals(0.5f, PinReorderMath.progress(50f, 100f), 0.0001f);
        assertEquals(0.5f, PinReorderMath.progress(-50f, 100f), 0.0001f);
        // 越过一整行后封顶，让位不会继续往外推
        assertEquals(1f, PinReorderMath.progress(160f, 100f), 0.0001f);
        // 行还没量出尺寸时不让位（布局第一帧）
        assertEquals(0f, PinReorderMath.progress(50f, 0f), 0.0001f);
    }

    @Test
    public void letGapOffsetOpposesDragDirection() {
        // 往后拖（下/右）：相邻行往前（上/左）让；往前拖则相反
        assertEquals(-50f, PinReorderMath.letGapOffset(1, 0.5f, 100f), 0.0001f);
        assertEquals(50f, PinReorderMath.letGapOffset(-1, 0.5f, 100f), 0.0001f);
        // 进度为 0 不动
        assertEquals(0f, PinReorderMath.letGapOffset(1, 0f, 100f), 0.0001f);
        // 方向未知或行没量出尺寸时不动
        assertEquals(0f, PinReorderMath.letGapOffset(0, 0.5f, 100f), 0.0001f);
        assertEquals(0f, PinReorderMath.letGapOffset(1, 0.5f, 0f), 0.0001f);
    }

    @Test
    public void letGapNeverFillsTheWholeSlot() {
        // 让满一整行时平移量正好等于换位后的格位差，ItemAnimator 会认为没有动画可做、
        // 也就不会把平移清零，那一行会永远停在偏移位置上；所以最多只推到九成
        assertEquals(-PinReorderMath.MAX_LET_GAP * 100f, PinReorderMath.letGapOffset(1, 1f, 100f), 0.0001f);
        assertEquals(-PinReorderMath.MAX_LET_GAP * 100f, PinReorderMath.letGapOffset(1, 1.6f, 100f), 0.0001f);
        assertTrue(PinReorderMath.MAX_LET_GAP < 1f);
    }

    @Test
    public void neighborIndexStopsAtEnds() {
        assertEquals(3, PinReorderMath.neighborIndex(2, 1, 5));
        assertEquals(1, PinReorderMath.neighborIndex(2, -1, 5));
        // 首行往前、末行往后都没有相邻行
        assertEquals(-1, PinReorderMath.neighborIndex(0, -1, 5));
        assertEquals(-1, PinReorderMath.neighborIndex(4, 1, 5));
        // 方向未知也不认目标
        assertEquals(-1, PinReorderMath.neighborIndex(2, 0, 5));
    }

    @Test
    public void canMoveRejectsIntervalsAcrossDefaultPins() {
        // 0、1、3 可拖，2 是默认针脚所在行
        boolean[] movable = {true, true, false, true};
        assertTrue(PinReorderMath.canMove(0, 1, movable));
        assertTrue(PinReorderMath.canMove(1, 0, movable));
        // 区间里夹着默认针脚就不能换
        assertFalse(PinReorderMath.canMove(1, 3, movable));
        assertFalse(PinReorderMath.canMove(0, 3, movable));
        // 原地不动、越界、空列表都不换
        assertFalse(PinReorderMath.canMove(1, 1, movable));
        assertFalse(PinReorderMath.canMove(0, 4, movable));
        assertFalse(PinReorderMath.canMove(-1, 1, movable));
        assertFalse(PinReorderMath.canMove(0, 1, new boolean[0]));
    }

    @Test
    public void writeBackKeepsDefaultPinsInPlace() {
        // 针脚列表里夹着默认针脚 d，参与排序的是 a、b、c
        String d = "d";
        List<String> pins = new ArrayList<>(Arrays.asList("a", d, "b", "c"));
        List<String> before = new ArrayList<>(Arrays.asList("a", "b", "c"));
        List<String> after = new ArrayList<>(Arrays.asList("c", "a", "b"));

        assertTrue(PinReorderMath.writeBack(pins, before, after));
        // 默认针脚的位置不变，只有可拖的槽位按新顺序写回
        assertEquals(Arrays.asList("c", d, "a", "b"), pins);
    }

    @Test
    public void writeBackRefusesWhenCountsDisagree() {
        List<String> pins = new ArrayList<>(Arrays.asList("a", "b"));
        List<String> before = new ArrayList<>(Arrays.asList("a", "b"));
        List<String> after = new ArrayList<>(Arrays.asList("b"));

        // 数量对不上就整体放弃，不能只写一半把顺序弄坏
        assertFalse(PinReorderMath.writeBack(pins, before, after));
        assertEquals(Arrays.asList("a", "b"), pins);
        // 空顺序没有可写回的内容
        assertFalse(PinReorderMath.writeBack(pins, new ArrayList<>(), new ArrayList<>()));
    }

    @Test
    public void axisOffsetPicksTheDragAxis() {
        // 竖直针脚的列表横向排布：拖动轴是横轴；水平针脚取纵轴
        assertEquals(37f, PinReorderMath.axisOffset(37f, -12f, true), 0.0001f);
        assertEquals(-12f, PinReorderMath.axisOffset(37f, -12f, false), 0.0001f);
        // 同一行高/宽在两种朝向下都要能作为“一格长度”传入
        assertEquals(140f, PinReorderMath.axisOffset(140f, 70f, true), 0.0001f);
        assertEquals(70f, PinReorderMath.axisOffset(140f, 70f, false), 0.0001f);
    }

    @Test
    public void moveThresholdLeavesARemainderForTheSwapAnimation() {
        // 阈值必须在 0~1 之间：让出去的部分跟手，剩下的一段由换位动画补完；
        // 取满一整行时换位瞬间平移量刚好为零，那一段动画就没有内容可补了
        assertTrue(PinReorderMath.MOVE_THRESHOLD > 0f);
        assertTrue(PinReorderMath.MOVE_THRESHOLD < 1f);
    }
}
