package top.bogey.touch_tool.service.display;

import android.content.AttributionSource;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.Build;
import android.os.Process;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

// 特权进程里的 Context 包装：把包名伪装成 com.android.shell。
// 系统服务不只校验 uid，还会校验「包名属于调用方 uid」（DisplayManagerService.validatePackageName 等），
// Shizuku UserService 的 uid 是 2000，但默认 Context 的包名是 App 自己的，直接用会抛 SecurityException。
public class ShellContext extends ContextWrapper {
    public static final String PACKAGE_NAME = "com.android.shell";

    public ShellContext(Context base) {
        super(base);
    }

    @Override
    public String getPackageName() {
        return PACKAGE_NAME;
    }

    @Override
    public String getOpPackageName() {
        return PACKAGE_NAME;
    }

    @Override
    public Context getApplicationContext() {
        return this;
    }

    // API 31+ 部分系统服务按 AttributionSource 校验，这里同样报 shell 包名
    @Nullable
    @Override
    public AttributionSource getAttributionSource() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                return new AttributionSource.Builder(Process.myUid())
                        .setPackageName(PACKAGE_NAME)
                        .build();
            } catch (Throwable ignored) {
                // 个别 ROM 裁剪了 Builder：退回底层 Context 的归属信息
                return super.getAttributionSource();
            }
        }
        // API 31 以下没有 AttributionSource，框架也不会调用到这里
        return null;
    }

    @NonNull
    @Override
    public String toString() {
        return "ShellContext{" + PACKAGE_NAME + "}";
    }
}
