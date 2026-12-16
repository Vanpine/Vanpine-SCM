package cn.greensmartplanet.gsc.risk.support;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 24 小时去重窗口的 SimHash 索引（内存结构，每轮入库时构建一次）
 * <p>
 * 为什么不直接两两比较：窗口内可能有几千条事件，逐条比较是 O(n²)；
 * 这里把 64 位指纹切成 8 个 8 位块做倒排分桶 —— 若两条指纹汉明距离 ≤ 5，
 * 由鸽巢原理至少有 3 个块完全相同，因此只需比较同一块命中的候选，再精确算汉明距离。
 * <p>
 * 非线程安全：只在单轮入库流程内使用（调度器已用 Redis 锁保证同源串行）。
 *
 * @author gsc
 */
public class SimilarHashIndex {

    /** 分块数：8 块 × 8 位 */
    private static final int BLOCKS = 8;
    /** 每块位宽 */
    private static final int BLOCK_BITS = 8;
    /** 每块掩码 */
    private static final int BLOCK_MASK = 0xFF;

    /** 块序号 -> (块值 -> 主事件ID列表) */
    private final Map<Integer, Map<Integer, List<Long>>> buckets = new HashMap<>(BLOCKS);
    private final Map<Long, Long> hashById = new HashMap<>();
    private final int maxDistance;

    public SimilarHashIndex(int maxDistance) {
        this.maxDistance = Math.max(maxDistance, 0);
        for (int block = 0; block < BLOCKS; block++) {
            buckets.put(block, new HashMap<>());
        }
    }

    /**
     * 加入一个主事件。
     *
     * @param eventId 主事件ID
     * @param hash    64 位指纹；0 表示文本为空，不参与比较
     */
    public void add(Long eventId, long hash) {
        if (eventId == null || hash == 0L) {
            return;
        }
        hashById.put(eventId, hash);
        for (int block = 0; block < BLOCKS; block++) {
            int key = blockValue(hash, block);
            buckets.get(block).computeIfAbsent(key, k -> new ArrayList<>()).add(eventId);
        }
    }

    /**
     * 找最相似的已存事件。
     *
     * @param hash 待比较指纹
     * @return 汉明距离 ≤ 阈值且距离最近的事件ID；没有则 null
     */
    public Long findSimilar(long hash) {
        if (hash == 0L || hashById.isEmpty()) {
            return null;
        }
        // 1. 收集候选：任一 8 位块相同即进入候选集
        Set<Long> candidates = new LinkedHashSet<>();
        for (int block = 0; block < BLOCKS; block++) {
            List<Long> ids = buckets.get(block).get(blockValue(hash, block));
            if (ids != null) {
                candidates.addAll(ids);
            }
        }

        // 2. 精确比较，取距离最小者
        Long bestId = null;
        int bestDistance = Integer.MAX_VALUE;
        for (Long id : candidates) {
            Long stored = hashById.get(id);
            if (stored == null) {
                continue;
            }
            int distance = SimHash.hammingDistance(hash, stored);
            if (distance <= maxDistance && distance < bestDistance) {
                bestDistance = distance;
                bestId = id;
            }
        }
        return bestId;
    }

    /** 当前索引中的主事件数量 */
    public int size() {
        return hashById.size();
    }

    /** 取第 block 个 8 位块的数值 */
    private static int blockValue(long hash, int block) {
        return (int) ((hash >>> (block * BLOCK_BITS)) & BLOCK_MASK);
    }
}
