package top.bogey.touch_tool.ui.blueprint.geometry;

import top.bogey.touch_tool.ui.blueprint.geometry.CardLayoutSpec.Box;
import top.bogey.touch_tool.ui.blueprint.pin.PinSlotGeometry;

/** 槽位中心和连线热区共用同一个针脚排版结果。 */
public record PinGeometry(PinLayoutSpec spec, float slotX, float slotY, Box hit) {
    // 维持上下 24dp、左右 32dp 的连线区域。
    static PinGeometry resolve(PinLayoutSpec pin, float density) {
        Box row = pin.row();
        Box slot = pin.slot();
        float size = (pin.vertical() ? 24 : 32) * density;
        float x = !pin.vertical() && pin.out() ? row.right() - size : row.left();
        float y = pin.vertical() && pin.out() ? row.bottom() - size : row.top();
        Box hit = new Box(x, y, pin.vertical() ? row.right() : x + size,
                pin.vertical() ? y + size : row.bottom());
        return new PinGeometry(pin,
                PinSlotGeometry.slotBaseX(slot.left(), slot.width(), pin.out(), pin.vertical()),
                PinSlotGeometry.slotBaseY(slot.top(), slot.height(), pin.out(), pin.vertical()), hit);
    }
}
