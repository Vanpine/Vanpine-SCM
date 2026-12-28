-- ============================================================================
-- 2026-12-26 地缘风险：恢复被「同源误合并」的事件
--
-- 背景：
--   SimHash 相似合并原先的候选集包含**所有源**的近 24 小时事件，导致同源内
--   措辞相似但彼此无关的不同条目也被判为重复：
--     - Federal Register 101 条里 82 条被合并（「NYSE National / NYSE Arca /
--       Nasdaq PHLX」是不同交易所的不同文件，仅样板前缀相似）；
--     - GDACS 178 条里 152 条被合并（同一处山火的多日持续通报）。
--   结果 321 条事件里只有 69 条可见，工作台列表与实际产出严重不符。
--
--   代码已修：合并候选集排除当前源（见 RiskIntelEventMapper.selectRecentForDedup），
--   同源重复本就由唯一键 uk_source_external 幂等挡掉，不需要再按标题相似度合并。
--
-- 影响面：
--   仅影响 status = 'MERGED' 且主事件与自身同源的行：把状态恢复为 RAW、清空 merged_into_id。
--   跨源合并（同一件事被不同源分别报道）保持不变 —— 那正是相似合并要处理的情况。
--
-- 执行方式：手工在 gsc 库执行。
-- 幂等性：执行后这些行不再是 MERGED，重复执行影响 0 行。
-- ============================================================================

UPDATE risk_intel_event e
JOIN risk_intel_event p ON p.id = e.merged_into_id
SET e.status = 'RAW',
    e.merged_into_id = NULL
WHERE e.status = 'MERGED'
  AND e.is_deleted = 0
  AND e.source_id = p.source_id;

-- 2) 主事件已被软删/不可见的合并同样是错的：
--    联邦公报的政策文档曾被合并进联合国制裁实体（如 "Promoting Technological Solutions…"
--    被并到 "RA KY'ONG-SU"），只因制裁实体名太短、SimHash 对短文本区分度差。
--    这些主事件已随制裁源一起软删，被并过去的事件必须恢复，否则永久不可见。
UPDATE risk_intel_event e
JOIN risk_intel_event p ON p.id = e.merged_into_id
SET e.status = 'RAW',
    e.merged_into_id = NULL
WHERE e.status = 'MERGED'
  AND e.is_deleted = 0
  AND (p.is_deleted = 1 OR p.status NOT IN ('RAW', 'NORMALIZED'));

-- 执行后验证：
--   1) 各状态数量：RAW 应显著回升，MERGED 只剩真正的跨源重复
--      SELECT status, COUNT(*) FROM risk_intel_event WHERE is_deleted = 0 GROUP BY status;
--
--   2) 剩余 MERGED 必须全部指向「同源之外且仍可见」的主事件（返回 0 行才算干净）：
--      SELECT COUNT(*) FROM risk_intel_event e JOIN risk_intel_event p ON p.id = e.merged_into_id
--      WHERE e.status = 'MERGED' AND e.is_deleted = 0
--        AND (e.source_id = p.source_id OR p.is_deleted = 1 OR p.status NOT IN ('RAW','NORMALIZED'));
