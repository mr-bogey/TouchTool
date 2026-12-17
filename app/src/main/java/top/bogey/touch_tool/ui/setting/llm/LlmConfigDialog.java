package top.bogey.touch_tool.ui.setting.llm;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.Configuration;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.chip.Chip;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputLayout;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.databinding.ItemFilterChipBinding;
import top.bogey.touch_tool.ui.custom.ChoiceMenu;
import top.bogey.touch_tool.bean.save.llm.LlmConfigSaver;
import top.bogey.touch_tool.bean.save.llm.LlmProfile;
import top.bogey.touch_tool.bean.save.llm.LlmProvider;
import top.bogey.touch_tool.bean.save.llm.LlmValidator;
import top.bogey.touch_tool.databinding.DialogLlmConfigBinding;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.HttpUtil;
import top.bogey.touch_tool.utils.ThreadUtil;

/**
 * 一站式云端 LLM 配置：服务商预设、格式校验、测试连接与多配置切换。
 */
public class LlmConfigDialog {
    private final Context context;
    private final Runnable onChanged;
    private final DialogLlmConfigBinding binding;
    private final LlmConfigSaver saver = LlmConfigSaver.getInstance();
    private final List<LlmProfile> profiles = new ArrayList<>();
    private final Map<Integer, LlmProvider> chipProviders = new HashMap<>();

    private AlertDialog dialog;
    private LlmProfile current;
    private ArrayAdapter<String> profileAdapter;
    private boolean loading = true;
    private boolean dirty = false;
    private boolean dismissed = false;
    private int newIndex = 1;

    private LlmConfigDialog(Context context, Runnable onChanged) {
        this.context = context;
        this.onChanged = onChanged;
        binding = DialogLlmConfigBinding.inflate(LayoutInflater.from(context));
    }

    public static void show(Context context, Runnable onChanged) {
        if (context == null) return;
        new LlmConfigDialog(context, onChanged).show();
    }

