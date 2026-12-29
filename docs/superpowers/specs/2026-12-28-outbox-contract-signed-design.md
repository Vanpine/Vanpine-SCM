# 合同签署事件本地消息事务表（Outbox）— 设计与运维说明

- 日期：2026-12-28
- 状态：已实施
- 适用形态：生产系统（非演示原型）
- 相关代码：交易域（`gsc-service-trade`）；交付域消费端零改动

---

## 1. 背景与目标

### 1.1 现状缺口

合同签署（状态变为 `signed`）后需要通知交付域生成首批交付单，但此前：

1. 合同确认事件的发送端**没有任何调用点**——签署完成后不会发消息，交付域永远不会被触发。
2. 原有发送方式是在业务事务内直接发 MQ，失败只打日志（异常被吞）；RabbitMQ 发送确认回调也只打 warn。
   一旦 broker 抖动或应用在事务提交后崩溃，事件永久丢失，交付单不生成。

### 1.2 目标

- 合同状态变为 `signed` 与事件落库**同库同事务**：要么都成功，要么都失败。
- broker 不可用不丢事件，自动重试；超过上限进入**失败终态**，由平台超管人工重放。
- 至少一次投递（at-least-once），重复由交付域消费端按 `contract_id` 幂等消化。
- 不引入新中间件（只用现有 MySQL + RabbitMQ + Redis 已足够）。

### 1.3 明确不做

- 不改造交付域消费端（已具备「不信任载荷 + 重查合同 + 按合同 ID 幂等」三件套）。
- 不让 Outbox 感知消费失败：发送成功（broker 确认）即标记已发送；消费失败由消费端
  3 次重试 + 死信队列处理，两层不叠加。
- 不引入 Debezium / Kafka / Spring Modulith。

---

## 2. 方案：Transactional Outbox

### 2.1 为什么不是其他方案

| 方案 | 问题 |
|---|---|
| 事务提交后直接发 | 进程崩溃 / broker 不可用即丢消息，无自动重试 |
| 事务内直接发 | 占着数据库事务等 MQ，失败回滚业务或吞异常丢消息 |
| Debezium CDC | 实时无轮询，但需多部署组件与 binlog 权限，不划算 |
| RabbitMQ 重试队列 | 只能兜消费失败，兜不住生产端丢消息 |

### 2.2 表结构

DDL 脚本：`gsc-service-trade/src/main/resources/db/2026-12-28-outbox-event.sql`

表名 `outbox_event`，放在交易域所在 MySQL 库（与合同表同库同事务）：

| 字段 | 说明 |
|---|---|
| id | 主键（雪花） |
| tenant_id | 租户（合同事件取买方租户） |
| event_type | 事件类型，如 `CONTRACT_SIGNED` |
| biz_key | 业务键，如 `contract:{合同ID}` |
| aggregate_id | 聚合根 ID（合同 ID） |
| event_id | 稳定事件唯一 ID（= MQ messageId，重试/重放不变） |
| payload | 事件载荷（JSON，复用现有合同确认载荷契约） |
| status | 0 待发送 / 1 发送中 / 2 已发送 / 3 失败终态 |
| retry_count | 已重试次数 |
| next_retry_time | 下次可发送时间（退避重排用） |
| last_error | 最后一次失败原因（截断 512 字符） |
| sent_time | 发送成功时间 |
| create_by | 创建人（触发签署的用户） |
| create_time / update_time / is_deleted | 项目必备字段 |

索引：

- `uk_event_id (event_id)`：事件唯一 ID 唯一约束
- `uk_biz_event (biz_key, event_type)`：同一业务事件只落一条（防重复签署写重）
- `idx_scan (status, next_retry_time, id)`：扫描领取按此顺序取批
- `idx_aggregate (aggregate_id)`：按合同查事件

### 2.3 状态机

```
0 待发送 ──领取──▶ 1 发送中 ──broker 确认──▶ 2 已发送
                      │
                      ├─ 发送失败 ─▶ 0 待发送（retry_count+1，按退避重排）
                      ├─ 失败达上限 ─▶ 3 失败终态（人工重放）
                      └─ 超过 2 分钟未更新（疑似崩溃）─▶ 回收为 0/3 并计一次重试
```

