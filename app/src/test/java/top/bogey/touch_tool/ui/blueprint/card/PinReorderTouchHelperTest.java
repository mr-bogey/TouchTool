package top.bogey.touch_tool.ui.blueprint.card;

import static org.junit.Assert.assertNotNull;

import org.junit.Test;

import top.bogey.touch_tool.utils.ui.DragViewHolderHelper;
import top.bogey.touch_tool.utils.ui.IDragAbleRecycleViewAdapter;

// 自定义卡片/列表卡用的是普通拖动适配器，构造 PinReorderTouchHelper 不能强转成动态针脚适配器
public class PinReorderTouchHelperTest {

    @Test
    public void genericAdapterDoesNotCrash() {
        IDragAbleRecycleViewAdapter adapter = new IDragAbleRecycleViewAdapter() {
            @Override
            public void swap(int from, int to) {
            }
        };
        PinReorderTouchHelper helper = new PinReorderTouchHelper(DragViewHolderHelper.VERTICAL, adapter, null);
        assertNotNull(helper);
    }
}
