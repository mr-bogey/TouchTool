package top.bogey.touch_tool.bean.save.llm;

import android.content.Context;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.R;

/**
 * LLM 配置的规范化与格式校验。返回值同时带 value（修正后）、hint（自动修正提示）和 error。
 */
public class LlmValidator {

    public static class Result {
        public final String value;
        public final String hint;
        public final String error;

        public Result(String value, String hint, String error) {
            this.value = value;
            this.hint = hint;
            this.error = error;
        }

        public boolean isOk() {
            return error == null || error.isEmpty();
        }
    }

    public static Result parseBaseUrl(Context context, String raw) {
        List<String> hints = new ArrayList<>();
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) {
            return new Result(value, null, context.getString(R.string.llm_config_error_base_empty));
        }
        if (value.contains(" ") || value.contains("\n") || value.contains("\r") || value.contains("\t")) {
            return new Result(value, null, context.getString(R.string.llm_config_error_base_invalid));
        }

        String lower = value.toLowerCase();
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            value = "https://" + value;
            hints.add(context.getString(R.string.llm_config_hint_scheme_added));
        }

        lower = value.toLowerCase();
        int chatIndex = lower.indexOf("/chat/completions");
        if (chatIndex >= 0) {
            value = value.substring(0, chatIndex);
            hints.add(context.getString(R.string.llm_config_hint_chat_suffix_removed));
        }
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
            hints.add(context.getString(R.string.llm_config_hint_slash_removed));
        }
        if (value.isEmpty()) {
            return new Result(value, join(hints), context.getString(R.string.llm_config_error_base_invalid));
        }

        try {
            URI uri = new URI(value);
            String scheme = uri.getScheme();
            if (scheme == null || (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https"))) {
                return new Result(value, join(hints), context.getString(R.string.llm_config_error_base_invalid));
            }
            if (uri.getHost() == null || uri.getHost().isEmpty()) {
                return new Result(value, join(hints), context.getString(R.string.llm_config_error_base_invalid));
            }
            if (uri.getQuery() != null || uri.getFragment() != null) {
                return new Result(value, join(hints), context.getString(R.string.llm_config_error_base_invalid));
            }
            if ("http".equalsIgnoreCase(scheme)) {
                hints.add(context.getString(R.string.llm_config_hint_http));
            }
        } catch (Exception e) {
            return new Result(value, join(hints), context.getString(R.string.llm_config_error_base_invalid));
        }

        return new Result(value, join(hints), null);
    }

    public static Result parseModel(Context context, String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) {
            return new Result(value, null, context.getString(R.string.llm_config_error_model_empty));
        }
        if (value.contains("\n") || value.contains("\r")) {
            return new Result(value, null, context.getString(R.string.llm_config_error_model_invalid));
        }
        if (value.contains(" ")) {
            return new Result(value, context.getString(R.string.llm_config_hint_model_space), null);
        }
        return new Result(value, null, null);
    }

    public static Result parseApiKey(Context context, String raw) {
        List<String> hints = new ArrayList<>();
        String value = raw == null ? "" : raw.trim();
        if (value.regionMatches(true, 0, "Bearer ", 0, 7)) {
            value = value.substring(7).trim();
            hints.add(context.getString(R.string.llm_config_hint_bearer));
        }
        if (value.isEmpty()) {
            return new Result(value, join(hints), context.getString(R.string.llm_config_error_key_empty));
        }
        for (int i = 0; i < value.length(); i++) {
            if (Character.isWhitespace(value.charAt(i))) {
                return new Result(value, join(hints), context.getString(R.string.llm_config_error_key_space));
            }
        }
        if (value.length() < 8) {
            hints.add(context.getString(R.string.llm_config_hint_key_short));
        }
        return new Result(value, join(hints), null);
    }

    public static String buildChatUrl(String baseUrl) {
        String base = baseUrl == null ? "" : baseUrl.trim();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        return base + "/chat/completions";
    }

    public static String buildModelsUrl(String baseUrl) {
        String base = baseUrl == null ? "" : baseUrl.trim();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        return base + "/models";
    }

    private static String join(List<String> hints) {
        if (hints.isEmpty()) return null;
        StringBuilder builder = new StringBuilder();
        for (String hint : hints) {
            if (hint == null || hint.isEmpty()) continue;
            if (builder.length() > 0) builder.append("；");
            builder.append(hint);
        }
        return builder.length() == 0 ? null : builder.toString();
    }
}
