-- ============================================================================
-- 2026-12-28 本地消息事务表（Outbox）
--
-- 背景：
--   合同签署（状态变为 signed）后需要可靠地把「合同确认」事件投递到 RabbitMQ，
--   由交付域消费生成首批交付单。此前是事务内直接发 MQ：broker 抖动或应用在提交后
--   崩溃，事件就永久丢失（失败只打日志），交付单不会生成。
--
-- 方案：
--   本地事务表（Transactional Outbox）：签署事务内同库写入待发送事件，定时任务
--   扫描并投递；失败按退避重试，超过最大次数进入失败终态，由平台超管人工重放。
--   至少一次投递（at-least-once），重复由交付域消费端按 contract_id 幂等消化。
--
-- 状态机：
--   0 待发送  →  1 发送中  →  2 已发送
--                    ↓ 发送失败
--              回到 0（退避重排）或 3 失败终态（超过最大重试次数）
--   发送中超过阈值未更新视为卡死，回收为待发送并计一次重试
--
-- 索引：
--   uk_event_id  事件唯一 ID = MQ messageId，消费端幂等与人工排查依据
--   uk_biz_event 业务键 + 事件类型，保证同一业务事件只落一条（防重复签署写重）
--   idx_scan     (status, next_retry_time, id) 扫描领取按此顺序取批
--   idx_aggregate 按聚合根（合同）查事件
--
-- 影响面：新增表，不改存量表结构。
-- 执行方式：手工在 gsc 库执行（本项目 DDL 不进 gsc.sql）。
-- 幂等性：CREATE TABLE IF NOT EXISTS，重复执行安全。
-- ============================================================================

CREATE TABLE IF NOT EXISTS outbox_event (
    id              BIGINT       NOT NULL COMMENT '主键（雪花）',
    tenant_id       BIGINT       NOT NULL DEFAULT 0 COMMENT '租户ID（合同取买方租户）',
    event_type      VARCHAR(64)  NOT NULL COMMENT '事件类型，如 CONTRACT_SIGNED',
    biz_key         VARCHAR(128) NOT NULL COMMENT '业务键，如 contract:{合同ID}',
    aggregate_id    BIGINT       DEFAULT NULL COMMENT '聚合根ID（合同ID）',
    event_id        VARCHAR(128) NOT NULL COMMENT '事件唯一ID = MQ messageId（重试不变）',
    payload         JSON         NOT NULL COMMENT '事件载荷（JSON）',
    status          TINYINT      NOT NULL DEFAULT 0 COMMENT '0待发送 1发送中 2已发送 3失败终态',
    retry_count     INT          NOT NULL DEFAULT 0 COMMENT '已重试次数',
    next_retry_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '下次可发送时间',
    last_error      VARCHAR(512) DEFAULT NULL COMMENT '最后一次失败原因（截断）',
    sent_time       DATETIME     DEFAULT NULL COMMENT '发送成功时间',
    create_by       BIGINT       DEFAULT NULL COMMENT '创建人（触发签署的用户）',
    create_time     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    is_deleted      TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (id),
    UNIQUE KEY uk_event_id (event_id),
    UNIQUE KEY uk_biz_event (biz_key, event_type),
    KEY idx_scan (status, next_retry_time, id),
    KEY idx_aggregate (aggregate_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '本地消息事务表（Outbox）';

-- 执行后验证（应返回 outbox_event 表结构，含 4 个索引）：
-- SHOW CREATE TABLE outbox_event;
-- SHOW INDEX FROM outbox_event;
