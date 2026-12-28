package cn.greensmartplanet.gsc.risk.support;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.util.Locale;

/**
 * 时间解析工具（多源时间格式归一为 LocalDateTime）
 * <p>
 * 源时间大多是 UTC（GDELT seendate、RSS pubDate），落库统一换算到系统默认时区，
 * 与 JDBC 的 serverTimezone=Asia/Shanghai 保持一致，避免日报按日归档时错位。
 *
 * @author gsc
 */
public final class Times {

    /** GDELT seendate：20261216T053000Z（UTC） */
    private static final DateTimeFormatter GDELT = new DateTimeFormatterBuilder()
            .appendPattern("yyyyMMdd'T'HHmmss")
            .appendLiteral('Z')
            .toFormatter(Locale.ROOT)
            .withZone(ZoneOffset.UTC);
    /**
     * RSS pubDate：{@code Wed, 16 Dec 2026 01:12:49 GMT} 或 {@code Sat, 26 Dec 2026 08:30:00 +0000}
     * <p>
     * 必须用 JDK 的 {@link DateTimeFormatter#RFC_1123_DATE_TIME} —— 它同时接受时区名（GMT）
     * 与数字偏移（+0000）。原先手写的 {@code "EEE, dd MMM yyyy HH:mm:ss zzz"} 只认时区名，
     * 而 WordPress 系 RSS（gCaptain / Supply Chain Dive / Hellenic Shipping）给的全是
     * {@code +0000} 形式，会让新接入的源发布时间整列解析为空。
     */
    private static final DateTimeFormatter RFC1123 = DateTimeFormatter.RFC_1123_DATE_TIME;
    /** 仅日期：2026-12-16 */
    private static final DateTimeFormatter DATE_ONLY = DateTimeFormatter.ISO_LOCAL_DATE;

    private Times() {
    }

    /** 系统时区（与数据源连接串 serverTimezone 对齐） */
    public static ZoneId zone() {
        return ZoneId.systemDefault();
    }

    /** Instant → 系统时区 LocalDateTime */
    public static LocalDateTime fromInstant(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, zone());
    }

    /** GDELT seendate（UTC）→ 本地时间 */
    public static LocalDateTime parseGdelt(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return fromInstant(Instant.from(GDELT.parse(value.trim())));
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** RSS pubDate（GMT）→ 本地时间 */
    public static LocalDateTime parseRfc1123(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return fromInstant(Instant.from(RFC1123.parse(value.trim())));
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** 仅日期 → 当天 00:00 */
    public static LocalDateTime parseDateOnly(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value.trim(), DATE_ONLY).atStartOfDay();
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
