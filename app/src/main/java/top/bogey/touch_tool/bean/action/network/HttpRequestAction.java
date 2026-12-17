package top.bogey.touch_tool.bean.action.network;

import com.google.gson.JsonObject;

import java.io.File;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionCheckResult;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.parent.SyncAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleLineString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.HttpUtil;
import top.bogey.touch_tool.utils.ThreadUtil;

public class HttpRequestAction extends ExecuteAction implements SyncAction {
    // 大响应自动落盘阈值（G1）：未填保存路径且响应超过 1MB 时自动写缓存目录，避免整块进内存
    private final static long AUTO_SAVE_THRESHOLD = 1024 * 1024;

    private final transient Pin methodPin = new Pin(new PinSingleSelect(R.array.http_method), R.string.http_request_action_method);
    private final transient Pin urlPin = new Pin(new PinSingleLineString(), R.string.http_request_action_url);
    private final transient Pin bodyPin = new Pin(new PinString(), R.string.http_request_action_body);
    private final transient Pin headerPin = new Pin(new PinMap(new PinString(), new PinString()), R.string.http_request_action_header);
    private final transient Pin timeoutPin = new Pin(new PinInteger(30), R.string.http_request_action_timeout);
    private final transient Pin statusCodePin = new Pin(new PinInteger(), R.string.http_request_action_status_code, true);
    private final transient Pin respHeaderPin = new Pin(new PinMap(new PinString(), new PinString()), R.string.http_request_action_resp_header, true);
    private final transient Pin respBodyPin = new Pin(new PinString(), R.string.http_request_action_resp_body, true);
    private final transient Pin ignoreSslPin = new Pin(new PinBoolean(false), R.string.http_request_action_ignore_ssl, false, false, true);
    private final transient Pin followRedirectPin = new Pin(new PinBoolean(true), R.string.http_request_action_follow_redirect, false, false, true);
    // 文件上传：表单字段名 → 文件路径；保存响应：目标文件路径（留空表示按文本读出）
    private final transient Pin filesPin = new Pin(new PinMap(new PinString(), new PinString()), R.string.http_request_action_files, false, false, true);
    private final transient Pin savePathPin = new Pin(new PinString(), R.string.http_request_action_save_path, false, false, true);
    private final transient Pin savedFilePin = new Pin(new PinString(), R.string.http_request_action_saved_file, true);

    public HttpRequestAction() {
        super(ActionType.HTTP_REQUEST);
        addPins(methodPin, urlPin, bodyPin, headerPin, timeoutPin, statusCodePin, respHeaderPin, respBodyPin, ignoreSslPin, followRedirectPin, filesPin, savePathPin, savedFilePin);
    }

