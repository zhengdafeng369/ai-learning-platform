package com.ai.learning.framework.util;

import java.nio.charset.StandardCharsets;

/** Repairs the reversible UTF-8/Latin-1 mojibake occasionally returned by OCR gateways. */
public final class TextEncoding {
    private static final String MARKERS = "ÃÂÄÅÆÇÐÑÒÓÔÕÖØÙÚÛÜÝÞßàáâãäåæçèéêëìíîïðñòóôõö÷øùúûüýþ";

    private TextEncoding() {}

    /**
     * 尝试修复 OCR 网关返回的错乱文本（UTF-8 字节被误按 Latin-1 解码）。
     * <p>
     * 只处理 ASCII 与 Latin-1 区间的片段，含替换符（U+FFFD）时认为已损坏不可逆，直接原样返回；
     * 修复结果只有在中文字符数确实增加时才采用，避免把正常的英文或符号改坏。
     * 该方法幂等，无法判断时可安全重复调用。
     *
     * @param value 原始文本
     * @return 修复后的文本；无需修复时返回原对象
     */
    public static String repairMojibake(String value) {
        if (value == null || value.isEmpty() || value.indexOf('\ufffd') >= 0) return value;
        StringBuilder output = new StringBuilder(value.length());
        StringBuilder fragment = new StringBuilder();
        boolean changed = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c <= 0xFF) {
                fragment.append(c);
            } else {
                String repaired = repairFragment(fragment.toString());
                output.append(repaired);
                changed |= !repaired.equals(fragment.toString());
                fragment.setLength(0);
                output.append(c);
            }
        }
        String repaired = repairFragment(fragment.toString());
        output.append(repaired);
        changed |= !repaired.equals(fragment.toString());
        return changed ? output.toString() : value;
    }

    private static String repairFragment(String value) {
        if (value.isEmpty()) return value;
        int markers = 0;
        for (int i = 0; i < value.length(); i++) {
            if (MARKERS.indexOf(value.charAt(i)) >= 0) markers++;
        }
        if (markers < 2) return value;
        String candidate = new String(value.getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8);
        return cjk(candidate) > cjk(value) ? candidate : value;
    }

    private static int cjk(String value) {
        int count = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c >= '\u4e00' && c <= '\u9fff') count++;
        }
        return count;
    }

}
