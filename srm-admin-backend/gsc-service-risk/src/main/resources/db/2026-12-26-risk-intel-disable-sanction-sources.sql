-- ============================================================================
-- 2026-12-26 地缘风险：下线制裁名单类采集（停用源 + 软删存量事件）
--
-- 背景：
--   OFAC / UN / OpenSanctions 三个源拉取的是「制裁名单条目」，不是「事件」。
--   实测入库 21,114 条（占 risk_intel_event 的 99.8%）全部 severity 固定 85、
--   96% 没有 countries、OFAC 的 published_at 全部是同一秒（首轮导入时间），
--   导致工作台「近24h高危」虚高到 19,644、地图上却只有几个国家 —— 两个数字都不可信。
--
--   真正的制裁筛查需求由平台域「制裁名单库」（sanction_entry，76,270 条、
--   含 aliases/jurisdiction/entity_type）承担，那边有独立的同步与内存索引筛查逻辑，
--   与本表的「事件流」语义不同，不受本次变更影响。
--
-- 影响面：
--   1) risk_intel_source 中 ofac / opensanctions / un 置 enabled=0（采集器代码已同步删除，
--      此处停用是为了让「数据源」下拉不再展示它们，也避免历史配置误启用）；
--   2) risk_intel_event 中这三个源的事件软删（is_deleted=1），保留原始数据以便审计回溯；
--   3) 其余源（gdelt / gdacs / federal_register / 三个 RSS）完全不受影响。
--
-- 执行方式：手工在 gsc 库执行（本项目 DDL/DML 不进 gsc.sql）。
-- 幂等性：UPDATE 语句重复执行结果一致。
-- 回滚：把两处 UPDATE 的赋值改回去即可（is_deleted=0 / enabled=1），数据未物理删除。
-- ============================================================================

-- 1) 停用三个名单型源
UPDATE risk_intel_source
SET enabled = 0
WHERE source_code IN ('ofac', 'opensanctions', 'un');

-- 2) 软删这三个源的存量事件（21,114 条）
UPDATE risk_intel_event e
JOIN risk_intel_source s ON s.id = e.source_id
SET e.is_deleted = 1
WHERE s.source_code IN ('ofac', 'opensanctions', 'un')
  AND e.is_deleted = 0;

-- 执行后验证：
--   1) 源状态：应只剩 gdelt/gdacs/federal_register/gcaptain/supplychaindive/hellenicshipping 为 enabled=1
--      SELECT id, source_code, enabled FROM risk_intel_source ORDER BY id;
--
--   2) 事件量：应只统计未删除的行，且不再有 SANCTION 类型堆积
--      SELECT COALESCE(s.source_code,'?') AS code, COUNT(*) AS cnt
--      FROM risk_intel_event e LEFT JOIN risk_intel_source s ON s.id = e.source_id
--      WHERE e.is_deleted = 0 GROUP BY 1 ORDER BY 2 DESC;
--
--   3) KPI 口径复核（近 24h 高危应回到真实量级，不再是 1.9 万）：
--      SELECT COUNT(*) FROM risk_intel_event
--      WHERE is_deleted = 0 AND status IN ('RAW','NORMALIZED')
--        AND published_at >= NOW() - INTERVAL 1 DAY AND severity >= 75;