    private void show() {
        setupProfileDropdown();
        setupProviderChips();
        setupWatchers();
        setupButtons();
        loadProfiles();

        dialog = new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.llm_config_title)
                .setView(binding.getRoot())
                .setNegativeButton(R.string.llm_config_close, null)
                .create();
        dialog.setOnDismissListener(d -> dismissed = true);
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> {
            if (!dirty) {
                dialog.dismiss();
                return;
            }
            new MaterialAlertDialogBuilder(context)
                    .setTitle(R.string.llm_config_discard_title)
                    .setMessage(R.string.llm_config_discard_message)
                    .setPositiveButton(R.string.llm_config_discard, (d, which) -> dialog.dismiss())
                    .setNegativeButton(R.string.cancel, null)
                    .show();
        });
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            int screenWidth = DisplayUtil.getScreenSize(context).getWidth();
            int screenHeight = DisplayUtil.getScreenSize(context).getHeight();
            boolean landscape = context.getResources().getConfiguration().orientation
                    == Configuration.ORIENTATION_LANDSCAPE;
            int width = Math.min(screenWidth - (int) DisplayUtil.dp2px(context, 32),
                    (int) DisplayUtil.dp2px(context, landscape ? 760 : 420));
            int height = (int) (screenHeight * 0.94f);
            dialog.getWindow().setLayout(width, height);
        }
    }

    private void loadProfiles() {
        loading = true;
        profiles.clear();
        profiles.addAll(saver.getProfiles());
        if (profiles.isEmpty()) {
            LlmProfile profile = LlmProfile.create(context, LlmProvider.OPENAI);
            profile.setName(context.getString(R.string.llm_config_default_profile));
            profiles.add(profile);
        }

        String activeId = saver.getActiveId();
        LlmProfile selected = profiles.get(0);
        for (LlmProfile profile : profiles) {
            if (profile.getId() != null && profile.getId().equals(activeId)) {
                selected = profile;
                break;
            }
        }
        refreshProfileAdapter();
        loadProfile(selected);
        loading = false;
    }

    private void setupProfileDropdown() {
        profileAdapter = ChoiceMenu.attach(binding.profileEdit, new ArrayList<>());
        binding.profileEdit.setThreshold(0);
        binding.profileEdit.setOnItemClickListener((parent, view, position, id) -> onProfilePicked(position));
        binding.profileEdit.setOnClickListener(v -> binding.profileEdit.showDropDown());
    }

    private void setupProviderChips() {
        for (LlmProvider provider : LlmProvider.values()) {
            Chip chip = ItemFilterChipBinding.inflate(LayoutInflater.from(context), binding.providerGroup, false).getRoot();
            chip.setId(View.generateViewId());
            chip.setText(provider.getDisplayName(context));
            chip.setTag(provider);
            chipProviders.put(chip.getId(), provider);
            binding.providerGroup.addView(chip);
        }
        binding.providerGroup.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (loading || checkedIds.isEmpty()) return;
            LlmProvider provider = chipProviders.get(checkedIds.get(0));
            if (provider != null && (current == null || !provider.getId().equals(current.getProviderId()))) {
                onProviderSelected(provider);
            }
        });
    }

    private void setupWatchers() {
        watch(binding.nameEdit, binding.nameLayout);
        watch(binding.baseUrlEdit, binding.baseUrlLayout);
        watch(binding.modelEdit, binding.modelLayout);
        watch(binding.apiKeyEdit, binding.apiKeyLayout);
    }

    private void setupButtons() {
        binding.newProfileButton.setOnClickListener(v -> confirmDiscard(this::newProfile));
        binding.duplicateProfileButton.setOnClickListener(v -> confirmDiscard(this::duplicateProfile));
        binding.deleteProfileButton.setOnClickListener(v -> confirmDelete());
        binding.pasteKeyButton.setOnClickListener(v -> pasteApiKey());
        binding.testButton.setOnClickListener(v -> testConnection());
        binding.saveButton.setOnClickListener(v -> save());
        binding.modelEdit.setOnClickListener(v -> binding.modelEdit.showDropDown());
    }

    private void loadProfilesIntoAdapter() {
        profileAdapter.clear();
        for (LlmProfile profile : profiles) {
            profileAdapter.add(profile.getDisplayName(context));
        }
        profileAdapter.notifyDataSetChanged();
    }

    private void refreshProfileAdapter() {
        loadProfilesIntoAdapter();
        if (current != null) {
            binding.profileEdit.setText(current.getDisplayName(context), false);
        }
    }

    private void loadProfile(LlmProfile profile) {
        boolean oldLoading = loading;
        loading = true;
        current = profile;
        dirty = false;

        refreshProfileAdapter();
        binding.nameEdit.setText(profile.getName());
        binding.baseUrlEdit.setText(profile.getBaseUrl());
        binding.modelEdit.setText(profile.getModel());
        binding.apiKeyEdit.setText(profile.getApiKey());
        checkProvider(profile.getProvider());
        updateModelAdapter(profile.getProvider(), profile.getModel());

        clearErrors();
        binding.formHint.setVisibility(View.GONE);
        binding.testResult.setVisibility(View.GONE);
        if (profile.hasStoredApiKey() && !profile.hasApiKey()) {
            showFormHint(context.getString(R.string.llm_config_key_missing));
        }
        loading = oldLoading;
    }

    private void checkProvider(LlmProvider provider) {
        boolean oldLoading = loading;
        loading = true;
        int checkedId = View.NO_ID;
        for (int i = 0; i < binding.providerGroup.getChildCount(); i++) {
            View child = binding.providerGroup.getChildAt(i);
            if (child instanceof Chip && child.getTag() == provider) {
                checkedId = child.getId();
                break;
            }
        }
        if (checkedId != View.NO_ID) binding.providerGroup.check(checkedId);
        loading = oldLoading;
    }

    private void updateModelAdapter(LlmProvider provider, String currentModel) {
        List<String> models = new ArrayList<>(provider.getModels());
        if (currentModel != null && !currentModel.isEmpty() && !models.contains(currentModel)) {
            models.add(currentModel);
        }
        ChoiceMenu.attach(binding.modelEdit, models);
        binding.modelEdit.setThreshold(0);
        if (currentModel != null) binding.modelEdit.setText(currentModel, false);
    }

    private void onProviderSelected(LlmProvider provider) {
        if (current == null) return;
        current.setProviderId(provider.getId());
        if (provider.isCustom()) {
            binding.baseUrlEdit.setText("");
            binding.modelEdit.setText("");
        } else if (!provider.getDefaultBaseUrl().isEmpty()) {
            binding.baseUrlEdit.setText(provider.getDefaultBaseUrl());
            binding.modelEdit.setText(provider.getDefaultModel());
        } else {
            binding.baseUrlEdit.setText("");
        }
        updateModelAdapter(provider, binding.modelEdit.getText() == null ? "" : binding.modelEdit.getText().toString());
        dirty = true;

        String hint = context.getString(R.string.llm_config_provider_switch, provider.getDisplayName(context));
        if (provider == LlmProvider.OLLAMA) {
            hint = hint + "；" + context.getString(R.string.llm_config_ollama_hint);
        }
        if (!isEmpty(binding.apiKeyEdit.getText())) {
            hint = hint + "；" + context.getString(R.string.llm_config_provider_key_warn);
        }
        showFormHint(hint);
    }

    private void onProfilePicked(int position) {
        if (loading || position < 0 || position >= profiles.size()) return;
        LlmProfile profile = profiles.get(position);
        if (current != null && profile.getId() != null && profile.getId().equals(current.getId())) return;

        Runnable switchAction = () -> {
            if (saver.containsProfile(profile.getId())) {
                saver.setActive(profile.getId());
                if (onChanged != null) onChanged.run();
            }
            loadProfile(profile);
        };
        if (dirty) {
            new MaterialAlertDialogBuilder(context)
                    .setTitle(R.string.llm_config_switch_title)
                    .setMessage(R.string.llm_config_switch_message)
                    .setPositiveButton(R.string.llm_config_discard, (dialog, which) -> switchAction.run())
                    .setNegativeButton(R.string.cancel, (dialog, which) -> refreshProfileAdapter())
                    .show();
        } else {
            switchAction.run();
        }
    }

    private void newProfile() {
        LlmProvider provider = current == null ? LlmProvider.OPENAI : current.getProvider();
        LlmProfile profile = LlmProfile.create(context, provider);
        profile.setName(context.getString(R.string.llm_config_new_name, newIndex++));
        profiles.add(profile);
        refreshProfileAdapter();
        loadProfile(profile);
        dirty = true;
        showFormHint(context.getString(R.string.llm_config_unconfigured));
    }

    private void duplicateProfile() {
        if (current == null) return;
        LlmProfile copy = current.copy();
        copy.setName(context.getString(R.string.llm_config_copy_name, current.getDisplayName(context)));
        profiles.add(copy);
        refreshProfileAdapter();
        loadProfile(copy);
        dirty = true;
    }

    private void confirmDelete() {
        if (current == null) return;
        new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.llm_config_delete_title)
                .setMessage(context.getString(R.string.llm_config_delete_message, current.getDisplayName(context)))
                .setPositiveButton(R.string.llm_config_delete, (dialog, which) -> deleteCurrent())
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void deleteCurrent() {
        if (current == null) return;
        String id = current.getId();
        if (saver.containsProfile(id)) saver.deleteProfile(id);
        profiles.removeIf(profile -> profile.getId() != null && profile.getId().equals(id));
        if (profiles.isEmpty()) {
            LlmProfile profile = LlmProfile.create(context, LlmProvider.OPENAI);
            profile.setName(context.getString(R.string.llm_config_default_profile));
            profiles.add(profile);
        }
        current = profiles.get(0);
        refreshProfileAdapter();
        loadProfile(current);
        if (onChanged != null) onChanged.run();
    }

    private void confirmDiscard(Runnable action) {
        if (!dirty) {
            action.run();
            return;
        }
        new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.llm_config_discard_title)
                .setMessage(R.string.llm_config_discard_message)
                .setPositiveButton(R.string.llm_config_discard, (dialog, which) -> action.run())
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void pasteApiKey() {
        ClipboardManager manager = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (manager == null || !manager.hasPrimaryClip()) return;
        ClipData clip = manager.getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) return;
        CharSequence text = clip.getItemAt(0).coerceToText(context);
        if (text == null || text.length() == 0) return;
        binding.apiKeyEdit.setText(text.toString());
        binding.apiKeyEdit.setSelection(binding.apiKeyEdit.length());
    }

    private void save() {
        if (!validateFields()) return;
        if (current == null) return;

        String name = text(binding.nameEdit);
        String key = text(binding.apiKeyEdit);
        current.setName(name);
        LlmProvider provider = current.getProvider();
        current.setProviderId(provider.getId());
        current.setBaseUrl(text(binding.baseUrlEdit));
        current.setModel(text(binding.modelEdit));
        if (!current.setApiKey(key)) {
            binding.apiKeyLayout.setError(context.getString(R.string.llm_config_key_encrypt_failed));
            return;
        }
        if (!saver.saveProfile(current, true)) {
            binding.apiKeyLayout.setError(context.getString(R.string.llm_config_key_encrypt_failed));
            return;
        }

        dirty = false;
        if (onChanged != null) onChanged.run();
        Toast.makeText(context, context.getString(R.string.llm_config_saved,
                provider.getDisplayName(context), current.getModel()), Toast.LENGTH_SHORT).show();
        dialog.dismiss();
    }

    private boolean validateFields() {
        clearErrors();
        LlmValidator.Result base = LlmValidator.parseBaseUrl(context, text(binding.baseUrlEdit));
        LlmValidator.Result model = LlmValidator.parseModel(context, text(binding.modelEdit));
        LlmValidator.Result key = LlmValidator.parseApiKey(context, text(binding.apiKeyEdit));

        binding.baseUrlEdit.setText(base.value);
        binding.modelEdit.setText(model.value);
        binding.apiKeyEdit.setText(key.value);

        if (!base.isOk()) binding.baseUrlLayout.setError(base.error);
        if (!model.isOk()) binding.modelLayout.setError(model.error);
        if (!key.isOk()) binding.apiKeyLayout.setError(key.error);

        String hint = joinHints(base.hint, model.hint, key.hint);
        if (hint != null) showFormHint(hint);
        else binding.formHint.setVisibility(View.GONE);

        if (!base.isOk()) {
            binding.baseUrlEdit.requestFocus();
            return false;
        }
        if (!model.isOk()) {
            binding.modelEdit.requestFocus();
            return false;
        }
        if (!key.isOk()) {
            binding.apiKeyEdit.requestFocus();
            return false;
        }
        return true;
    }

    private void testConnection() {
        if (!validateFields()) return;
        String baseUrl = text(binding.baseUrlEdit);
        String model = text(binding.modelEdit);
        String key = text(binding.apiKeyEdit);

        binding.testButton.setEnabled(false);
        binding.saveButton.setEnabled(false);
        setTestResult(context.getString(R.string.llm_config_testing), true, true);

        ThreadUtil.execute(() -> {
            TestResult result = requestTest(baseUrl, model, key);
            if (binding.getRoot() == null) return;
            binding.getRoot().post(() -> {
                if (dismissed || dialog == null || !dialog.isShowing()) return;
                binding.testButton.setEnabled(true);
                binding.saveButton.setEnabled(true);
                setTestResult(result.message, result.success, false);
            });
        });
    }

    private TestResult requestTest(String baseUrl, String model, String key) {
        long start = System.currentTimeMillis();
        Map<String, String> headers = new HashMap<>();
        headers.put("Content-Type", "application/json");
        headers.put("Authorization", "Bearer " + key);

        HttpUtil.HttpResponse models = HttpUtil.request("GET", LlmValidator.buildModelsUrl(baseUrl),
                null, headers, 12, false, true);
        long elapsed = System.currentTimeMillis() - start;
        if (models.error != null) {
            return new TestResult(context.getString(R.string.llm_config_test_network), false);
        }
        if (models.code == 200) {
            String modelError = checkModelList(models.body, model);
            if (modelError != null) return new TestResult(modelError, false);
            return new TestResult(context.getString(R.string.llm_config_test_success, elapsed), true);
        }
        if (models.code == 401 || models.code == 403) {
            return new TestResult(context.getString(R.string.llm_config_test_invalid_key), false);
        }
        if (models.code != 404 && models.code != 405 && models.code != 400 && models.code != 501) {
            return new TestResult(httpErrorMessage(models.code), false);
        }

        JsonObject body = new JsonObject();
        body.addProperty("model", model);
        body.addProperty("max_tokens", 1);
        JsonArray messages = new JsonArray();
        JsonObject message = new JsonObject();
        message.addProperty("role", "user");
        message.addProperty("content", "ping");
        messages.add(message);
        body.add("messages", messages);

        HttpUtil.HttpResponse chat = HttpUtil.request("POST", LlmValidator.buildChatUrl(baseUrl),
                body.toString(), headers, 15, false, true);
        elapsed = System.currentTimeMillis() - start;
        if (chat.error != null) {
            return new TestResult(context.getString(R.string.llm_config_test_network), false);
        }
        if (chat.code >= 200 && chat.code < 300) {
            return new TestResult(context.getString(R.string.llm_config_test_success, elapsed), true);
        }
        return new TestResult(httpErrorMessage(chat.code), false);
    }

    private String checkModelList(String body, String model) {
        try {
            JsonObject json = JsonParser.parseString(body).getAsJsonObject();
            if (!json.has("data") || !json.get("data").isJsonArray()) return null;
            JsonArray data = json.getAsJsonArray("data");
            if (data.size() == 0) return null;
            for (JsonElement element : data) {
                if (!element.isJsonObject()) continue;
                JsonObject item = element.getAsJsonObject();
                if (item.has("id") && model.equals(item.get("id").getAsString())) return null;
            }
            return context.getString(R.string.llm_config_test_model_missing, model);
        } catch (Exception ignored) {
            return null;
        }
    }

    private String httpErrorMessage(int code) {
        if (code == 401 || code == 403) return context.getString(R.string.llm_config_test_invalid_key);
        if (code == 404) return context.getString(R.string.llm_config_test_not_found);
        if (code == 429) return context.getString(R.string.llm_config_test_quota);
        if (code >= 500) return context.getString(R.string.llm_config_test_server);
        return context.getString(R.string.llm_config_test_network);
    }

    private void setTestResult(String message, boolean success, boolean testing) {
        binding.testResult.setVisibility(View.VISIBLE);
        binding.testResult.setText(message);
        int colorAttr = success
                ? androidx.appcompat.R.attr.colorPrimary
                : androidx.appcompat.R.attr.colorError;
        binding.testResult.setTextColor(MaterialColors.getColor(binding.testResult, colorAttr));
        if (testing) binding.testResult.setTextColor(MaterialColors.getColor(binding.testResult,
                androidx.appcompat.R.attr.colorPrimary));
    }

    private void showFormHint(String hint) {
        if (hint == null || hint.isEmpty()) {
            binding.formHint.setVisibility(View.GONE);
            return;
        }
        binding.formHint.setVisibility(View.VISIBLE);
        binding.formHint.setText(hint);
        binding.formHint.setTextColor(MaterialColors.getColor(binding.formHint,
                androidx.appcompat.R.attr.colorPrimary));
    }

    private void clearErrors() {
        binding.nameLayout.setError(null);
        binding.baseUrlLayout.setError(null);
        binding.modelLayout.setError(null);
        binding.apiKeyLayout.setError(null);
    }

    private void watch(EditText edit, TextInputLayout layout) {
        edit.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (!loading) dirty = true;
                if (layout.getError() != null) layout.setError(null);
            }
        });
    }

    private String joinHints(String... hints) {
        StringBuilder builder = new StringBuilder();
        for (String hint : hints) {
            if (hint == null || hint.isEmpty()) continue;
            if (builder.length() > 0) builder.append("；");
            builder.append(hint);
        }
        return builder.length() == 0 ? null : builder.toString();
    }

    private String text(EditText edit) {
        return edit.getText() == null ? "" : edit.getText().toString();
    }

    private boolean isEmpty(CharSequence text) {
        return text == null || text.toString().trim().isEmpty();
    }

    private static class TestResult {
        final String message;
        final boolean success;

        TestResult(String message, boolean success) {
            this.message = message;
            this.success = success;
        }
    }
}
