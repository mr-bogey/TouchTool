package top.bogey.touch_tool.service.display;

import android.os.Parcel;
import android.os.Parcelable;

import androidx.annotation.NonNull;

// 指定屏顶部可见任务的窗口信息（P0）：小窗（freeform）检测与触发卡都读这份快照。
// 由特权进程解析 dumpsys activity activities 后通过 Binder 回传，App 进程不再自己解析大段文本。
public class WindowTaskInfo implements Parcelable {
    public static final int MODE_UNKNOWN = 0;
    public static final int MODE_FULLSCREEN = 1;
    public static final int MODE_FREEFORM = 2;
    public static final int MODE_MULTI_WINDOW = 3;
    public static final int MODE_PINNED = 4;

    public final String packageName;
    public final String activityName;
    public final int taskId;
    public final int windowingMode;

    public WindowTaskInfo(String packageName, String activityName, int taskId, int windowingMode) {
        this.packageName = packageName;
        this.activityName = activityName;
        this.taskId = taskId;
        this.windowingMode = windowingMode;
    }

    protected WindowTaskInfo(Parcel in) {
        packageName = in.readString();
        activityName = in.readString();
        taskId = in.readInt();
        windowingMode = in.readInt();
    }

    public static final Creator<WindowTaskInfo> CREATOR = new Creator<>() {
        @Override
        public WindowTaskInfo createFromParcel(Parcel in) {
            return new WindowTaskInfo(in);
        }

        @Override
        public WindowTaskInfo[] newArray(int size) {
            return new WindowTaskInfo[size];
        }
    };

    // 是否系统小窗（自由窗口）；分屏、画中画不算
    public boolean isFreeform() {
        return windowingMode == MODE_FREEFORM;
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        dest.writeString(packageName);
        dest.writeString(activityName);
        dest.writeInt(taskId);
        dest.writeInt(windowingMode);
    }
}
