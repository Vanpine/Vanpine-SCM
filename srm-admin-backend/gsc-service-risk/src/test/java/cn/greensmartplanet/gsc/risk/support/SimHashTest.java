package cn.greensmartplanet.gsc.risk.support;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SimHash 指纹：同文本必须同指纹、近似文本必须在阈值内、无关文本必须超阈值。
 */
class SimHashTest {

    @Test
    @DisplayName("同一文本：距离 0，相似度 1")
    void fingerprint_sameText_zeroDistance() {
        String text = "US announces new export control rules on advanced chips";
        long a = SimHash.fingerprint(text);
        long b = SimHash.fingerprint(text);

        assertEquals(a, b);
        assertEquals(0, SimHash.hammingDistance(a, b));
        assertEquals(1.0d, SimHash.similarity(a, b), 1e-9);
    }

    @Test
    @DisplayName("英文近似标题（多个词）：距离不超过合并阈值 5")
    void fingerprint_nearDuplicateEnglish_withinThreshold() {
        long a = SimHash.fingerprint("US announces new export control rules on advanced chips");
        long b = SimHash.fingerprint("US announces new export control rules on advanced computer chips");

        int distance = SimHash.hammingDistance(a, b);
        assertTrue(distance <= 5, "近似标题距离应 ≤ 5，实际 " + distance);
    }

    @Test
    @DisplayName("中文近似标题：距离不超过合并阈值 5")
    void fingerprint_nearDuplicateChinese_withinThreshold() {
        long a = SimHash.fingerprint("美国商务部宣布对华半导体出口管制新规");
        long b = SimHash.fingerprint("美国商务部宣布对华半导体出口管制新规正式生效");

        int distance = SimHash.hammingDistance(a, b);
        assertTrue(distance <= 5, "中文近似标题距离应 ≤ 5，实际 " + distance);
    }

    @Test
    @DisplayName("完全无关的两条事件：距离超过阈值，不会误合并")
    void fingerprint_unrelated_exceedsThreshold() {
        long a = SimHash.fingerprint("US announces new export control rules on advanced chips");
        long b = SimHash.fingerprint("Tropical cyclone forms in the Bay of Bengal overnight");

        int distance = SimHash.hammingDistance(a, b);
        assertTrue(distance > 5, "无关事件距离应 > 5，实际 " + distance);
    }

    @Test
    @DisplayName("指纹十六进制往返：固定 16 位，非法输入返回 null")
    void hex_roundTrip() {
        long hash = SimHash.fingerprint("sanctions list update");
        String hex = SimHash.toHex(hash);

        assertEquals(16, hex.length());
        assertEquals(hash, SimHash.fromHex(hex));
        assertNull(SimHash.fromHex(null));
        assertNull(SimHash.fromHex("not-hex"));
    }

    @Test
    @DisplayName("空文本指纹为 0（0 不参与相似比较）")
    void fingerprint_blankText_zero() {
        assertEquals(0L, SimHash.fingerprint(null));
        assertEquals(0L, SimHash.fingerprint("   "));
        assertNotEquals(0L, SimHash.fingerprint("policy"));
    }
}
