package cn.greensmartplanet.gsc.risk.support;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * 外部唯一标识归一（risk_intel_event.external_id 长度上限 255）
 * <p>
 * URL 作为 external_id 最直观，但 GDELT/联邦公报的长 URL 可能超过列宽；
 * 超长时改用 SHA-256 十六进制（稳定、可复算、不会因截断产生碰撞）。
 *
 * @author gsc
 */
public final class ExternalIds {

    /** 列宽上限（DDL: external_id VARCHAR(255)） */
    public static final int MAX_LENGTH = 255;

    private ExternalIds() {
    }

    /**
     * 生成稳定 external_id。
     *
     * @param raw 原始标识（URL / 源内编号）
     * @return 归一后的标识；入参为空返回 null
     */
    public static String stable(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim();
        if (value.length() <= MAX_LENGTH) {
            return value;
        }
        return "sha256:" + sha256Hex(value);
    }

    /** 给源内编号加前缀（不同源的编号可能重号，前缀便于人工排查） */
    public static String prefixed(String prefix, String raw) {
        String stable = stable(raw);
        return stable == null ? null : prefix + stable;
    }

    /** SHA-256 十六进制（64 字符，稳定性与可复算性优于随机 ID） */
    static String sha256Hex(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
