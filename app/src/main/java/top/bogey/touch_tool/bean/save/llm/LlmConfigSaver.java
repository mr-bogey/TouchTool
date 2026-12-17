package top.bogey.touch_tool.bean.save.llm;

import android.content.Context;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.utils.AppLog;

/**
 * LLM 配置档案。列表与当前启用 id 存 MMKV，Key 在 LlmProfile 内加密。
 */
public class LlmConfigSaver {
    private static final String TAG = "LlmConfigSaver";
    private static final Gson GSON = new Gson();
    private static final Type PROFILE_LIST_TYPE = new TypeToken<List<LlmProfile>>() {
    }.getType();

    private static LlmConfigSaver instance;

    private List<LlmProfile> profiles;
    private String activeId;
    private boolean loaded;

    public static synchronized LlmConfigSaver getInstance() {
        if (instance == null) instance = new LlmConfigSaver();
        return instance;
    }

    private synchronized void ensureLoaded() {
        if (loaded) return;
        loaded = true;
        activeId = SettingSaver.LLM_ACTIVE_PROFILE_ID.get();
        String json = SettingSaver.LLM_PROFILES_JSON.get();
        if (json != null && !json.isEmpty()) {
            try {
                List<LlmProfile> parsed = GSON.fromJson(json, PROFILE_LIST_TYPE);
                if (parsed != null) profiles = parsed;
            } catch (Exception e) {
                AppLog.e(TAG, "load profiles failed", e);
            }
        }
        if (profiles == null) profiles = new ArrayList<>();
        migrateLegacyIfNeeded();
        if ((activeId == null || activeId.isEmpty()) && !profiles.isEmpty()) {
            activeId = profiles.get(0).getId();
            persistActive();
        }
    }

    private void migrateLegacyIfNeeded() {
        if (SettingSaver.LLM_PROFILES_MIGRATED.get()) return;

        String legacyKey = SettingSaver.LLM_API_KEY.get();
        String legacyBase = SettingSaver.LLM_BASE_URL.get();
        String legacyModel = SettingSaver.LLM_MODEL.get();
        if (legacyKey != null && !legacyKey.trim().isEmpty()) {
            Context context = MainApplication.getInstance();
            LlmValidator.Result base = LlmValidator.parseBaseUrl(context, legacyBase);
            LlmValidator.Result key = LlmValidator.parseApiKey(context, legacyKey);
            LlmValidator.Result model = LlmValidator.parseModel(context, legacyModel);
            if (base.isOk() && key.isOk() && model.isOk()) {
                LlmProfile profile = new LlmProfile();
                profile.setId(UUID.randomUUID().toString());
                profile.setName(context.getString(R.string.llm_config_default_profile));
                profile.setProviderId(LlmProvider.detect(base.value).getId());
                profile.setBaseUrl(base.value);
                profile.setModel(model.value);
                if (profile.setApiKey(key.value)) {
                    profile.setUpdatedAt(System.currentTimeMillis());
                    if (profiles.isEmpty()) profiles.add(profile);
                    else profiles.add(0, profile);
                    activeId = profile.getId();
                    // 新配置已经安全落盘，清掉旧的明文 Key
                    SettingSaver.LLM_API_KEY.set("");
                    persist();
                    SettingSaver.LLM_PROFILES_MIGRATED.set(true);
                    return;
                }
            }
            // 迁移失败时保留旧字段，LlmQueryAction 仍可回退使用
            return;
        }
        SettingSaver.LLM_PROFILES_MIGRATED.set(true);
    }

    public synchronized List<LlmProfile> getProfiles() {
        ensureLoaded();
        List<LlmProfile> result = new ArrayList<>();
        for (LlmProfile profile : profiles) result.add(profile.copyForEdit());
        return result;
    }

    public synchronized LlmProfile getActiveProfile() {
        ensureLoaded();
        for (LlmProfile profile : profiles) {
            if (profile.getId() != null && profile.getId().equals(activeId)) return profile.copyForEdit();
        }
        if (!profiles.isEmpty()) {
            activeId = profiles.get(0).getId();
            persistActive();
            return profiles.get(0).copyForEdit();
        }
        return null;
    }

    /**
     * 旧三字段兜底：仅在迁移失败或旧数据尚未迁移时使用，不写入档案列表。
     */
    public synchronized LlmProfile getLegacyProfile() {
        String key = SettingSaver.LLM_API_KEY.get();
        if (key == null || key.trim().isEmpty()) return null;
        Context context = MainApplication.getInstance();
        LlmValidator.Result base = LlmValidator.parseBaseUrl(context, SettingSaver.LLM_BASE_URL.get());
        LlmValidator.Result model = LlmValidator.parseModel(context, SettingSaver.LLM_MODEL.get());
        LlmValidator.Result apiKey = LlmValidator.parseApiKey(context, key);
        if (!base.isOk() || !model.isOk() || !apiKey.isOk()) return null;
        LlmProfile profile = new LlmProfile();
        profile.setId("legacy");
        profile.setName(context.getString(R.string.llm_config_default_profile));
        profile.setProviderId(LlmProvider.detect(base.value).getId());
        profile.setBaseUrl(base.value);
        profile.setModel(model.value);
        profile.setApiKey(apiKey.value);
        return profile;
    }

    public synchronized boolean saveProfile(LlmProfile profile, boolean activate) {
        ensureLoaded();
        if (profile == null) return false;
        if (profile.getId() == null || profile.getId().isEmpty()) {
            profile.setId(UUID.randomUUID().toString());
        }
        if (!profile.hasStoredApiKey()) {
            if (!profile.setApiKey(profile.getApiKey())) return false;
        }
        profile.setUpdatedAt(System.currentTimeMillis());
        boolean replaced = false;
        for (int i = 0; i < profiles.size(); i++) {
            if (profile.getId().equals(profiles.get(i).getId())) {
                profiles.set(i, profile);
                replaced = true;
                break;
            }
        }
        if (!replaced) profiles.add(profile);
        if (activate) activeId = profile.getId();
        persist();
        return true;
    }

    public synchronized boolean setActive(String id) {
        ensureLoaded();
        for (LlmProfile profile : profiles) {
            if (profile.getId() != null && profile.getId().equals(id)) {
                activeId = id;
                persistActive();
                return true;
            }
        }
        return false;
    }

    public synchronized boolean deleteProfile(String id) {
        ensureLoaded();
        boolean removed = profiles.removeIf(profile -> profile.getId() != null && profile.getId().equals(id));
        if (!removed) return false;
        if (id != null && id.equals(activeId)) {
            activeId = profiles.isEmpty() ? "" : profiles.get(0).getId();
        }
        persist();
        return true;
    }

    public synchronized boolean containsProfile(String id) {
        ensureLoaded();
        for (LlmProfile profile : profiles) {
            if (profile.getId() != null && profile.getId().equals(id)) return true;
        }
        return false;
    }

    public synchronized String getActiveId() {
        ensureLoaded();
        return activeId;
    }

    private void persist() {
        SettingSaver.LLM_PROFILES_JSON.set(GSON.toJson(profiles));
        persistActive();
    }

    private void persistActive() {
        SettingSaver.LLM_ACTIVE_PROFILE_ID.set(activeId == null ? "" : activeId);
    }
}
