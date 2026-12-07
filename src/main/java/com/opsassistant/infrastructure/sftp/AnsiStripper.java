package com.opsassistant.infrastructure.sftp;

import java.util.regex.Pattern;

/**
 * Strips ANSI/VT100 escape sequences and terminal control codes so raw shell output
 * renders cleanly in a plain-text JavaFX terminal view.
 */
public final class AnsiStripper {
    // CSI sequences (e.g. \u001B[32m, \u001B[K, \u001B[?2004h)
    private static final Pattern CSI_PATTERN = Pattern.compile("\\u001B\\[[0-9;?]*[ -/]*[@-~]");
    // OSC sequences (e.g. window title \u001B]0;title\u0007 or \u001B\\)
    private static final Pattern OSC_PATTERN = Pattern.compile("\\u001B\\][^\\u0007\\u001B]*(?:\\u0007|\\u001B\\\\)");
    // Other 2-byte ESC sequences
    private static final Pattern ESC_TWO_BYTE = Pattern.compile("\\u001B[@-Z\\\\-_]");

    private AnsiStripper() {}

    public static String strip(String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        String s = OSC_PATTERN.matcher(input).replaceAll("");
        s = CSI_PATTERN.matcher(s).replaceAll("");
        s = ESC_TWO_BYTE.matcher(s).replaceAll("");
        // Normalize \r\n to \n and drop lone \r / bell / NUL
        s = s.replace("\r\n", "\n").replace("\r", "").replace("\u0007", "").replace("\u0000", "");
        return s;
    }
}
