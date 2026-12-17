package top.bogey.touch_tool.ui.blueprint.geometry;

import java.util.LinkedHashMap;
import java.util.Map;
import top.bogey.touch_tool.ui.blueprint.geometry.CardLayoutSpec.Box;

/** 只缓存相对卡片左上角的几何。移动、相机和不足一格的余量均由使用方叠加。 */
public final class CardGeometry {
    public final CardLayoutSpec spec;
    private final Map<String, PinGeometry> pins = new LinkedHashMap<>();

    // 保留针脚声明顺序，隐藏和回收的行不参与命中。
    public CardGeometry(CardLayoutSpec spec, float density) {
        this.spec = spec;
        for (PinLayoutSpec pin : spec.pins()) pins.put(pin.id(), PinGeometry.resolve(pin, density));
    }

    public PinGeometry pin(String id) { return pins.get(id); }

    // 传入卡片局部坐标，按钮与整个可见针脚行都禁止拖卡。
    public boolean isEmpty(float x, float y) {
        for (Box button : spec.buttons()) if (button.contains(x, y)) return false;
        for (PinLayoutSpec pin : spec.pins()) if (pin.row().contains(x, y)) return false;
        return true;
    }
}
