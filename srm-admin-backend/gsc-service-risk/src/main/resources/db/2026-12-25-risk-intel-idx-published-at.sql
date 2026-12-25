-- ============================================================================
-- 2026-12-25 地缘风险工作台（指挥中心）—— P1 索引变更
--
-- 背景：工作台地图聚合与「最新事件」查询全部按 published_at 做范围过滤和倒序排序，
--       而 risk_intel_event 现有索引只有 idx_fetched_at / idx_type_fetched，
--       缺 published_at 索引会让每次查询退化成全表扫描。
--
-- 影响面：工作台 60s 轮询一次，扫描成本会随在线用户数线性放大，因此必须先补索引。
--
-- 执行方式：手工在 gsc 库执行（本项目 DDL 不进 gsc.sql）。
-- 幂等性：MySQL 不支持 ADD KEY IF NOT EXISTS，重复执行会报 Duplicate key name。
--         执行前先查 information_schema 确认索引是否已存在（见文末）。
-- ============================================================================

ALTER TABLE risk_intel_event ADD KEY idx_published_at (published_at);

-- 执行前确认（返回 0 行才需要执行上面的 ALTER）：
-- SELECT COUNT(*) FROM information_schema.statistics
-- WHERE table_schema = DATABASE()
--   AND table_name = 'risk_intel_event'
--   AND index_name = 'idx_published_at';

-- 执行后验证（应显示 type=range 或 index，key=idx_published_at，Extra 不含 Using filesort）：
-- EXPLAIN SELECT id, title, event_type, severity, published_at, url
-- FROM risk_intel_event
-- WHERE status IN ('RAW','NORMALIZED')
-- ORDER BY published_at DESC
-- LIMIT 8;
