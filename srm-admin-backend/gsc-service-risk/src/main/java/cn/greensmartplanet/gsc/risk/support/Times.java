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
    /** RSS pubDate：Wed, 16 Dec 2026 01:12:49 GMT */
    private static final DateTimeFormatter RFC1123 =
            DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.ENGLISH);
    /** 仅日期：2026-12-16 */
    private static final DateTimeFormatter DATE_ONLY = DateTimeFormatter.ISO_LOCAL_DATE;
    /** 本地时间戳（无时区）：2026-12-16T04:25:04 */
    private static final DateTimeFormatter ISO_LOCAL = DateTimeFormatter.ISO_LOCAL_DATE_TIME;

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

    /** ISO 本地时间（OpenSanctions last_change/first_seen）→ 原样本地时间 */
    public static LocalDateTime parseIsoLocal(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDateTime.parse(value.trim(), ISO_LOCAL);
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
