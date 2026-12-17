package top.bogey.touch_tool.utils;

import android.content.Context;
import android.widget.Toast;

import top.bogey.touch_tool.R;

public class TagNameUtil {
    // 芯片宽度有限，名字超过这个长度就截断得看不清了
    public static final int MAX_LENGTH = 20;

    // 新建/重命名共用的名字校验：空名、超长直接提示并返回 false
    public static boolean check(Context context, String name) {
        if (name == null || name.trim().isEmpty()) {
            Toast.makeText(context, R.string.tag_name_empty, Toast.LENGTH_SHORT).show();
            return false;
        }
        if (name.trim().length() > MAX_LENGTH) {
            Toast.makeText(context, context.getString(R.string.tag_name_too_long, MAX_LENGTH), Toast.LENGTH_SHORT).show();
            return false;
        }
        return true;
    }
}
