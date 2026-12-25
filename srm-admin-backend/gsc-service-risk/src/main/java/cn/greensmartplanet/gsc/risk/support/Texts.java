package cn.greensmartplanet.gsc.risk.support;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * 文本小工具（截断、BOM 清理、URL 校验）
 * <p>
 * 所有截断都按「字符数」而不是字节数，且不会把代理对（emoji）截成半个字符。
 *
 * @author gsc
 */
public final class Texts {

    /** BOM（﻿）：GDACS RSS 与部分政府站点会带，XML 解析器遇到会报 "Content is not allowed in prolog" */
    private static final char BOM = '﻿';

    private Texts() {
    }

    /** 字节 → UTF-8 文本，并去掉开头的 BOM */
    public static String utf8(byte[] bytes) {
        String text = new String(bytes, StandardCharsets.UTF_8);
        return text.startsWith(String.valueOf(BOM)) ? text.substring(1) : text;
    }

    /** 去首尾空白；空串返回 null（便于统一判空） */
    public static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** 首个非空值（源字段缺失时的兜底链） */
    public static String firstNonBlank(String... values) {
        if (values == null) {
            return null;
        }
        for (String value : values) {
            String trimmed = trimToNull(value);
            if (trimmed != null) {
                return trimmed;
            }
        }
        return null;
    }

    /** 截断到 max 字符（不破坏代理对） */
    public static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        String text = value.trim();
        if (text.length() <= max) {
            return text;
        }
        int end = max;
        if (Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(0, end);
    }

    /** 日志/异常里的短片段：折叠空白 + 截断 */
    public static String abbreviate(String value, int max) {
        if (value == null) {
            return "";
        }
        return truncate(value.replaceAll("\\s+", " "), max);
    }

    /** 是否是可直接作为「原文链接」展示的 http(s) 绝对地址 */
    public static boolean isHttpUrl(String value) {
        if (value == null) {
            return false;
        }
        String lower = value.toLowerCase(Locale.ROOT);
        return (lower.startsWith("http://") || lower.startsWith("https://"))
                && value.length() > "https://".length();
    }

    /** 去掉 HTML 标签并反转义常用实体（RSS summary 里常混 HTML） */
    public static String stripHtml(String value) {
        if (value == null) {
            return null;
        }
        String text = value
                .replaceAll("<[^>]+>", " ")
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'");
        return text.replaceAll("\\s+", " ").trim();
    }
}