    public HttpRequestAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(methodPin, urlPin, bodyPin, headerPin, timeoutPin, statusCodePin, respHeaderPin, respBodyPin, ignoreSslPin, followRedirectPin, filesPin, savePathPin, savedFilePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        PinSingleSelect method = getPinValue(runnable, methodPin);
        PinString url = getPinValue(runnable, urlPin);
        PinString body = getPinValue(runnable, bodyPin);
        PinInteger timeout = getPinValue(runnable, timeoutPin);
        PinBoolean ignoreSsl = getPinValue(runnable, ignoreSslPin);
        PinBoolean followRedirect = getPinValue(runnable, followRedirectPin);

        // 请求头按 key/value 逐项取出
        Map<String, String> headers = new HashMap<>();
        PinMap headerMap = getPinValue(runnable, headerPin);
        for (Map.Entry<PinObject, PinObject> entry : headerMap.entrySet()) {
            headers.put(entry.getKey().toString(), entry.getValue().toString());
        }

        // 文件上传：字段名 → 文件，文件不存在时记日志并跳过该项
        Map<String, HttpUtil.FilePart> files = new LinkedHashMap<>();
        PinMap fileMap = getPinValue(runnable, filesPin);
        for (Map.Entry<PinObject, PinObject> entry : fileMap.entrySet()) {
            String field = entry.getKey().toString();
            String path = entry.getValue().toString();
            if (field.isEmpty() || path == null || path.isEmpty()) continue;
            File file = new File(path);
            if (!file.exists() || !file.isFile()) {
                runnable.addLog(MainApplication.getInstance().getString(R.string.http_request_action_error, "文件不存在：" + path));
                continue;
            }
            files.put(field, new HttpUtil.FilePart(file));
        }

        PinString savePathValue = getPinValue(runnable, savePathPin);
        String savePath = savePathValue.getValue();
        savedFilePin.getValue(PinString.class).setValue("");

        // 请求地址为空时记录错误并继续
        if (url.getValue() == null || url.getValue().isEmpty()) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.http_request_action_error, "请求地址为空"));
            executeNext(runnable, outPin);
            return;
        }

        boolean toFile = savePath != null && !savePath.isEmpty();
        // 未填保存路径时给自动落盘准备目标文件（响应超阈值才真正写入，小响应仍走文本）
        File autoSaveFile = null;
        if (!toFile) {
            File cacheDir = new File(MainApplication.getInstance().getCacheDir(), AppUtil.DOCUMENT_DIR_NAME);
            if (!cacheDir.exists()) cacheDir.mkdirs();
            autoSaveFile = new File(cacheDir, "http_download_" + System.currentTimeMillis());
        }
        File finalAutoSaveFile = autoSaveFile;
        AtomicReference<HttpUtil.HttpResponse> resultRef = new AtomicReference<>();
        AtomicBoolean pause = new AtomicBoolean(true);
        // 后台线程执行请求，避免阻塞任务线程
        ThreadUtil.execute(() -> {
            if (toFile) {
                // 响应体直接落盘，大文件不进内存
                resultRef.set(HttpUtil.downloadToFile(method.getValue(), url.getValue(), body.getValue(), headers, timeout.intValue(), ignoreSsl.getValue(), followRedirect.getValue(), new File(savePath)));
            } else {
                // G1：小响应走文本，超过 1MB 自动流式落盘到缓存目录
                resultRef.set(HttpUtil.requestWithAutoSave(method.getValue(), url.getValue(), body.getValue(), headers, timeout.intValue(), ignoreSsl.getValue(), followRedirect.getValue(), files, AUTO_SAVE_THRESHOLD, finalAutoSaveFile));
            }
            pause.set(false);
            runnable.resume();
        });
        if (pause.get()) runnable.await();

        // 回到任务线程后再写结果针脚
        HttpUtil.HttpResponse response = resultRef.get();
        if (response == null) {
            statusCodePin.getValue(PinInteger.class).setValue(0);
            runnable.addLog(MainApplication.getInstance().getString(R.string.http_request_action_error, "请求结果为空"));
            executeNext(runnable, outPin);
            return;
        }

        statusCodePin.getValue(PinInteger.class).setValue(response.code);
        PinMap respHeader = respHeaderPin.getValue(PinMap.class);
        respHeader.clear();
        response.headers.forEach((k, v) -> respHeader.put(new PinString(k), new PinString(v)));
        respBodyPin.getValue(PinString.class).setValue(response.body);
        if (toFile && response.error == null) {
            savedFilePin.getValue(PinString.class).setValue(savePath);
        } else if (response.savedFilePath != null) {
            // G1：自动落盘时同样输出「已保存文件」，响应体为「已保存到 …（N 字节）」摘要
            savedFilePin.getValue(PinString.class).setValue(response.savedFilePath);
        }

        // 有异常时记录错误信息，成功时记录状态码
        if (response.error != null && !response.error.isEmpty()) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.http_request_action_error, response.error));
        } else {
            runnable.addLog("HTTP " + response.code);
        }

        executeNext(runnable, outPin);
    }

    @Override
    public void check(ActionCheckResult result, Task task) {
        super.check(result, task);
        // 设计期就提示配置的上传文件是否还在，免得运行期静默跳过
        PinMap fileMap = filesPin.getValue(PinMap.class);
        for (Map.Entry<PinObject, PinObject> entry : fileMap.entrySet()) {
            String path = entry.getValue().toString();
            if (path == null || path.isEmpty()) continue;
            if (!new File(path).exists()) {
                result.addResult(ActionCheckResult.ResultType.ERROR, R.string.http_request_action_file_missing);
                return;
            }
        }
    }

    @Override
    public void sync(Task context) {
        // 暂无需要同步的配置项
    }
}