### 2.4 处理流程

1. **签署事务内写事件**（两条路径都会把状态变为 `signed`）：
   - 上传盖章件时对方已上传（上传接口直接把状态置为 `signed`）；
   - 确认盖章件接口（`pending_confirm → signed`）。
   两处都以**库内最新状态**为准判定是否已签署，再同事务插入一条待发送事件。
   唯一索引兜底幂等，重复写入静默忽略。
2. **扫描任务每 5 秒一轮**：
   - 回收卡死的发送中记录（超过 120 秒未更新）；
   - 短事务领取一批（最多 100 条）：`SELECT ... FOR UPDATE SKIP LOCKED` + 置为发送中，提交释放行锁；
   - 事务外逐条投递 MQ（messageId = 稳定 `event_id`，持久化消息）；
   - 等待 broker 发送确认（3 秒超时）并检查 mandatory 退回；确认成功才置已发送；
   - 失败：本条按退避重排/进失败终态，立即中断并释放剩余领取记录（不计重试），避免 broker 不可用时整批事件都被计一次失败。
3. **重试退避**（秒）：`10 → 60 → 300 → 1800 → 1800`，第 5 次失败进入失败终态。
4. **每日 03:30 清理**：分批物理删除 7 天前的已发送事件；失败终态事件永久保留。

### 2.5 多实例与并发

- 扫描领取使用 MySQL 8 的行级锁 `FOR UPDATE SKIP LOCKED` + 状态置为发送中：
  并发扫描的实例各自领取不同的行，同一条事件只会被一个实例投递。
  **不依赖 Redis 分布式锁**——Redis 故障时 Outbox 仍能正常投递。
- 卡死回收按一次重试计入，达到上限同样进入失败终态，避免毒消息无限循环。
- 清理任务分批物理删除，并发实例重复执行无副作用。
- 事件写入依赖 `uk_biz_event` / `uk_event_id` 唯一索引兜底，不依赖「先查后插」。

### 2.6 时间基准

退避时间、卡死阈值、清理截止时间全部使用**数据库 `NOW()`** 计算
（`DATE_ADD` / `DATE_SUB` / `TIMESTAMPDIFF`），避免应用服务器时区与数据库时区不一致导致判定偏移。

---

## 3. 常量与调参

全部在 `SystemConstants`：

| 常量 | 值 | 说明 |
|---|---|---|
| OUTBOX_SCAN_BATCH_SIZE | 100 | 单轮领取上限 |
| OUTBOX_MAX_RETRY | 5 | 最大失败次数，超限进失败终态 |
| OUTBOX_RETRY_BACKOFF_SECONDS | 10, 60, 300, 1800, 1800 | 第 N 次失败后的退避秒数 |
| OUTBOX_SENDING_TIMEOUT_SECONDS | 120 | 发送中卡死回收阈值 |
| OUTBOX_SENT_RETENTION_DAYS | 7 | 已发送事件保留天数 |
| OUTBOX_CLEANUP_BATCH_SIZE | 1000 | 清理单批条数 |
| OUTBOX_PENDING_ALERT_SECONDS | 60 | 待发送最老事件年龄告警阈值 |
| OUTBOX_ROUND_TIME_BUDGET_MILLIS | 30000 | 单轮投递时间预算，超时把剩余领取记录释放回待发送 |

扫描间隔在调度器上写死 `fixedDelay = 5000ms`（固定延迟，本轮结束再等 5 秒，不会重叠）。

---

## 4. 可观测性与告警

### 4.1 指标（Micrometer Gauge，经 `/actuator/metrics` 暴露）

| 指标 | 含义 |
|---|---|
| `gsc.outbox.events.pending` | 待发送事件数 |
| `gsc.outbox.events.sending` | 发送中事件数（正常应接近 0） |
| `gsc.outbox.events.failed` | 失败终态事件数（需人工重放） |
| `gsc.outbox.oldest.pending.seconds` | 待发送最老事件年龄（秒） |

