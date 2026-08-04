package io.systemgraph.viewer.service;

import org.springframework.stereotype.Component;

import java.util.regex.Pattern;

@Component
public class AssistantContextSanitizer {
    private static final String SENSITIVE_KEY =
            "(?:password|passwd|pwd|secret|token|api[-_.]?key|access[-_.]?key|"
                    + "private[-_.]?key|credential|authorization|cookie|session[-_.]?id|"
                    + "signing[-_.]?key)";
    private static final Pattern SENSITIVE_BLOCK_HEADER = Pattern.compile(
            "(?i)^(\\s*[\"']?[\\w.-]*" + SENSITIVE_KEY
                    + "[\\w.-]*[\"']?\\s*:\\s*)[|>][+-]?\\s*(?:#.*)?$"
    );
    private static final Pattern PROPERTY_LINE = Pattern.compile(
            "(?im)^(\\s*(?:export\\s+)?(?:[\\w$.<>?,\\[\\]]+\\s+){0,4}[\"']?[\\w.-]*" + SENSITIVE_KEY
                    + "[\\w.-]*[\"']?\\s*[:=]\\s*).*$"
    );
    private static final Pattern JSON_VALUE = Pattern.compile(
            "(?i)([\"']?[\\w.-]*" + SENSITIVE_KEY + "[\\w.-]*[\"']?\\s*:\\s*)"
                    + "(\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])*'|[^,}\\s]+)"
    );
    private static final Pattern XML_VALUE = Pattern.compile(
            "(?is)(<([\\w.-]*" + SENSITIVE_KEY + "[\\w.-]*)\\b[^>]*>).*?(</\\2\\s*>)"
    );
    private static final Pattern QUERY_VALUE = Pattern.compile(
            "(?i)([?&;]" + SENSITIVE_KEY + "=)[^&;\\s\"']+"
    );
    private static final Pattern URI_USER_INFO = Pattern.compile(
            "(?i)([a-z][a-z0-9+.-]*://[^\\s:/?#]+:)[^@\\s/]+(@)"
    );
    private static final Pattern PRIVATE_KEY_BLOCK = Pattern.compile(
            "(?is)-----BEGIN\\s+[^\\r\\n-]*(?:PRIVATE\\s+KEY|SECRET)[^\\r\\n-]*-----"
                    + ".*?-----END\\s+[^\\r\\n-]*(?:PRIVATE\\s+KEY|SECRET)[^\\r\\n-]*-----"
    );
    private static final Pattern BEARER_VALUE = Pattern.compile(
            "(?i)(\\bBearer\\s+)[A-Za-z0-9._~+/=-]{8,}"
    );

    public String sanitize(String context) {
        if (context == null || context.isEmpty()) {
            return context == null ? "" : context;
        }
        String sanitized = sanitizeSensitiveBlocks(context);
        sanitized = PRIVATE_KEY_BLOCK.matcher(sanitized).replaceAll("[REDACTED PRIVATE KEY]");
        sanitized = JSON_VALUE.matcher(sanitized).replaceAll("$1[REDACTED]");
        sanitized = PROPERTY_LINE.matcher(sanitized).replaceAll("$1[REDACTED]");
        sanitized = XML_VALUE.matcher(sanitized).replaceAll("$1[REDACTED]$3");
        sanitized = QUERY_VALUE.matcher(sanitized).replaceAll("$1[REDACTED]");
        sanitized = BEARER_VALUE.matcher(sanitized).replaceAll("$1[REDACTED]");
        return URI_USER_INFO.matcher(sanitized).replaceAll("$1[REDACTED]$2");
    }

    private String sanitizeSensitiveBlocks(String context) {
        String[] lines = context.split("\\R", -1);
        StringBuilder sanitized = new StringBuilder(context.length());
        for (int index = 0; index < lines.length; index++) {
            String line = lines[index];
            var matcher = SENSITIVE_BLOCK_HEADER.matcher(line);
            if (!matcher.matches()) {
                appendLine(sanitized, line, index < lines.length - 1);
                continue;
            }

            appendLine(sanitized, matcher.group(1) + "[REDACTED]", index < lines.length - 1);
            int headerIndent = indentation(line);
            while (index + 1 < lines.length) {
                String next = lines[index + 1];
                if (!next.isBlank() && indentation(next) <= headerIndent) {
                    break;
                }
                index++;
            }
        }
        return sanitized.toString();
    }

    private void appendLine(StringBuilder target, String line, boolean hasFollowingLine) {
        target.append(line);
        if (hasFollowingLine) {
            target.append('\n');
        }
    }

    private int indentation(String line) {
        int width = 0;
        for (int index = 0; index < line.length(); index++) {
            char value = line.charAt(index);
            if (value == ' ') {
                width++;
            } else if (value == '\t') {
                width += 4;
            } else {
                break;
            }
        }
        return width;
    }
}
