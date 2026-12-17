package top.bogey.touch_tool.bean.action.system;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.ui.BaseActivity;
import top.bogey.touch_tool.utils.callback.ActivityResultCallback;

// 语音识别卡（C5）：平台 SpeechRecognizer 主线程创建，任务线程带超时等待；
// 未授权先走运行时权限弹窗，超时/停止即取消并注销，失败走「未达成」；不引 vosk
public class SpeechRecognizeAction extends ExecuteAction {
    // 语言选项序号 → EXTRA_LANGUAGE 值；0=跟随系统
    private final static String[] LANGUAGE_VALUES = {null, "zh-CN", "en-US"};

    private final transient Pin languagePin = new NotLinkAblePin(new PinSingleSelect(R.array.speech_language), R.string.speech_action_language);
    private final transient Pin timeoutPin = new Pin(new PinInteger(10), R.string.speech_action_timeout, false, false, true);
    private final transient Pin maxResultsPin = new Pin(new PinInteger(1), R.string.speech_action_max_results, false, false, true);
    private final transient Pin textPin = new Pin(new PinString(), R.string.speech_action_text, true);
    private final transient Pin finalPin = new Pin(new PinBoolean(), R.string.speech_action_final, true);
    private final transient Pin errorCodePin = new Pin(new PinInteger(), R.string.speech_action_error_code, true);
    private final transient Pin elsePin = new Pin(new PinExecute(), R.string.node_touch_action_else, true);

    public SpeechRecognizeAction() {
        super(ActionType.SPEECH_RECOGNIZE);
        addPins(languagePin, timeoutPin, maxResultsPin, textPin, finalPin, errorCodePin, elsePin);
    }

