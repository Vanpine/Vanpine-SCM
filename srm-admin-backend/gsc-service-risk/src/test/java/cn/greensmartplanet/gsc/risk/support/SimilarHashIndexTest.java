package cn.greensmartplanet.gsc.risk.support;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * SimHash 倒排索引：距离 ≤ 阈值的旧事件必须被找到，超阈值必须找不到，空指纹不参与。
 */
class SimilarHashIndexTest {

    /** 构造一条确定性的基础指纹 */
    private static final long BASE = SimHash.fingerprint("US announces new export control rules on advanced chips");

    @Test
    @DisplayName("完全相同指纹：命中")
    void findSimilar_identical_found() {
        SimilarHashIndex index = new SimilarHashIndex(5);
        index.add(101L, BASE);

        assertEquals(101L, index.findSimilar(BASE));
    }

    @Test
    @DisplayName("距离 3（阈值内）：命中")
    void findSimilar_withinThreshold_found() {
        SimilarHashIndex index = new SimilarHashIndex(5);
        index.add(202L, BASE);

        long near = BASE ^ 0b111L; // 翻 3 位
        assertEquals(202L, index.findSimilar(near));
    }

    @Test
    @DisplayName("距离 8（超阈值）：不命中")
    void findSimilar_beyondThreshold_notFound() {
        SimilarHashIndex index = new SimilarHashIndex(5);
        index.add(303L, BASE);

        long far = BASE ^ 0xFFL; // 翻 8 位
        assertNull(index.findSimilar(far));
    }

    @Test
    @DisplayName("多个候选：返回距离最近的一条")
    void findSimilar_multipleCandidates_returnsClosest() {
        SimilarHashIndex index = new SimilarHashIndex(5);
        index.add(1L, BASE ^ 0b111L);
        index.add(2L, BASE ^ 0b1L);

        assertEquals(2L, index.findSimilar(BASE), "应返回距离 1 的事件而不是距离 3 的");
    }

    @Test
    @DisplayName("空指纹（0）与空 ID 不入索引、不参与比较")
    void zeroHash_ignored() {
        SimilarHashIndex index = new SimilarHashIndex(5);
        index.add(1L, 0L);
        index.add(null, BASE);

        assertEquals(0, index.size());
        assertNull(index.findSimilar(0L));

        index.add(2L, BASE);
        assertEquals(1, index.size());
        assertEquals(2L, index.findSimilar(BASE));
    }
}
