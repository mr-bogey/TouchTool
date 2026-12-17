package top.bogey.touch_tool.debug;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.TextView;

/**
 * debug 专用卡片画廊入口：启动前台渲染服务后退出（渲染不需要 UI 焦点，切后台也不中断）。
 */
public class CardGalleryActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        TextView status = new TextView(this);
        status.setText("卡片渲染已在后台服务中开始，完成后查看 files/cards/_DONE.txt");
        setContentView(status);
        startForegroundService(new Intent(this, CardRenderService.class));
        finish();
    }
}
