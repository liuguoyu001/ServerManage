package com.opsassistant.infrastructure.security;

import java.util.regex.Pattern;

public final class LogSanitizer {
    private static final Pattern BEARER_PATTERN = Pattern.compile("(?i)(Bearer\\s+)[A-Za-z0-9._\\-+/=]+");
    private static final Pattern KEY_VALUE_SECRET_PATTERN =
            Pattern.compile("(?i)((?:api[_-]?key|password|passphrase|secret|authorization|token)\\s*[=:]\\s*)([^\\s,;\"'&]+)");
    private static final Pattern SK_KEY_PATTERN = Pattern.compile("\\bsk-[A-Za-z0-9_\\-]{8,}\\b");

    private LogSanitizer() {}

    public static String sanitize(String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        String result = BEARER_PATTERN.matcher(input).replaceAll("$1[REDACTED]");
        result = KEY_VALUE_SECRET_PATTERN.matcher(result).replaceAll("$1[REDACTED]");
        result = SK_KEY_PATTERN.matcher(result).replaceAll("sk-[REDACTED]");
        return result;
    }

    public static String sanitize(String input, String... explicitSecrets) {
        String result = sanitize(input);
        if (explicitSecrets != null) {
            for (String secret : explicitSecrets) {
                if (secret != null && !secret.isBlank()) {
                    result = result.replace(secret, "[REDACTED]");
                }
            }
        }
        return result;
    }
}
