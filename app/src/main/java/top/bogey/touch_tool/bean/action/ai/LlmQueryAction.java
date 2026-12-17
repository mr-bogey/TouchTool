package top.bogey.touch_tool.bean.action.ai;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.parent.SyncAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.save.llm.LlmConfigSaver;
import top.bogey.touch_tool.bean.save.llm.LlmProfile;
import top.bogey.touch_tool.bean.save.llm.LlmValidator;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.HttpUtil;
import top.bogey.touch_tool.utils.ThreadUtil;

/**
 * 云端 LLM 节点：OpenAI 兼容协议（baseUrl/model/apiKey 放设置页），一个动作覆盖问答/总结/润色/重写/翻译等场景。
 */
public class LlmQueryAction extends ExecuteAction implements SyncAction {
    private final transient Pin promptPin = new Pin(new PinString(), R.string.llm_query_action_prompt);
    private final transient Pin systemPin = new Pin(new PinString(), R.string.llm_query_action_system, false, false, true);
    private final transient Pin resultPin = new Pin(new PinString(), R.string.llm_query_action_result, true);

    public LlmQueryAction() {
        super(ActionType.LLM_QUERY);
        addPins(promptPin, systemPin, resultPin);
    }

    public LlmQueryAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(promptPin, systemPin, resultPin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        sync(runnable.getTask());

        PinString promptValue = getPinValue(runnable, promptPin);
        PinString systemValue = getPinValue(runnable, systemPin);
        String prompt = promptValue.getValue();
        String system = systemValue.getValue();

        if (prompt == null || prompt.isEmpty()) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.llm_query_action_fail, "提示词为空"));
            executeNext(runnable, outPin);
            return;
        }

        LlmProfile profile = LlmConfigSaver.getInstance().getActiveProfile();
        if (profile == null || !profile.hasApiKey()) {
            LlmProfile legacy = LlmConfigSaver.getInstance().getLegacyProfile();
            if (legacy != null) profile = legacy;
        }
        if (profile == null) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.llm_query_action_fail, "未配置云端 LLM，请到设置中选择服务商并填写 API Key"));
            executeNext(runnable, outPin);
            return;
        }

        LlmValidator.Result baseResult = LlmValidator.parseBaseUrl(MainApplication.getInstance(), profile.getBaseUrl());
        LlmValidator.Result modelResult = LlmValidator.parseModel(MainApplication.getInstance(), profile.getModel());
        LlmValidator.Result keyResult = LlmValidator.parseApiKey(MainApplication.getInstance(), profile.getApiKey());
        if (!baseResult.isOk() || !modelResult.isOk() || !keyResult.isOk()) {
            String error = !baseResult.isOk() ? baseResult.error
                    : !keyResult.isOk() ? keyResult.error : modelResult.error;
            runnable.addLog(MainApplication.getInstance().getString(R.string.llm_query_action_fail, error));
            executeNext(runnable, outPin);
            return;
        }
        String baseUrl = baseResult.value;
        String model = modelResult.value;
        String apiKey = keyResult.value;

        // OpenAI 兼容 chat/completions 请求体
        JsonObject body = new JsonObject();
        body.addProperty("model", model);
        JsonObject systemMessage = new JsonObject();
        systemMessage.addProperty("role", "system");
        systemMessage.addProperty("content", system == null ? "" : system);
        JsonObject userMessage = new JsonObject();
        userMessage.addProperty("role", "user");
        userMessage.addProperty("content", prompt);
        body.add("messages", JsonParser.parseString("[" + systemMessage + "," + userMessage + "]").getAsJsonArray());

        Map<String, String> headers = new HashMap<>();
        headers.put("Content-Type", "application/json");
        headers.put("Authorization", "Bearer " + apiKey);

        String url = (baseUrl == null || baseUrl.isEmpty() ? "https://api.openai.com/v1" : baseUrl) + "/chat/completions";

        // 后台请求 + await/resume 阻塞（同 HTTP 请求节点）
        AtomicReference<HttpUtil.HttpResponse> resultRef = new AtomicReference<>();
        AtomicBoolean pause = new AtomicBoolean(true);
        ThreadUtil.execute(() -> {
            resultRef.set(HttpUtil.request("POST", url, body.toString(), headers, 60, false, true));
            pause.set(false);
            runnable.resume();
        });
        if (pause.get()) runnable.await();

        HttpUtil.HttpResponse response = resultRef.get();
        if (response == null || response.error != null) {
            resultPin.getValue(PinString.class).setValue("");
            runnable.addLog(MainApplication.getInstance().getString(R.string.llm_query_action_fail, response == null ? "请求结果为空" : response.error));
            executeNext(runnable, outPin);
            return;
        }

        // 解析 choices[0].message.content；失败取 error.message
        String text = "";
        try {
            JsonObject json = JsonParser.parseString(response.body).getAsJsonObject();
            if (json.has("choices") && json.getAsJsonArray("choices").size() > 0) {
                JsonObject message = json.getAsJsonArray("choices").get(0).getAsJsonObject().getAsJsonObject("message");
                if (message != null && message.has("content")) text = message.get("content").getAsString();
            } else if (json.has("error")) {
                JsonObject error = json.getAsJsonObject("error");
                if (error.has("message")) text = error.get("message").getAsString();
            }
        } catch (Exception e) {
            text = response.body;
        }

        resultPin.getValue(PinString.class).setValue(text == null ? "" : text);
        executeNext(runnable, outPin);
    }

    @Override
    public void sync(Task context) {
        // 暂无需要同步的选项
    }
}
