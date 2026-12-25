package cn.greensmartplanet.gsc.risk.support;

/**
 * SimHash 指纹（64 位）
 * <p>
 * 用途：24 小时内相似事件合并。规格 §9.2 原设计是 SimHash + Milvus 向量检索（相似度 ≥0.92），
 * Phase 0 不接 Milvus，只用 SimHash 做近似去重 —— 这是刻意的范围裁剪，不是遗漏：
 * 向量检索要等 Python 抽取服务把长文本归一化之后才有意义（Phase 1）。
 * <p>
 * 实现要点：
 * <ul>
 *   <li>特征 = 词 token（权重 1）+ 字符二元组（权重 2）+ 字符三元组（权重 2），
 *       中文短标题与英文标题都能稳定出指纹（见 SimHashTest 的距离样本）；</li>
 *   <li>不去停用词：标题很短，去词会放大偶然碰撞；</li>
 *   <li>纯函数、无状态，可直接单测。</li>
 * </ul>
 *
 * @author gsc
 */
public final class SimHash {

    /** 64 位 FNV-1a 偏移基数 */
    private static final long FNV_OFFSET = 0xcbf29ce484222325L;
    /** 64 位 FNV-1a 质数 */
    private static final long FNV_PRIME = 0x100000001b3L;
    /** 参与计算的 n-gram 上限（二元组、三元组各一份），避免超长摘要拖慢批量入库 */
    private static final int MAX_NGRAMS = 512;

    private SimHash() {
    }

    /**
     * 计算文本指纹。
     *
     * @param text 标题 + 摘要（可为 null）
     * @return 64 位指纹；空文本返回 0
     */
    public static long fingerprint(String text) {
        if (text == null || text.isBlank()) {
            return 0L;
        }
        String normalized = normalize(text);
        if (normalized.isEmpty()) {
            return 0L;
        }

        // 1. 权重向量：64 位每位的加权和
        long[] vector = new long[64];

        // 2. 词 token 权重 1（对英文/印尼语等空格分词语言提供语义词边界）
        for (String word : normalized.split(" ")) {
            if (word.length() >= 2) {
                accumulate(vector, fnv1a(word), 1);
            }
        }

        // 3. 字符二元组/三元组权重 2（中文没有空格，n-gram 是主特征；
        //    只用二元组时短标题距离波动大，加三元组后近重复标题能稳定落在阈值内）
        String compact = normalized.replace(" ", "");
        int bigramCount = 0;
        for (int i = 0; i + 1 < compact.length() && bigramCount < MAX_NGRAMS; i++, bigramCount++) {
            accumulate(vector, fnv1a(compact.substring(i, i + 2)), 2);
        }
        int trigramCount = 0;
        for (int i = 0; i + 2 < compact.length() && trigramCount < MAX_NGRAMS; i++, trigramCount++) {
            accumulate(vector, fnv1a(compact.substring(i, i + 3)), 2);
        }

        // 4. 每位取符号
        long hash = 0L;
        for (int i = 0; i < 64; i++) {
            if (vector[i] > 0) {
                hash |= (1L << i);
            }
        }
        return hash;
    }

    /** 汉明距离（越小越相似） */
    public static int hammingDistance(long a, long b) {
        return Long.bitCount(a ^ b);
    }

    /**
     * 相似度 0-1：{@code 1 - 汉明距离 / 64}
     * <p>距离 5 → 0.9219（≈ 规格 §9.2 的 0.92 阈值）。
     */
    public static double similarity(long a, long b) {
        return 1.0d - (hammingDistance(a, b) / 64.0d);
    }

    /** 指纹转 16 位十六进制（落库 dedup_hash） */
    public static String toHex(long hash) {
        String hex = Long.toHexString(hash);
        return "0".repeat(16 - hex.length()) + hex;
    }

    /** 十六进制还原指纹；空/非法返回 null（历史脏数据不参与比较） */
    public static Long fromHex(String hex) {
        if (hex == null || hex.isBlank()) {
            return null;
        }
        try {
            return Long.parseUnsignedLong(hex.trim(), 16);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 归一化：小写 + 非字母数字（含中文）转空格 + 折叠空白 */
    private static String normalize(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = Character.toLowerCase(text.charAt(i));
            sb.append(Character.isLetterOrDigit(c) ? c : ' ');
        }
        return sb.toString().trim().replaceAll("\\s+", " ");
    }

    /** 特征哈希落到 64 位权重向量 */
    private static void accumulate(long[] vector, long featureHash, int weight) {
        for (int i = 0; i < 64; i++) {
            vector[i] += ((featureHash >>> i) & 1L) == 1L ? weight : -weight;
        }
    }

    /** 64 位 FNV-1a（String.hashCode 只有 32 位，位分布不够） */
    private static long fnv1a(String token) {
        long hash = FNV_OFFSET;
        for (int i = 0; i < token.length(); i++) {
            hash ^= token.charAt(i);
            hash *= FNV_PRIME;
        }
        return hash;
    }
}
