package top.bogey.touch_tool.utils;

import android.Manifest;
import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.KeyguardManager;
import android.app.SearchManager;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaScannerConnection;
import android.net.DhcpInfo;
import android.net.Uri;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.SparseArray;
import android.view.Display;
import android.view.LayoutInflater;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Toast;

import androidx.annotation.StringRes;
import androidx.core.content.FileProvider;

import com.github.promeg.pinyinhelper.Pinyin;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.lsposed.hiddenapibypass.HiddenApiBypass;

import top.bogey.touch_tool.utils.permission.AppListPermissionHelper;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.databinding.DialogInputTextBinding;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.ui.BaseActivity;
import top.bogey.touch_tool.utils.callback.BooleanResultCallback;
import top.bogey.touch_tool.utils.callback.StringResultCallback;

public class AppUtil {
    public final static String LOG_DIR_NAME = "log";
    public final static String TASK_DIR_NAME = "task";
    public final static String DOCUMENT_DIR_NAME = "document";
    /// 外部存储应用专属目录（/Android/data/<包名>/files/data），供用户自行投放文件
    public final static String EXTERNAL_DIR_NAME = "data";

    // 判断当前环境是否为发布环境
    public static boolean isRelease(Context context) {
        ApplicationInfo info = context.getApplicationInfo();
        return (info.flags & ApplicationInfo.FLAG_DEBUGGABLE) == 0;
    }

    public static void crashTest() {
        throw new RuntimeException("Crash test");
    }

    public static void runOnUiThread(Runnable runnable) {
        if (runnable != null) {
            if (Thread.currentThread() == Looper.getMainLooper().getThread()) {
                runnable.run();
            } else {
                new Handler(Looper.getMainLooper()).post(runnable);
            }
        }
    }

    public static void showDialog(Context context, @StringRes int msg, BooleanResultCallback callback) {
        new MaterialAlertDialogBuilder(context).setTitle(R.string.dialog_title).setMessage(msg).setPositiveButton(R.string.enter, (dialog, which) -> callback.onResult(true)).setNegativeButton(R.string.cancel, (dialog, which) -> callback.onResult(false)).show();
    }

    public static void showDialog(Context context, String msg, BooleanResultCallback callback) {
        new MaterialAlertDialogBuilder(context).setTitle(R.string.dialog_title).setMessage(msg).setPositiveButton(R.string.enter, (dialog, which) -> callback.onResult(true)).setNegativeButton(R.string.cancel, (dialog, which) -> callback.onResult(false)).show();
    }

    public static void showEditDialog(Context context, @StringRes int title, CharSequence defaultValue, StringResultCallback callback) {
        DialogInputTextBinding binding = DialogInputTextBinding.inflate(LayoutInflater.from(context));
        binding.titleEdit.setText(defaultValue);

        new MaterialAlertDialogBuilder(context).setTitle(title).setView(binding.getRoot()).setPositiveButton(R.string.enter, (dialog, which) -> {
            if (binding.titleEdit.getText() == null) {
                callback.onResult(null);
            } else {
                callback.onResult(binding.titleEdit.getText().toString());
            }
        }).setNegativeButton(R.string.cancel, null).show();

        binding.getRoot().postDelayed(() -> {
            binding.titleEdit.requestFocus();
            binding.titleEdit.selectAll();
            InputMethodManager imm = (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
            imm.showSoftInput(binding.titleEdit, 0);
        }, 100);
    }

    // 口令输入：与文本输入一致，但输入框走密码键盘
    public static void showPasswordDialog(Context context, @StringRes int title, StringResultCallback callback) {
        DialogInputTextBinding binding = DialogInputTextBinding.inflate(LayoutInflater.from(context));
        binding.titleEdit.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);

        new MaterialAlertDialogBuilder(context).setTitle(title).setView(binding.getRoot()).setPositiveButton(R.string.enter, (dialog, which) -> {
            if (binding.titleEdit.getText() == null) {
                callback.onResult(null);
            } else {
                callback.onResult(binding.titleEdit.getText().toString());
            }
        }).setNegativeButton(R.string.cancel, null).show();

        binding.getRoot().postDelayed(() -> {
            binding.titleEdit.requestFocus();
            InputMethodManager imm = (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
            imm.showSoftInput(binding.titleEdit, 0);
        }, 100);
    }

    public static void gotoAppDetailView(Context context) {
        gotoAppDetailView(context, context.getPackageName());
    }

    // 打开任意包的应用详情页；系统没有该页面时返回 false，由调用方提示
    public static boolean gotoAppDetailView(Context context, String packageName) {
        if (packageName == null || packageName.isEmpty()) return false;
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            intent.setData(Uri.parse("package:" + packageName));
            context.startActivity(intent);
            return true;
        } catch (Exception e) {
            AppLog.e(e);
            return false;
        }
    }

