package com.example.aeron.spring.autoconfigure.framework;

import java.net.URLEncoder;

import static java.nio.charset.StandardCharsets.UTF_8;

/** 按转义后的 UTF-8 字节数限制日志输出，原始报文长度由采集方传入。 */
final class LogFields {
    record Detail(String text, long rawBytes, boolean truncated) {
        static final Detail EMPTY = new Detail("-", 0, false);
        static final Detail DISABLED = new Detail("-", -1, false);
    }

    private final StringBuilder text;
    private final int maxBytes;
    private long escapedBytes;

    LogFields(int maxBytes) {
        this.maxBytes = maxBytes;
        text = new StringBuilder(Math.min(maxBytes, 128));
    }

    void add(String key, String value) {
        if (escapedBytes > 0) appendSeparator('&');
        append(key);
        appendSeparator('=');
        append(value);
    }

    private void appendSeparator(char separator) {
        escapedBytes++;
        if (escapedBytes <= maxBytes) text.append(separator);
    }

    void append(String value) {
        for (int i = 0; i < value.length() && escapedBytes <= maxBytes;) {
            int codePoint = value.codePointAt(i);
            boolean needsEscaping = requiresEscaping(codePoint);
            escapedBytes += utf8Bytes(codePoint) * (needsEscaping ? 3L : 1L);
            if (escapedBytes <= maxBytes) {
                if (needsEscaping) text.append(URLEncoder.encode(Character.toString(codePoint), UTF_8));
                else text.appendCodePoint(codePoint);
            }
            i += Character.charCount(codePoint);
        }
    }

    Detail finish(long rawBytes) {
        boolean truncated = escapedBytes > maxBytes;
        return new Detail(truncated || text.isEmpty() ? "-" : text.toString(), rawBytes, truncated);
    }

    private static int utf8Bytes(int codePoint) {
        if (codePoint < 0x80) return 1;
        if (codePoint < 0x800) return 2;
        if (codePoint < 0x10000) return 3;
        return 4;
    }

    private static boolean requiresEscaping(int codePoint) {
        return switch (codePoint) {
            case '|', '%', '&', '=', '+', 0x2028, 0x2029 -> true;
            default -> Character.isISOControl(codePoint);
        };
    }

    static String escape(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (requiresEscaping(value.charAt(i))) {
                var field = new LogFields(Integer.MAX_VALUE);
                field.append(value);
                return field.text.toString();
            }
        }
        return value;
    }
}