    public SpeechRecognizeAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(languagePin, timeoutPin, maxResultsPin, textPin, finalPin, errorCodePin, elsePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        // 未授权先请求录音权限（主线程弹窗），拒绝或拿不到界面走「未达成」
        if (MainApplication.getInstance().checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            if (!requestRecordAudio(runnable)) {
                textPin.getValue(PinString.class).setValue("");
                errorCodePin.getValue(PinInteger.class).setValue(ERROR_PERMISSION);
                runnable.addLog(MainApplication.getInstance().getString(R.string.speech_action_error, "未授予录音权限"));
                executeNext(runnable, elsePin);
                return;
            }
        }

        PinSingleSelect language = languagePin.getValue();
        PinInteger timeout = getPinValue(runnable, timeoutPin);
        PinInteger maxResults = getPinValue(runnable, maxResultsPin);
        int languageIndex = language.getIndex();
        int timeoutSeconds = Math.max(timeout.intValue(), 1);
        int results = Math.max(Math.min(maxResults.intValue(), 10), 1);

        AtomicReference<String> textRef = new AtomicReference<>("");
        AtomicBoolean finalRef = new AtomicBoolean(false);
        AtomicInteger errorRef = new AtomicInteger(0);
        AtomicBoolean done = new AtomicBoolean(false);
        AtomicReference<SpeechRecognizer> recognizerRef = new AtomicReference<>();

        // SpeechRecognizer 必须在主线程创建
        new Handler(Looper.getMainLooper()).post(() -> {
            SpeechRecognizer recognizer = SpeechRecognizer.createSpeechRecognizer(MainApplication.getInstance());
            recognizerRef.set(recognizer);
            recognizer.setRecognitionListener(new RecognitionListener() {
                @Override
                public void onReadyForSpeech(Bundle params) {
                }

                @Override
                public void onBeginningOfSpeech() {
                }

                @Override
                public void onRmsChanged(float rmsdB) {
                }

                @Override
                public void onBufferReceived(byte[] buffer) {
                }

                @Override
                public void onEndOfSpeech() {
                }

                @Override
                public void onError(int error) {
                    errorRef.set(error);
                    done.set(true);
                }

                @Override
                public void onResults(Bundle resultsBundle) {
                    ArrayList<String> texts = resultsBundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (texts != null && !texts.isEmpty()) textRef.set(texts.get(0));
                    finalRef.set(true);
                    done.set(true);
                }

                @Override
                public void onPartialResults(Bundle partialResults) {
                    ArrayList<String> texts = partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (texts != null && !texts.isEmpty()) textRef.set(texts.get(0));
                }

                @Override
                public void onEvent(int eventType, Bundle params) {
                }
            });

            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            if (languageIndex >= 0 && languageIndex < LANGUAGE_VALUES.length && LANGUAGE_VALUES[languageIndex] != null) {
                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, LANGUAGE_VALUES[languageIndex]);
            }
            intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, results);
            recognizer.startListening(intent);
        });

        // 任务线程等待：超时/停止时取消并销毁
        long deadline = System.currentTimeMillis() + timeoutSeconds * 1000L;
        boolean interrupted = false;
        while (!done.get()) {
            if (runnable.isCurrentInterrupt()) {
                interrupted = true;
                break;
            }
            if (System.currentTimeMillis() >= deadline) break;
            runnable.sleep(100);
        }
        if (!done.get()) {
            // 超时或停止：主线程取消并注销，避免监听残留
            CountDownLatch cancelled = new CountDownLatch(1);
            new Handler(Looper.getMainLooper()).post(() -> {
                SpeechRecognizer recognizer = recognizerRef.get();
                if (recognizer != null) {
                    recognizer.cancel();
                    recognizer.destroy();
                }
                cancelled.countDown();
            });
            try {
                cancelled.await(2, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (interrupted) return;

        // 连续两次调用无残留监听：本次的结果/错误已取完，识别器随回调销毁
        new Handler(Looper.getMainLooper()).post(() -> {
            SpeechRecognizer recognizer = recognizerRef.get();
            if (recognizer != null) recognizer.destroy();
        });

        textPin.getValue(PinString.class).setValue(textRef.get());
        finalPin.getValue(PinBoolean.class).setValue(finalRef.get());
        errorCodePin.getValue(PinInteger.class).setValue(errorRef.get());

        if (done.get() && finalRef.get()) {
            executeNext(runnable, outPin);
        } else {
            String error = describeError(errorRef.get());
            runnable.addLog(MainApplication.getInstance().getString(R.string.speech_action_error, error));
            executeNext(runnable, elsePin);
        }
    }

    // 常见的 SpeechRecognizer 错误码 → 可读文案
    private String describeError(int error) {
        return switch (error) {
            case SpeechRecognizer.ERROR_AUDIO -> "音频错误";
            case SpeechRecognizer.ERROR_CLIENT -> "客户端错误";
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "权限不足";
            case SpeechRecognizer.ERROR_NETWORK -> "网络错误";
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "网络超时";
            case SpeechRecognizer.ERROR_NO_MATCH -> "未识别到语音";
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "识别服务忙";
            case SpeechRecognizer.ERROR_SERVER -> "识别服务错误";
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "语音超时";
            default -> "等待超时";
        };
    }

    // 错误码 0 表示成功；权限错误用 -1（与 SpeechRecognizer 错误码不冲突）
    private final static int ERROR_PERMISSION = -1;

    // 录音权限运行时请求：主线程弹窗，结果经 latch 回传任务线程；等待期间可被停止
    private boolean requestRecordAudio(TaskRunnable runnable) {
        AtomicBoolean granted = new AtomicBoolean(false);
        CountDownLatch latch = new CountDownLatch(1);
        new Handler(Looper.getMainLooper()).post(() -> {
            Activity activity = MainApplication.getInstance().getActivity();
            if (activity instanceof BaseActivity baseActivity) {
                baseActivity.launcherRecordAudio((code, data) -> {
                    granted.set(code == Activity.RESULT_OK);
                    latch.countDown();
                });
            } else {
                latch.countDown();
            }
        });
        while (latch.getCount() > 0) {
            if (runnable.isCurrentInterrupt()) return false;
            runnable.sleep(200);
        }
        return granted.get();
    }
}