指标值来自每轮扫描结束后的状态统计缓存，采集时不额外查库。
统计 SQL 使用标量子查询，每个子查询命中 `idx_scan` 的 `status` 前缀。

### 4.2 日志告警

- `failedCount > 0` → ERROR：`Outbox 存在失败终态事件，需平台超管人工重放`
- `oldestPendingSeconds > 60` → ERROR：`Outbox 待发送事件积压超阈值`
- 单条发送失败 → WARN（未达上限）/ ERROR（进入失败终态）
- 本轮汇总 INFO：`recovered / claimed / sent / failed / released`

### 4.3 人工重放与查询（平台超管专属）

接口前缀：`/api/admin/procurement/outbox`，权限：`@PreAuthorize("hasAuthority('*:*:*')")`（仅平台超管）。

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/admin/procurement/outbox` | 分页查询，支持 `status`、`eventType`、`bizKey`、`pageNum`、`pageSize` |
| GET | `/api/admin/procurement/outbox/stats` | 状态统计（含待发送最老事件时间/年龄） |
| POST | `/api/admin/procurement/outbox/{id}/replay` | 失败终态事件重放：重置为待发送并清空重试计数 |

重放为写操作，已记 `@AuditLog`（模块：消息补偿）。

### 4.4 排查 SQL（只读）

```sql
-- 失败终态事件
SELECT id, event_type, biz_key, retry_count, last_error, create_time, update_time
FROM outbox_event WHERE status = 3 ORDER BY id DESC LIMIT 50;

-- 积压的待发送事件
SELECT id, event_type, biz_key, retry_count, next_retry_time, create_time
FROM outbox_event WHERE status = 0 ORDER BY id ASC LIMIT 50;

-- 卡在发送中的事件（超过 2 分钟）
SELECT id, event_type, biz_key, update_time
FROM outbox_event WHERE status = 1 AND update_time < DATE_SUB(NOW(), INTERVAL 120 SECOND);
```

---

## 5. 执行步骤（上线）

1. 手工在 `gsc` 库执行 `2026-12-28-outbox-event.sql`（`CREATE TABLE IF NOT EXISTS`，可重复执行）。
   执行后验证：`SHOW CREATE TABLE outbox_event;` 应含 4 个索引。
2. 发布交易域服务（新增定时任务自动生效，无需改 Nacos 配置）。
3. 验证：
   - 签署一份测试合同 → 查询 `outbox_event` 应出现一条 `CONTRACT_SIGNED` 待发送事件，
     数秒内变为已发送（status=2，sent_time 非空）；
   - 交付域应生成首批交付单；
   - 查看 `/actuator/metrics/gsc.outbox.events.pending` 等指标可读。

> 本项目 DDL 不进 `gsc.sql`，各模块 SQL 放在各自 `src/main/resources/db/` 下由人工执行。

---

## 6. 已知边界与说明

- **清理为物理删除**：已发送事件属系统运行记录而非业务数据，保留 7 天后物理删除以控制表体积；
  失败终态永久保留。这一点与「业务表逻辑删除」规范不同，属有意的例外。
- **消费失败不在 Outbox 视野内**：消息一旦被 broker 确认即标记已发送；消费端重试 3 次失败后进死信队列
  `gsc-contract-confirmed.delivery.dlq`，需运维在管理台排查/重放。
- **顺序**：当前只有「合同签署」一种事件，同一合同只会有一条事件，无乱序问题；
  后续新增事件类型时按 id 顺序投递即可。
- **兼容性**：交换机 `gsc-contract-confirmed`、路由键 `contract`、队列
  `gsc-contract-confirmed.delivery`、载荷结构全部沿用，交付域消费端零改动。
- **顺带修复**：确认盖章件时校验对方盖章件改为读取 `*_key` 字段
  （上传接口只写 key，历史 URL 字段已不再写入；旧校验读 URL 字段会导致确认签署被误判为未上传）。
