-- ============================================================================
-- 2026-12-26 地缘风险：新增 RSS 新闻源（GDELT 的稳定替代）
--
-- 背景：
--   GDELT DOC API 对本服务出口 IP 有未公开的请求配额，用超后长时间返回 429
--   （实测静默 6 分钟不恢复；从阿里云服务器侧打同样 429），无法作为稳定新闻来源。
--   改用航运/供应链垂直媒体的 RSS —— 无配额、单次 1~3 秒、内容丰富且有中文价值。
--
-- 选型实测（本地 + 阿里云服务器双侧验证）：
--   gCaptain           1.3s / 12 条  ✅
--   Supply Chain Dive  3.2s / 10 条  ✅
--   Hellenic Shipping  1.4s / 20 条  ✅
--   UN News            服务器侧 0 条  跨区域内容不一致，排除
--   BBC / AlJazeera    25s 超时       网络不可达，排除
--
-- 影响面：
--   仅新增配置行，不改表结构。采集器按 source_code 找到对应行写 source_id，
--   缺失该行会导致采集时无法定位来源、事件入库失败。
--
-- 执行方式：手工在 gsc 库执行（本项目 DDL 不进 gsc.sql）。
-- 幂等性：WHERE NOT EXISTS 判重，重复执行安全。
-- ============================================================================

INSERT INTO risk_intel_source (id, tenant_id, source_code, source_name, source_type, base_url, enabled, min_interval_ms)
SELECT 7, 0, 'gcaptain', 'gCaptain 航运新闻', 'NEWS', 'https://gcaptain.com/feed/', 1, 10000 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM risk_intel_source WHERE source_code = 'gcaptain');

INSERT INTO risk_intel_source (id, tenant_id, source_code, source_name, source_type, base_url, enabled, min_interval_ms)
SELECT 8, 0, 'supplychaindive', 'Supply Chain Dive', 'NEWS', 'https://www.supplychaindive.com/feeds/news/', 1, 10000 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM risk_intel_source WHERE source_code = 'supplychaindive');

INSERT INTO risk_intel_source (id, tenant_id, source_code, source_name, source_type, base_url, enabled, min_interval_ms)
SELECT 9, 0, 'hellenicshipping', 'Hellenic Shipping News', 'NEWS', 'https://www.hellenicshippingnews.com/feed/', 1, 10000 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM risk_intel_source WHERE source_code = 'hellenicshipping');

-- 执行后验证（应返回 9 行，其中 7/8/9 为本次新增）：
-- SELECT id, source_code, source_name, source_type, enabled FROM risk_intel_source ORDER BY id;
