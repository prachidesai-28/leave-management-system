package com.hrp.platform.notifications;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Plain-text template with {placeholder} substitution. Output is rendered as text, never HTML. */
public record NotificationTemplate(String key, String moduleId, String title, String body) {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([a-zA-Z0-9_]+)}");

    public String renderTitle(Map<String, ?> params) {
        return render(title, params);
    }

    public String renderBody(Map<String, ?> params) {
        return render(body, params);
    }

    static String render(String template, Map<String, ?> params) {
        Matcher m = PLACEHOLDER.matcher(template);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            Object v = params.get(m.group(1));
            m.appendReplacement(sb, Matcher.quoteReplacement(v == null ? "" : v.toString()));
        }
        m.appendTail(sb);
        return sb.toString();
    }
}
