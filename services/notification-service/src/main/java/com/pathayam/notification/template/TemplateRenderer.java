package com.pathayam.notification.template;

import java.util.Map;

/**
 * Renders a template string by substituting {key} placeholders. Unknown keys are left
 * as-is; null values render as empty. Pure logic, unit-testable.
 */
public final class TemplateRenderer {

    private TemplateRenderer() {
    }

    public static String render(String template, Map<String, String> values) {
        if (template == null || template.indexOf('{') < 0) {
            return template;
        }
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (i < template.length()) {
            int open = template.indexOf('{', i);
            if (open < 0) {
                sb.append(template, i, template.length());
                break;
            }
            sb.append(template, i, open);
            int close = template.indexOf('}', open);
            if (close < 0) {
                sb.append(template, open, template.length());
                break;
            }
            String key = template.substring(open + 1, close);
            String value = values.get(key);
            sb.append(value == null ? "" : value);
            i = close + 1;
        }
        return sb.toString();
    }
}
