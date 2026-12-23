package com.example.aeron.spring.autoconfigure.framework;

/** 访问日志的全局脱敏方式。两种方式均保留字段名。 */
public enum MaskMode {
    REMOVE, PARTIAL;

    static final String MASK = "******";

    String maskValue(String value) {
        if (this == REMOVE || value == null || value.length() <= 4) return MASK;

        // 一个码点可能占两个 UTF-16 单元，按码点从两端各取两位。
        int prefixEnd = 0;
        int suffixStart = value.length();
        for (int i = 0; i < 2; i++) {
            prefixEnd += Character.charCount(value.codePointAt(prefixEnd));
            suffixStart -= Character.charCount(value.codePointBefore(suffixStart));
        }
        // 首尾相接或重叠时，保留这两段会暴露整个原值。
        if (prefixEnd >= suffixStart) return MASK;
        return value.substring(0, prefixEnd) + MASK + value.substring(suffixStart);
    }
}