    // 应用列表权限没有 AOSP 统一页面：MIUI/HyperOS 有「获取应用列表」权限页（APP_PERM_EDITOR），
    // 其它机型没有经过验证的厂商入口，统一退回应用详情页，避免硬编码未知组件。
    public static void gotoAppListPermission(Activity activity) {
        if (AppListPermissionHelper.isMiui(activity)
                && AppListPermissionHelper.openMiuiPermissionEditor(activity)) {
            return;
        }
        AppLog.d("应用列表权限", "非 MIUI 或厂商权限页不可用，退回应用详情页");
        gotoAppDetailView(activity);
    }

    public static void gotoIgnoreBattery(Context context) {
        try {
            @SuppressLint("BatteryLife") Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            intent.setData(Uri.parse("package:" + context.getPackageName()));
            context.startActivity(intent);
        } catch (Exception e) {
            AppLog.e(e);
        }
    }

    public static boolean isIgnoredBattery(Context context) {
        PowerManager powerManager = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        return powerManager.isIgnoringBatteryOptimizations(context.getPackageName());
    }

    public static TaskInfoSummary.PhoneState getPhoneState(Context context) {
        PowerManager powerManager = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        boolean screenOn = powerManager.isInteractive();
        if (screenOn) {
            KeyguardManager keyguardManager = (KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
            boolean locked = keyguardManager.isKeyguardLocked();
            if (locked) return TaskInfoSummary.PhoneState.LOCKED;
            else return TaskInfoSummary.PhoneState.ON;
        }
        return TaskInfoSummary.PhoneState.OFF;
    }

    public static TaskInfoSummary.WifiInfo getWifiInfo(Context context) {
        String wifiName, gatewayIp = "", ip = "";
        WifiManager wifiManager = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
        if (wifiManager == null) return null;

        WifiInfo wifiInfo = wifiManager.getConnectionInfo();
        if (wifiInfo == null) return null;

        DhcpInfo dhcpInfo = wifiManager.getDhcpInfo();
        if (dhcpInfo == null) return null;

        wifiName = wifiInfo.getSSID();

        int gateway = dhcpInfo.gateway;
        byte[] bytes = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(gateway).array();

        try {
            InetAddress address = InetAddress.getByAddress(bytes);
            gatewayIp = address.getHostAddress();
        } catch (UnknownHostException e) {
            AppLog.e(e);
        }

        int ipAddress = wifiInfo.getIpAddress();
        bytes = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(ipAddress).array();

        try {
            InetAddress address = InetAddress.getByAddress(bytes);
            ip = address.getHostAddress();
        } catch (UnknownHostException e) {
            AppLog.e(e);
        }
        return new TaskInfoSummary.WifiInfo(wifiName, gatewayIp, ip);
    }

    // 系统返回的 SSID 通常带双引号，比较和填写时统一去掉首尾引号
    public static String normalizeSsid(String ssid) {
        if (ssid == null) return "";
        String value = ssid.trim();
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            value = value.substring(1, value.length() - 1);
        }
        return value;
    }

