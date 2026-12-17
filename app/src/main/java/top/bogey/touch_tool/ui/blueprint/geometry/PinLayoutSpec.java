package top.bogey.touch_tool.ui.blueprint.geometry;

import top.bogey.touch_tool.ui.blueprint.geometry.CardLayoutSpec.Box;
import top.bogey.touch_tool.ui.blueprint.geometry.CardLayoutSpec.Label;

/** 针脚顺序跟随动作。四个方向由输入输出和横竖两个标志确定。 */
public record PinLayoutSpec(String id, boolean out, boolean vertical, boolean linked,
                            Box row, Label name, Box value, Label valueText, Box slot,
                            Box clipboard, Box remove, Box reorder) {}
