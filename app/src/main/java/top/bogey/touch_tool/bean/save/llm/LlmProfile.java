package top.bogey.touch_tool.bean.save.llm;

import android.content.Context;

import java.util.UUID;

import top.bogey.touch_tool.R;

/**
 * 一套云端 LLM 配置。apiKey 只在运行时存在，落盘字段是 apiKeyCipher。
 */
public class LlmProfile {
    private String id;
    private String name;
    private String providerId;
    private String baseUrl;
    private String model;
    private String apiKeyCipher;
    private long updatedAt;

    private transient String apiKey;

    public LlmProfile() {
    }

    public static LlmProfile create(Context context, LlmProvider provider) {
        LlmProfile profile = new LlmProfile();
        profile.id = UUID.randomUUID().toString();
        profile.name = provider.getDisplayName(context);
        profile.providerId = provider.getId();
        profile.baseUrl = provider.getDefaultBaseUrl();
        profile.model = provider.getDefaultModel();
        profile.apiKeyCipher = "";
        profile.updatedAt = System.currentTimeMillis();
        return profile;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getProviderId() {
        return providerId;
    }

    public void setProviderId(String providerId) {
        this.providerId = providerId;
    }

    public LlmProvider getProvider() {
        return LlmProvider.fromId(providerId);
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getModel() {
        return model;
    }

    public void setModel(String model) {
        this.model = model;
    }

    public long getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(long updatedAt) {
        this.updatedAt = updatedAt;
    }

    public String getApiKey() {
        if (apiKey == null && apiKeyCipher != null && !apiKeyCipher.isEmpty()) {
            apiKey = LlmKeyCipher.decrypt(apiKeyCipher);
        }
        return apiKey;
    }

    public boolean setApiKey(String key) {
        apiKey = key == null ? "" : key.trim();
        if (apiKey.isEmpty()) {
            apiKeyCipher = "";
            return true;
        }
        apiKeyCipher = LlmKeyCipher.encrypt(apiKey);
        return apiKeyCipher != null && !apiKeyCipher.isEmpty();
    }

    public boolean hasStoredApiKey() {
        return apiKeyCipher != null && !apiKeyCipher.isEmpty();
    }

    public boolean hasApiKey() {
        String key = getApiKey();
        return key != null && !key.isEmpty();
    }

    public String getApiKeyCipher() {
        return apiKeyCipher;
    }

    public void setApiKeyCipher(String apiKeyCipher) {
        this.apiKeyCipher = apiKeyCipher;
        this.apiKey = null;
    }

    public LlmProfile copy() {
        LlmProfile profile = copyForEdit();
        profile.id = UUID.randomUUID().toString();
        profile.updatedAt = System.currentTimeMillis();
        return profile;
    }

    public LlmProfile copyForEdit() {
        LlmProfile profile = new LlmProfile();
        profile.id = id;
        profile.name = name == null ? "" : name;
        profile.providerId = providerId;
        profile.baseUrl = baseUrl;
        profile.model = model;
        profile.apiKeyCipher = apiKeyCipher;
        profile.apiKey = apiKey;
        profile.updatedAt = updatedAt;
        return profile;
    }

    public String getSummary(Context context) {
        LlmProvider provider = getProvider();
        String providerName = provider.getDisplayName(context);
        String modelName = model == null || model.isEmpty() ? context.getString(R.string.llm_config_no_model) : model;
        String keyState = hasStoredApiKey()
                ? context.getString(R.string.llm_config_key_configured)
                : context.getString(R.string.llm_config_key_unconfigured);
        return context.getString(R.string.llm_config_summary, providerName, modelName, keyState);
    }

    public String getDisplayName(Context context) {
        if (name != null && !name.trim().isEmpty()) return name.trim();
        LlmProvider provider = getProvider();
        String modelName = model == null || model.isEmpty() ? context.getString(R.string.llm_config_no_model) : model;
        return context.getString(R.string.llm_config_default_name, provider.getDisplayName(context), modelName);
    }
}
