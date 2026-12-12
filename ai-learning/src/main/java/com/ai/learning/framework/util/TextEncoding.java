package com.ai.learning.framework.util;

import java.nio.charset.StandardCharsets;

/** Repairs the reversible UTF-8/Latin-1 mojibake occasionally returned by OCR gateways. */
public final class TextEncoding {
    private static final String MARKERS = "ÃÂÄÅÆÇÐÑÒÓÔÕÖØÙÚÛÜÝÞßàáâãäåæçèéêëìíîïðñòóôõö÷øùúûüýþ";

    private TextEncoding() {}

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