    public static void wakePhone(Context context) {
        PowerManager powerManager = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        PowerManager.WakeLock wakeLock = powerManager.newWakeLock(PowerManager.FULL_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP, context.getPackageName());
        wakeLock.acquire(1000);
        wakeLock.release();
    }

    public static void gotoScheme(Context context, String scheme) {
        try {
            Intent intent = Intent.parseUri(scheme, 0);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(context, intent, null);
        } catch (Exception e) {
            AppLog.e(e);
        }
    }

    public static void startActivity(Context context, Intent intent, Bundle options) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED) {
            ComponentName component = intent.getComponent();
            if (component != null && !component.getClassName().isEmpty()) {
                ActivityInfo activityInfo = TaskInfoSummary.getInstance().getActivityInfo(component.getPackageName(), component.getClassName());
                if (activityInfo != null && !activityInfo.exported) {

                    String currAssistant = Settings.Secure.getString(context.getContentResolver(), "assistant");
                    String assistant = component.flattenToString();

                    try {
                        Settings.Secure.putString(context.getContentResolver(), "assistant", assistant);
                        SearchManager manager = (SearchManager) context.getSystemService(Context.SEARCH_SERVICE);
                        if (manager != null) {
                            HiddenApiBypass.invoke(SearchManager.class, manager, "launchAssist", intent.getExtras());
                        }
                        Thread.sleep(100);
                        Settings.Secure.putString(context.getContentResolver(), "assistant", currAssistant);
                    } catch (Exception ignored) {
                        Settings.Secure.putString(context.getContentResolver(), "assistant", currAssistant);
                    }
                    return;
                }
            }
        }
        try {
            context.startActivity(intent, options);
        } catch (Exception e) {
            AppLog.e(e);
        }
    }

    public static void gotoUrl(Context context, String url) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setData(Uri.parse(url));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
        } catch (Exception e) {
            AppLog.e(e);
        }
    }

    // 是否拥有「所有文件访问权限」
    public static boolean hasAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return Environment.isExternalStorageManager();
        return true;
    }

    // 跳系统设置申请「所有文件访问权限」
    public static void requestAllFilesAccess(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                intent.setData(Uri.parse("package:" + context.getPackageName()));
                context.startActivity(intent);
                return;
            } catch (Exception ignored) {
            }
            try {
                context.startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            } catch (Exception ignored) {
            }
        }
    }
    public static void copyToClipboard(Context context, String text) {
        AppUtil.copyToClipboard(context, text, true);
    }

    public static void copyToClipboard(Context context, String text, boolean showToast) {
        if (text == null) return;
        ClipboardManager clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        ClipData clip = ClipData.newPlainText(text, text);
        clipboard.setPrimaryClip(clip);
        if (showToast) Toast.makeText(context, R.string.copy_tips, Toast.LENGTH_SHORT).show();
    }

    public static void copyToClipboard(Context context, Bitmap image, boolean showToast) {
        if (image == null) return;

        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        image.compress(Bitmap.CompressFormat.JPEG, 100, outputStream);
        Uri uri = writeCacheFile(context, DOCUMENT_DIR_NAME, "Picture_" + formatDateTime(context, System.currentTimeMillis(), false, true) + ".jpg", outputStream.toByteArray());
        if (uri == null) return;

        ClipboardManager clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        ClipData clip = ClipData.newUri(context.getContentResolver(), "Image", uri);
        clipboard.setPrimaryClip(clip);
        if (showToast) Toast.makeText(context, R.string.copy_tips, Toast.LENGTH_SHORT).show();
    }

    public static Object readFromClipboard(Context context) {
        Object result = null;
        ClipboardManager clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard.hasPrimaryClip()) {
            ClipData clip = clipboard.getPrimaryClip();
            if (clip != null && clip.getItemCount() > 0) {
                ClipDescription description = clip.getDescription();
                ClipData.Item item = clip.getItemAt(0);
                if (description.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) || description.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML)) {
                    CharSequence text = item.getText();
                    if (text != null) result = text.toString();
                } else {
                    Uri uri = item.getUri();
                    if (uri != null) {
                        ContentResolver resolver = context.getContentResolver();
                        String type = resolver.getType(uri);
                        if (type != null && type.startsWith("image")) {
                            byte[] bytes = readFile(context, uri);
                            result = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                        }
                    }
                }
            }
        }
        return result;
    }

    public static boolean isAccessibilityServiceEnabled(Context context) {
        AccessibilityManager manager = (AccessibilityManager) context.getSystemService(Context.ACCESSIBILITY_SERVICE);
        String component = top.bogey.touch_tool.service.A11yServiceController.selfComponent(context);
        for (AccessibilityServiceInfo info : manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
            if (component.equals(info.getId())) {
                return true;
            }
        }
        return false;
    }

    public static <T> void chineseSort(List<T> list, Function<T, String> function) {
        Collator collator = Collator.getInstance(Locale.CHINA);
        list.sort((o1, o2) -> collator.compare(function.apply(o1), function.apply(o2)));
    }

    public static Pattern getPattern(String pattern) {
        try {
            return Pattern.compile(pattern);
        } catch (Exception e) {
            return null;
        }
    }

    public static String formatRegex(String value) {
        if (value == null) return null;
        final String[] metaCharacters = {"\\", "^", "$", "{", "}", "[", "]", "(", ")", ".", "*", "+", "?", "|", "/"};

        // 逐个转义特殊字符
        for (String metaCharacter : metaCharacters) {
            if (value.contains(metaCharacter)) {
                value = value.replace(metaCharacter, "\\" + metaCharacter);
            }
        }
        return value;
    }

    public static boolean isStringContains(String str, String value) {
        Pattern pattern = getPattern(value.toLowerCase());
        if (pattern == null) {
            return str.toLowerCase().contains(value);
        } else {
            Matcher matcher = pattern.matcher(str.toLowerCase());
            return matcher.find();
        }
    }

    public static boolean isStringContainsWithPinyin(String str, String value) {
        if (isStringContains(str, value)) return true;
        return isPinyinContains(str, value);
    }

    public static boolean isPinyinContains(String str, String value) {
        String pinyin = Pinyin.toPinyin(str, ",");
        if (pinyin == null || pinyin.isEmpty()) return false;
        pinyin = pinyin.toLowerCase();
        value = value.toLowerCase();
        if (isStringContains(pinyin, value)) return true;
        StringBuilder builder = new StringBuilder();
        for (String s : pinyin.split(",")) {
            if (s == null || s.isEmpty()) continue;
            builder.append(s.charAt(0));
        }
        return isStringContains(builder.toString(), value);
    }

    public static String formatDate(Context context, long time, boolean ignoreYear) {
        Calendar current = Calendar.getInstance();
        current.setTimeInMillis(time);
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(System.currentTimeMillis());
        StringBuilder builder = new StringBuilder();
        if (current.get(Calendar.YEAR) != calendar.get(Calendar.YEAR) || !ignoreYear) builder.append(context.getString(R.string.year, current.get(Calendar.YEAR)));
        builder.append(context.getString(R.string.month, current.get(Calendar.MONTH) + 1));
        builder.append(context.getString(R.string.day, current.get(Calendar.DAY_OF_MONTH)));
        return builder.toString();
    }

    public static String formatTime(Context context, long time, boolean ignoreMillisecond) {
        Calendar current = Calendar.getInstance();
        current.setTimeInMillis(time);
        StringBuilder builder = new StringBuilder();
        builder.append(context.getString(R.string.hour, current.get(Calendar.HOUR_OF_DAY)));
        builder.append(context.getString(R.string.minute, current.get(Calendar.MINUTE)));
        builder.append(context.getString(R.string.second, current.get(Calendar.SECOND)));
        if (!ignoreMillisecond) builder.append(context.getString(R.string.millisecond, current.get(Calendar.MILLISECOND)));
        return builder.toString();
    }

    public static String formatDateTime(Context context, long time, boolean ignoreYear, boolean ignoreMillisecond) {
        return formatDate(context, time, ignoreYear) + " " + formatTime(context, time, ignoreMillisecond);
    }

    public static String formatDuration(Context context, long duration) {
        long hour = duration / 3600000;
        long minute = (duration % 3600000) / 60000;

        StringBuilder builder = new StringBuilder();
        if (hour > 0) builder.append(context.getString(R.string.hours, hour));
        if (minute > 0) builder.append(context.getString(R.string.minutes, minute));
        return builder.toString();
    }

    public static long mergeDateTime(long date, long time) {
        Calendar timeCalendar = Calendar.getInstance();
        timeCalendar.setTimeInMillis(time);
        Calendar dateCalendar = Calendar.getInstance();
        dateCalendar.setTimeInMillis(date);
        Calendar calendar = Calendar.getInstance();
        calendar.set(dateCalendar.get(Calendar.YEAR), dateCalendar.get(Calendar.MONTH), dateCalendar.get(Calendar.DATE), timeCalendar.get(Calendar.HOUR_OF_DAY), timeCalendar.get(Calendar.MINUTE), 0);
        calendar.set(Calendar.MILLISECOND, 0);
        return calendar.getTimeInMillis();
    }

    public static long getFileSize(File file) {
        if (file == null || !file.exists()) return 0;
        if (file.isFile()) return file.length();
        long size = 0;
        File[] files = file.listFiles();
        if (files != null) {
            for (File f : files) {
                size += getFileSize(f);
            }
        }
        return size;
    }

    @SuppressLint("DefaultLocale")
    public static String getFileSizeString(File file) {
        long size = getFileSize(file);
        double kb = size / 1024.0;
        if (kb < 1024) return String.format("%.1fKB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024) return String.format("%.1fMB", mb);
        return String.format("%.1fGB", mb / 1024.0);
    }

    @SuppressLint("DefaultLocale")
    public static String getCacheDirsSizeString(Context context) {
        String[] dirs = new String[]{LOG_DIR_NAME, TASK_DIR_NAME, DOCUMENT_DIR_NAME};
        long size = 0;
        for (String dir : dirs) {
            size += getFileSize(new File(context.getCacheDir(), dir));
        }
        double kb = size / 1024.0;
        if (kb < 1024) return String.format("%.1fKB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024) return String.format("%.1fMB", mb);
        return String.format("%.1fGB", mb / 1024.0);
    }

    public static boolean deleteFile(File file) {
        if (file == null || !file.exists()) return false;
        if (file.isFile()) return file.delete();
        File[] files = file.listFiles();
        if (files != null) {
            for (File f : files) {
                if (!deleteFile(f)) return false;
            }
        }
        return file.delete();
    }

    public static byte[] readFile(Context context, Uri uri) {
        try (InputStream inputStream = context.getContentResolver().openInputStream(uri)) {
            if (inputStream == null) return new byte[0];
            ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
            byte[] buffer = new byte[1024];
            int length;
            while ((length = inputStream.read(buffer)) != -1) {
                outputStream.write(buffer, 0, length);
            }
            byte[] byteArray = outputStream.toByteArray();
            outputStream.close();
            return byteArray;
        } catch (IOException e) {
            return new byte[0];
        }
    }

    public static File writeFile(String path, InputStream inputStream) {
        File file = new File(path);
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            if (!parent.mkdirs()) return null;
        }

        try (OutputStream outputStream = new FileOutputStream(file)) {
            byte[] content = new byte[4096];
            int length;
            while ((length = inputStream.read(content)) != -1) {
                outputStream.write(content, 0, length);
            }
            outputStream.flush();
        } catch (IOException e) {
            return null;
        }
        return file;
    }

    public static Uri writeCacheFile(Context context, String parent, String fileName, byte[] content) {
        File fileParent = context.getCacheDir();
        if (parent != null) fileParent = new File(fileParent, parent);

        File file = new File(fileParent, fileName);
        file = writeFile(file.getAbsolutePath(), new ByteArrayInputStream(content));

        if (file != null) {
            return FileProvider.getUriForFile(context, context.getPackageName() + ".file_provider", file);
        }
        return null;
    }

    public static Uri writeFilesFile(Context context, String parent, String fileName, byte[] content) {
        File fileParent = context.getFilesDir();
        if (parent != null) fileParent = new File(fileParent, parent);

        File file = new File(fileParent, fileName);
        file = writeFile(file.getAbsolutePath(), new ByteArrayInputStream(content));

        if (file != null) {
            return FileProvider.getUriForFile(context, context.getPackageName() + ".file_provider", file);
        }
        return null;
    }

    /// 获取外部存储的应用专属目录，不存在则创建
    /// 返回 /storage/emulated/0/Android/data/<包名>/files/data，应用启动时调用
    public static void initExternalDir(Context context) {
        File dir = context.getExternalFilesDir(EXTERNAL_DIR_NAME);
        // 外部存储未挂载或不可用时退回内部存储，保证返回的路径一定可读写
        if (dir == null) dir = new File(context.getFilesDir(), EXTERNAL_DIR_NAME);
        if (!dir.exists()) dir.mkdirs();
    }

    public static Uri writeDownloadFile(Context context, String parent, String fileName, byte[] content) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues contentValues = new ContentValues();
            contentValues.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
            contentValues.put(MediaStore.Images.Media.MIME_TYPE, "*/*");
            if (parent != null) {
                contentValues.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + File.separator + parent);
            } else {
                contentValues.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
            }

            try {
                Uri uri = context.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, contentValues);
                if (uri == null) return null;

                try (OutputStream outputStream = context.getContentResolver().openOutputStream(uri)) {
                    if (outputStream == null) return null;
                    outputStream.write(content);
                    outputStream.flush();
                }
                return uri;
            } catch (IOException ignored) {
            }
        } else {
            File fileParent = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            if (parent != null) fileParent = new File(fileParent, parent);

            File file = new File(fileParent, fileName);
            file = writeFile(file.getAbsolutePath(), new ByteArrayInputStream(content));

            if (file != null) {
                return FileProvider.getUriForFile(context, context.getPackageName() + ".file_provider", file);
            }
        }
        return null;
    }

    public static void exportFile(BaseActivity activity, String fileName, byte[] content) {
        exportFile(activity, fileName, content, null);
    }

    public static void exportFile(BaseActivity activity, String fileName, byte[] content, BooleanResultCallback callback) {
        activity.launcherCreateDocument(fileName, (code, intent) -> {
            if (code == Activity.RESULT_OK) {
                Uri uri = intent.getData();
                if (uri == null) return;
                try (OutputStream outputStream = activity.getContentResolver().openOutputStream(uri)) {
                    if (outputStream == null) return;
                    outputStream.write(content);
                    outputStream.flush();
                } catch (IOException ignored) {
                }
                if (callback != null) callback.onResult(true);
            } else {
                if (callback != null) callback.onResult(false);
            }
        });
    }

    public static Uri writePictureImage(Context context, Bitmap image) {
        String fileName = "Picture_" + formatDateTime(context, System.currentTimeMillis(), false, true);
        return writePictureImage(context, MainApplication.appName, fileName, image);
    }

    public static Uri writePictureImage(Context context, String parent, String fileName, Bitmap image) {
        if (image == null) return null;

        int index = fileName.lastIndexOf(".");
        if (index > 0) fileName = fileName.substring(0, index);
        fileName = fileName + ".jpg";

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues contentValues = new ContentValues();
            contentValues.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
            contentValues.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            if (parent != null) {
                contentValues.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + File.separator + parent);
            } else {
                contentValues.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES);
            }

            try {
                Uri uri = context.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues);
                if (uri == null) return null;

                try (OutputStream outputStream = context.getContentResolver().openOutputStream(uri)) {
                    if (outputStream == null) return null;
                    image.compress(Bitmap.CompressFormat.JPEG, 100, outputStream);
                }
                return uri;
            } catch (IOException ignored) {
            }
        } else {
            File fileParent = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES);
            if (parent != null) fileParent = new File(fileParent, parent);
            if (!fileParent.exists() && !fileParent.mkdirs()) return null;

            File file = new File(fileParent, fileName);
            try (OutputStream outputStream = new FileOutputStream(file)) {
                image.compress(Bitmap.CompressFormat.JPEG, 100, outputStream);
                MediaScannerConnection.scanFile(context, new String[]{file.getAbsolutePath()}, new String[]{"image/jpeg"}, null);
            } catch (IOException ignored) {
            }
            return FileProvider.getUriForFile(context, context.getPackageName() + ".file_provider", file);
        }
        return null;
    }

    public static void shareImage(Context context, Bitmap image) {
        if (image == null) return;
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.setType("image/jpeg");

        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        image.compress(Bitmap.CompressFormat.JPEG, 100, outputStream);
        Uri uri = writeCacheFile(context, DOCUMENT_DIR_NAME, "Picture_" + formatDateTime(context, System.currentTimeMillis(), false, true) + ".jpg", outputStream.toByteArray());

        if (uri != null) {
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.putExtra(Intent.EXTRA_STREAM, uri);
            // 统一走 createChooser 才会拉起系统分享面板；flag 要加在 chooser 上，里层 intent 的不会带过去
            Intent chooser = Intent.createChooser(intent, null);
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(chooser);
        }
    }

    // 直接把已经生成的图片文件存进相册，避免再解码成 Bitmap 占内存
    public static Uri writePictureFile(Context context, String parent, String fileName, File source) {
        if (source == null || !source.exists()) return null;

        int index = fileName.lastIndexOf(".");
        if (index > 0) fileName = fileName.substring(0, index);
        fileName = fileName + ".png";

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues contentValues = new ContentValues();
            contentValues.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
            contentValues.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
            contentValues.put(MediaStore.Images.Media.RELATIVE_PATH, parent == null
                    ? Environment.DIRECTORY_PICTURES
                    : Environment.DIRECTORY_PICTURES + File.separator + parent);

            try {
                Uri uri = context.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues);
                if (uri == null) return null;
                try (OutputStream outputStream = context.getContentResolver().openOutputStream(uri);
                     InputStream inputStream = new FileInputStream(source)) {
                    if (outputStream == null) return null;
                    copyStream(inputStream, outputStream);
                }
                return uri;
            } catch (IOException ignored) {
                return null;
            }
        }

        File fileParent = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES);
        if (parent != null) fileParent = new File(fileParent, parent);
        if (!fileParent.exists() && !fileParent.mkdirs()) return null;

        File target = new File(fileParent, fileName);
        try (InputStream inputStream = new FileInputStream(source);
             OutputStream outputStream = new FileOutputStream(target)) {
            copyStream(inputStream, outputStream);
            MediaScannerConnection.scanFile(context, new String[]{target.getAbsolutePath()}, new String[]{"image/png"}, null);
        } catch (IOException ignored) {
            return null;
        }
        return FileProvider.getUriForFile(context, context.getPackageName() + ".file_provider", target);
    }

    // 分享已经生成好的图片文件，走系统分享面板
    public static void shareImageFile(Context context, File source) {
        if (source == null || !source.exists()) return;

        Uri uri = FileProvider.getUriForFile(context, context.getPackageName() + ".file_provider", source);
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.setType("image/png");
        intent.putExtra(Intent.EXTRA_STREAM, uri);

        Intent chooser = Intent.createChooser(intent, null);
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(chooser);
    }

    private static void copyStream(InputStream inputStream, OutputStream outputStream) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        int count;
        while ((count = inputStream.read(buffer)) > 0) {
            outputStream.write(buffer, 0, count);
        }
    }

    public static void shareText(Context context, String text) {
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.setType("text/plain");

        Uri uri = writeCacheFile(context, DOCUMENT_DIR_NAME, "Text_" + formatDateTime(context, System.currentTimeMillis(), false, true) + ".txt", text.getBytes());
        if (uri != null) {
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.putExtra(Intent.EXTRA_STREAM, uri);
            // 统一走 createChooser 才会拉起系统分享面板；flag 要加在 chooser 上，里层 intent 的不会带过去
            Intent chooser = Intent.createChooser(intent, null);
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(chooser);
        }
    }

    public static List<AccessibilityNodeInfo> getWindows(AccessibilityService service) {
        return getWindows(service, Display.DEFAULT_DISPLAY);
    }

    // 按屏取窗口根节点：Android 11+ 用 getWindowsOnAllDisplays 读副屏窗口，低版本只支持主屏
    public static List<AccessibilityNodeInfo> getWindows(AccessibilityService service, int displayId) {
        List<AccessibilityNodeInfo> windows = new ArrayList<>();
        for (AccessibilityWindowInfo window : getWindowInfos(service, displayId)) {
            if (window == null) continue;
            if (window.getType() == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) continue;
            AccessibilityNodeInfo root = window.getRoot();
            if (root == null) continue;
            if (root.getChildCount() == 0) continue;
            windows.add(root);
        }
        return windows;
    }

    // 指定屏的原始窗口列表（含无障碍浮层），供按屏取激活窗口使用
    public static List<AccessibilityWindowInfo> getWindowInfos(AccessibilityService service, int displayId) {
        if (service == null) return Collections.emptyList();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            SparseArray<List<AccessibilityWindowInfo>> all = service.getWindowsOnAllDisplays();
            if (all == null) return Collections.emptyList();
            List<AccessibilityWindowInfo> list = all.get(displayId);
            return list == null ? Collections.emptyList() : list;
        }
        if (displayId != Display.DEFAULT_DISPLAY) return Collections.emptyList();
        List<AccessibilityWindowInfo> windows = service.getWindows();
        return windows == null ? Collections.emptyList() : windows;
    }

    // 指定屏的「活动窗口」根节点：getRootInActiveWindow 只返回主屏，副屏要从该屏窗口里挑
    public static AccessibilityNodeInfo getActiveWindow(AccessibilityService service, int displayId) {
        if (service == null) return null;
        if (displayId == Display.DEFAULT_DISPLAY) return service.getRootInActiveWindow();
        AccessibilityNodeInfo fallback = null;
        for (AccessibilityWindowInfo window : getWindowInfos(service, displayId)) {
            if (window == null) continue;
            if (window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
            AccessibilityNodeInfo root = window.getRoot();
            if (root == null) continue;
            if (window.isActive()) return root;
            // 没有激活窗口时取该屏最上层的 App 窗口兜底
            fallback = root;
        }
        return fallback;
    }
    // 通过安全设置重绑无障碍服务：先摘掉自己再写回，可让系统重新拉起服务
    public static boolean canWriteSecureSettings(Context context) {
        return context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    // 强制重启无障碍绑定：由自愈控制器按可用通道写启用列表并等重绑
    public static boolean restartAccessibilityService(Context context) {
        return top.bogey.touch_tool.service.A11yServiceController.restart(context);
    }

    // 前台恢复用：只登记后台重启，不阻塞主线程（onResume 里不能等解绑/重绑）
    public static void scheduleAccessibilityRestart(Context context) {
        top.bogey.touch_tool.service.A11yServiceController.scheduleRestart(context);
    }
}