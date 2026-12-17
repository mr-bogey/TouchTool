package top.bogey.touch_tool.bean.save.llm;

import android.content.Context;

import androidx.annotation.StringRes;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import top.bogey.touch_tool.R;

/**
 * 常用 OpenAI 兼容服务商预设。模型列表只是默认候选，界面允许自由输入。
 */
public enum LlmProvider {
    OPENAI("openai", R.string.llm_config_provider_openai,
            "https://api.openai.com/v1", "gpt-4o-mini",
            Arrays.asList("gpt-4o-mini", "gpt-4o", "gpt-4.1-mini")),
    DEEPSEEK("deepseek", R.string.llm_config_provider_deepseek,
            "https://api.deepseek.com/v1", "deepseek-chat",
            Arrays.asList("deepseek-chat", "deepseek-reasoner")),
    QWEN("qwen", R.string.llm_config_provider_qwen,
            "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus",
            Arrays.asList("qwen-plus", "qwen-turbo", "qwen-max")),
    SILICONFLOW("siliconflow", R.string.llm_config_provider_siliconflow,
            "https://api.siliconflow.cn/v1", "Qwen/Qwen2.5-7B-Instruct",
            Arrays.asList("Qwen/Qwen2.5-7B-Instruct")),
    OPENROUTER("openrouter", R.string.llm_config_provider_openrouter,
            "https://openrouter.ai/api/v1", "openai/gpt-4o-mini",
            Arrays.asList("openai/gpt-4o-mini")),
    OLLAMA("ollama", R.string.llm_config_provider_ollama,
            "", "qwen2.5:7b",
            Arrays.asList("qwen2.5:7b", "llama3.1")),
    CUSTOM("custom", R.string.llm_config_provider_custom,
            "", "",
            Collections.emptyList());

    private final String id;
    private final int titleRes;
    private final String defaultBaseUrl;
    private final String defaultModel;
    private final List<String> models;

    LlmProvider(String id, @StringRes int titleRes, String defaultBaseUrl, String defaultModel, List<String> models) {
        this.id = id;
        this.titleRes = titleRes;
        this.defaultBaseUrl = defaultBaseUrl;
        this.defaultModel = defaultModel;
        this.models = models;
    }

    public String getId() {
        return id;
    }

    public int getTitleRes() {
        return titleRes;
    }

    public String getDisplayName(Context context) {
        return context.getString(titleRes);
    }

    public String getDefaultBaseUrl() {
        return defaultBaseUrl;
    }

    public String getDefaultModel() {
        return defaultModel;
    }

    public List<String> getModels() {
        return models;
    }

    public boolean isCustom() {
        return this == CUSTOM;
    }

    public static LlmProvider fromId(String id) {
        if (id != null) {
            for (LlmProvider provider : values()) {
                if (provider.id.equals(id)) return provider;
            }
        }
        return CUSTOM;
    }

    public static LlmProvider detect(String baseUrl) {
        if (baseUrl == null) return CUSTOM;
        String value = baseUrl.toLowerCase();
        if (value.contains("api.openai.com")) return OPENAI;
        if (value.contains("api.deepseek.com")) return DEEPSEEK;
        if (value.contains("dashscope.aliyuncs.com")) return QWEN;
        if (value.contains("api.siliconflow.cn")) return SILICONFLOW;
        if (value.contains("openrouter.ai")) return OPENROUTER;
        if (value.contains(":11434") || value.contains("localhost") || value.contains("127.0.0.1")) {
            return OLLAMA;
        }
        return CUSTOM;
    }
}
