package top.bogey.touch_tool.ui;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.RingtoneManager;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.WindowManager;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.callback.ActivityResultCallback;
import top.bogey.touch_tool.utils.permission.AppListPermissionHelper;

public class BaseActivity extends AppCompatActivity {
    static {
        System.loadLibrary("native");
    }

    private ActivityResultLauncher<Intent> intentLauncher;
    private ActivityResultLauncher<String> permissionLauncher;
    private ActivityResultLauncher<String[]> openDocumentLauncher;
    private ActivityResultLauncher<String> createDocumentLauncher;
    private ActivityResultLauncher<PickVisualMediaRequest> pickMediaLauncher;

    private ActivityResultCallback resultCallback;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        AppLog.d("BaseActivity", "onCreate: " + this.getClass().getName());

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowManager.LayoutParams params = getWindow().getAttributes();
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(params);
        }

        intentLauncher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            if (resultCallback == null) return;
            resultCallback.onResult(result.getResultCode(), result.getData());
        });

        permissionLauncher = registerForActivityResult(new ActivityResultContracts.RequestPermission(), result -> {
            if (resultCallback == null) return;
            if (result) resultCallback.onResult(RESULT_OK, null);
            else resultCallback.onResult(RESULT_CANCELED, null);
        });

        openDocumentLauncher = registerForActivityResult(new ActivityResultContracts.OpenDocument(), result -> {
            if (resultCallback == null) return;
            if (result != null) {
                Intent intent = new Intent();
                intent.setData(result);
                resultCallback.onResult(RESULT_OK, intent);
            } else {
                resultCallback.onResult(RESULT_CANCELED, null);
            }
        });

        createDocumentLauncher = registerForActivityResult(new ActivityResultContracts.CreateDocument("text/*"), result -> {
            if (resultCallback == null) return;
            if (result != null) {
                Intent intent = new Intent();
                intent.setData(result);
                resultCallback.onResult(RESULT_OK, intent);
            } else {
                resultCallback.onResult(RESULT_CANCELED, null);
            }
        });

        pickMediaLauncher = registerForActivityResult(new ActivityResultContracts.PickVisualMedia(), result -> {
            if (resultCallback == null) return;
            if (result != null) {
                Intent intent = new Intent();
                intent.setData(result);
                resultCallback.onResult(RESULT_OK, intent);
            } else {
                resultCallback.onResult(RESULT_CANCELED, null);
            }
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        AppLog.d("BaseActivity", "onStart: " + this.getClass().getName());
        AppUtil.scheduleAccessibilityRestart(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        AppLog.d("BaseActivity", "onResume: " + this.getClass().getName());
    }

    @Override
    protected void onPause() {
        super.onPause();
        AppLog.d("BaseActivity", "onPause: " + this.getClass().getName());
    }

    @Override
    protected void onStop() {
        super.onStop();
        AppLog.d("BaseActivity", "onStop: " + this.getClass().getName());
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        AppLog.d("BaseActivity", "onDestroy: " + this.getClass().getName());
        intentLauncher = null;
        permissionLauncher = null;
        openDocumentLauncher = null;
        createDocumentLauncher = null;
        pickMediaLauncher = null;
        resultCallback = null;
    }

    public void launchCapture(ActivityResultCallback callback) {
        if (intentLauncher == null) {
            if (callback != null) callback.onResult(Activity.RESULT_CANCELED, null);
            return;
        }
        resultCallback = callback;
        MediaProjectionManager manager = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        intentLauncher.launch(manager.createScreenCaptureIntent());
    }

    public void launchNotification(ActivityResultCallback callback) {
        if (permissionLauncher == null) {
            if (callback != null) callback.onResult(Activity.RESULT_CANCELED, null);
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            String permission = Manifest.permission.POST_NOTIFICATIONS;
            if (checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
                if (callback != null) callback.onResult(Activity.RESULT_OK, null);
            } else if (shouldShowRequestPermissionRationale(permission)) {
                AppUtil.showDialog(this, R.string.setting_need_notification_desc, result -> {
                    if (result) {
                        resultCallback = callback;
                        permissionLauncher.launch(permission);
                    } else {
                        if (callback != null) callback.onResult(Activity.RESULT_CANCELED, null);
                    }
                });
            } else {
                resultCallback = callback;
                permissionLauncher.launch(permission);
            }
        } else {
            if (callback != null) callback.onResult(Activity.RESULT_OK, null);
        }
    }

    /**
     * 应用列表权限：仅国内 ROM 定义的 com.android.permission.GET_INSTALLED_APPS 可运行时申请。
     * AOSP/EMUI 等没有该权限时返回 CANCELED，由调用方跳厂商权限页或应用详情页。
     */
    public void launcherAppListPermission(ActivityResultCallback callback) {
        if (permissionLauncher == null) {
            if (callback != null) callback.onResult(Activity.RESULT_CANCELED, null);
            return;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            if (callback != null) callback.onResult(Activity.RESULT_OK, null);
            return;
        }
        if (!AppListPermissionHelper.hasQueryAllPackages(this)) {
            AppLog.d("应用列表权限", "QUERY_ALL_PACKAGES 未授予，跳过厂商权限申请");
            if (callback != null) callback.onResult(Activity.RESULT_CANCELED, null);
            return;
        }

        int state = AppListPermissionHelper.getOemPermissionState(this);
        if (state == AppListPermissionHelper.OEM_GRANTED) {
            if (callback != null) callback.onResult(Activity.RESULT_OK, null);
            return;
        }
        if (state == AppListPermissionHelper.OEM_UNDEFINED) {
            AppLog.d("应用列表权限", "当前 ROM 未定义 GET_INSTALLED_APPS，跳过运行时申请");
            if (callback != null) callback.onResult(Activity.RESULT_CANCELED, null);
            return;
        }

        resultCallback = callback;
        try {
            permissionLauncher.launch(AppListPermissionHelper.PERMISSION_GET_INSTALLED_APPS);
        } catch (Exception e) {
            AppLog.e("应用列表权限", "发起厂商权限申请失败", e);
            resultCallback = null;
            if (callback != null) callback.onResult(Activity.RESULT_CANCELED, null);
        }
    }

    public void launcherOpenDocument(ActivityResultCallback callback, String mimeType) {
        if (openDocumentLauncher == null) {
            if (callback != null) callback.onResult(Activity.RESULT_CANCELED, null);
            return;
        }
        resultCallback = callback;
        try {
            openDocumentLauncher.launch(new String[]{mimeType});
        } catch (ActivityNotFoundException e) {
            AppLog.e(e);
        }
    }

    public void launcherCreateDocument(String fileName, ActivityResultCallback callback) {
        if (createDocumentLauncher == null) {
            if (callback != null) callback.onResult(Activity.RESULT_CANCELED, null);
            return;
        }
        resultCallback = callback;
        try {
            createDocumentLauncher.launch(fileName);
        } catch (ActivityNotFoundException e) {
            AppLog.e(e);
        }
    }

    public void launcherPickMedia(ActivityResultCallback callback, ActivityResultContracts.PickVisualMedia.VisualMediaType type) {
        if (pickMediaLauncher == null) {
            if (callback != null) callback.onResult(Activity.RESULT_CANCELED, null);
            return;
        }
        resultCallback = callback;

        try {
            pickMediaLauncher.launch(new PickVisualMediaRequest.Builder()
                    .setMediaType(type)
                    .build());
        } catch (ActivityNotFoundException e) {
            AppLog.e(e);
        }
    }

    public void launcherRingtone(String path, ActivityResultCallback callback) {
        if (intentLauncher == null) {
            if (callback != null) callback.onResult(Activity.RESULT_CANCELED, null);
            return;
        }
        resultCallback = callback;
        Intent intent = new Intent(RingtoneManager.ACTION_RINGTONE_PICKER);
        intent.putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALL);
        if (path != null && !path.isEmpty()) {
            intent.putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(path));
        }
        try {
            intentLauncher.launch(intent);
        } catch (ActivityNotFoundException e) {
            AppLog.e(e);
        }
    }

    public void launcherBluetooth(ActivityResultCallback callback) {
        if (permissionLauncher == null) {
            if (callback != null) callback.onResult(Activity.RESULT_CANCELED, null);
            return;
        }

        String permission;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            permission = Manifest.permission.BLUETOOTH;
        } else {
            permission = Manifest.permission.BLUETOOTH_CONNECT;
        }
        if (checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
            if (callback != null) callback.onResult(Activity.RESULT_OK, null);
        } else if (shouldShowRequestPermissionRationale(permission)) {
            AppUtil.showDialog(this, R.string.permission_setting_bluetooth_desc, result -> {
                if (result) {
                    resultCallback = callback;
                    permissionLauncher.launch(permission);
                } else {
                    if (callback != null) callback.onResult(Activity.RESULT_CANCELED, null);
                }
            });
        } else {
            resultCallback = callback;
            permissionLauncher.launch(permission);
        }
    }

    public void launcherFineLocation(ActivityResultCallback callback) {
        if (permissionLauncher == null) {
            if (callback != null) callback.onResult(Activity.RESULT_CANCELED, null);
            return;
        }

        String permission = Manifest.permission.ACCESS_FINE_LOCATION;
        if (checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
            if (callback != null) callback.onResult(Activity.RESULT_OK, null);
        } else if (shouldShowRequestPermissionRationale(permission)) {
            AppUtil.showDialog(this, R.string.permission_setting_location_desc, result -> {
                if (result) {
                    resultCallback = callback;
                    permissionLauncher.launch(permission);
                } else {
                    if (callback != null) callback.onResult(Activity.RESULT_CANCELED, null);
                }
            });
        } else {
            resultCallback = callback;
            permissionLauncher.launch(permission);
        }
    }

    // 录音权限（C5 语音识别卡）：已授权直接回调 OK；未授权弹系统授权框
    public void launcherRecordAudio(ActivityResultCallback callback) {
        if (permissionLauncher == null) {
            if (callback != null) callback.onResult(Activity.RESULT_CANCELED, null);
            return;
        }
        String permission = Manifest.permission.RECORD_AUDIO;
        if (checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
            if (callback != null) callback.onResult(Activity.RESULT_OK, null);
        } else if (shouldShowRequestPermissionRationale(permission)) {
            AppUtil.showDialog(this, R.string.permission_setting_record_audio_desc, result -> {
                if (result) {
                    resultCallback = callback;
                    permissionLauncher.launch(permission);
                } else {
                    if (callback != null) callback.onResult(Activity.RESULT_CANCELED, null);
                }
            });
        } else {
            resultCallback = callback;
            permissionLauncher.launch(permission);
        }
    }
}
