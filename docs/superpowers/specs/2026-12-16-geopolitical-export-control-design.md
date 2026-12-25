# 地缘政治与出口管制风险检测、点到点航线规划 — 设计文档

- 日期：2026-12-16
- 状态：设计已确认，待转入实施计划
- 适用形态：生产系统（非演示原型）

---

## 1. 目标与定位

### 1.1 一句话

给任意一对起运港/目的港，判断这条运输链路是否触碰出口管制与地缘风险；触碰则搜索可行的替代路径，输出风险/时效/成本三个维度下的可选方案；方案由人确认后落为处置工单。

### 1.2 三个入口，一个引擎

| 入口 | 使用者 | 行为 |
|---|---|---|
| 路线规划页 | 采购员主动查询 | 选起运港、目的港、物项类别 → 直接得到候选路线与合规判定 |
| 发货单 | 发货环节 | 选起运港、目的港，保存时自动判定能否走 |
| 在途巡检 | 系统 | 管制清单更新或在途状态变化时重算，命中即推送预警 |

三者共用同一个判定引擎与同一张航线图。

### 1.3 产品定位声明

> 本能力为**辅助筛查工具**，输出的是风险提示与决策建议，不构成法律意见，也不自动拦截业务。任何管制命中结论均需人工复核确认。

这不是免责话术。出口管制的物项分类（ECCN）在法律上属于**出口方的自我归类行为**，系统无权代替企业作出归类结论。

### 1.4 明确不做

- 备选供应商推荐（复用现有匹配引擎，独立实现）
- 库存调拨（平台无库存域）
- 报关报检执行（只判风险，不执行）
- 实时轨迹合规（需接入 TMS/AIS，当前不具备，见 §16）

---

## 2. 现状缺口

| 缺口 | 证据 |
|---|---|
| 国家/地区不是一等属性 | `delivery` 仅有自由文本 `deliveryPlace`；匹配的地域过滤为 province/city 子串 |
| 无物项分类/ECCN/HS 编码 | `category`、`mainProducts` 全为自由文本，全仓无结构化编码 |
| 无港口/航线图 | 无 port 表、无航段模型、无距离数据 |
| 无出口管制能力 | 制裁走 OpenSanctions 实体名单（人/机构），与物项管制是两套体系；且仅入驻初审手动触发、仅精确名匹配、不做复查 |
| 风险模型单一 | `RiskType` 无管制/禁运类别，仅交付维度 |
| 应急处置是空壳 | `delivery_recovery_action.actionType` 有词表，但 `recommendation` 为用户手填文本，无算法 |
| 开题所述 `risk` 服务不存在 | 开题报告表 1 写 `platform / supplier / trade / delivery / risk`，代码实际为 `…/ai` |

---

## 3. 关键设计决策

| 决策 | 选择 | 理由 |
|---|---|---|
| 服务归属 | **新建 `gsc-service-risk`** | 与既定架构文档对齐；`gsc-service-delivery` 已 8.4k 行，不再膨胀；风险域边界独立 |
| 算法归属 | **判定与路径搜索在 Java 内** | 确定性、可测试、可复现；LLM 只做解释生成 |
| 海路距离 | **Eurostat 开源海运网络，离线批量计算** | 零费用、零运行时外部依赖；可显式表达咽喉管控（绕开苏伊士/红海） |
| 物项分类 | **ECCN 自我归类 + 人工确认，系统只做建议** | 物项归类是法律行为；系统给建议、人签字 |
| 规则数据 | **权威源导入 + 版本化 + 只追加** | 判定必须能事后复现 |
| 数据过期 | **过期即降级为 `unknown`** | 陈旧的合规数据比没有数据更危险 |
| 风险落库 | **复用 delivery 的 `delivery_risk`** | 复用既有分级、通知、工单链路；`delivery_risk` 属主仍是 delivery |

### 3.1 被否决的方案

| 方案 | 否决理由 |
|---|---|
| 扩展 `gsc-service-delivery` | 服务膨胀；既定架构中的 `risk` 服务落空 |
| 规则库与图搜索放 Python | 违反既定约束「AI 只做计算与生成、不持有业务事务」；规则库需事务与审计 |
| 大圆距离 × 校准系数估算海路 | **数学上不成立**：上海→鹿特丹大圆 ≈5,400 nm，真实海路 ≈10,500 nm，比值 1.95；亚洲区内比值约 1.1。单一系数无法适配 |
| 接商用路由 API（Searoutes 等） | 免费额度仅 7 天/100 次；正式使用 €400/月起，成本与收益不匹配 |
| 手工枚举航段 | 边权无物理依据，难以维护，新增港口即需人工补边 |
| 单目标 Dijkstra | 只给出一条路线，无法体现时效/成本/风险的取舍 |

---

## 4. 数据来源与可信度

| 数据 | 来源 | 更新方式 | 可信度 |
|---|---|---|---|
| 港口主数据 | UN/LOCODE + World Port Index | 定期导入 | 高（官方） |
| 海路距离 | Eurostat 海运网络（`searoute-core` / `searoute`） | 离线批量计算后落库 | 中高（见下） |
| 空运距离 | 大圆距离 | 计算 | 高（几何事实） |
| ECCN 管制规则 | 美国 EAR（eCFR 结构化数据）+ Commerce Country Chart | 定期抓取 + 版本化 | 高（法条原文） |
| 欧盟两用物项 | EU 2021/821 Annex I（EUR-Lex） | 定期抓取 + 版本化 | 高 |
| 中国两用物项 | 商务部出口管制清单 | 定期抓取 + 版本化 | 高 |
| 实体清单 | 美国 BIS Consolidated Screening List API | 定期抓取 | 高（与现有 OpenSanctions 互补） |

### 4.1 海路距离的精度边界

Eurostat 海运网络是基于海岸线、海峡与航道构建的图最短路。其 Python 移植版明确声明「用于可视化级路径生成，不用于实际航行导航」。

对本系统的用途（估算时效与成本、判断链路经过哪些中转国）而言足够，因为：

- 它避开陆地，能正确复现「绕苏伊士 / 绕好望角 / 绕巴拿马」的量级差异
- 它能返回所使用的咽喉点（passage），这正是合规判定需要的信息

不适用于：精确到小时级的航程承诺、实际运费报价。

**该局限必须在产品界面上显式标注**，不得包装为精确运价。

### 4.2 物项分类的合法性边界

出口管制的法定分类是 **ECCN**（如 `3A001`），判定规则是 **ECCN × Commerce Country Chart 列 → 是否需要许可证**。这是 EAR 的真实机制，比自由文本品类可靠得多。

但把商品归类到 ECCN 是**出口方的法律行为**。因此：

```
系统：从历史品类文本 + 商品描述，给出 ECCN 建议（附置信度与依据）
人：确认或修正，签字留痕
系统：未经确认的物项，一律判 unknown
```

**绝不自动归类后直接用于管制判定。**

---

## 5. 数据模型

新增 12 张表，前缀 `risk_`，落现有 MySQL 库。

### 5.1 主数据

**`risk_country`**

| 字段 | 说明 |
|---|---|
| `country_code` | ISO 3166-1 alpha-2 |
| `name_cn`, `name_en`, `region` | 名称与区域 |
| `risk_level` | low / medium / high / critical |
| `sanctioned` | 是否整体受制裁 |
| `overflight_restricted` | 是否限制飞越领空 |
| `source`, `updated_at` | 来源与更新时间 |

**`risk_port`**

| 字段 | 说明 |
|---|---|
| `unlocode` | UN/LOCODE |
| `name_cn`, `name_en`, `country_code` | 标识 |
| `lat`, `lng` | 坐标 |
| `mode` | sea / air / land |
| `is_hub` | 是否枢纽港（用于拓扑生成与改线候选） |
| `enabled` | 停用开关 |

**`risk_commodity_class`**

| 字段 | 说明 |
|---|---|
| `class_code` | 内部类目编码 |
| `name_cn`, `description` | 名称与说明 |
| `hs_prefix` | HS 章节前缀 |
| `eccn` | 对应 ECCN（可空） |
| `dual_use` | 是否两用物项 |

**`risk_category_mapping`**

| 字段 | 说明 |
|---|---|
| `raw_text` | 原始品类文本 |
| `class_code` | 映射类目 |
| `match_type` | exact / alias / ai_suggested / manual |
| `confidence` | 置信度 |
| `confirmed_by`, `confirmed_at` | **人工确认留痕；为空表示未确认** |

未确认的映射不得用于管制判定。

### 5.2 航线图

**`risk_route_segment`** — 有向航段

| 字段 | 说明 |
|---|---|
| `from_port_id`, `to_port_id` | 端点 |
| `mode` | sea / air / rail / road |
| `distance_nm` | 距离（海里）；海路由 Eurostat 海运网络计算 |
| `passages` | 该航段经过的咽喉点集合，如 `malacca,suez` |
| `transit_days` | 时效，由距离与方式换算 |
| `cost_index` | 相对成本指数 |
| `computed_at`, `engine_version` | 计算时间与引擎版本 |
| `auto_generated` | 是否程序生成 |
| `enabled` | 停用开关（人工否决不现实航段） |

`passages` 字段是本设计的关键：它让「红海不可通行时改走好望角」成为图上的一次重新搜索，而不是一段写死的逻辑。

### 5.3 规则版本与规则

**`risk_rule_version`**

| 字段 | 说明 |
|---|---|
| `id`, `source` | 版本标识与来源（US-EAR / EU-2021-821 / CN-MOFCOM） |
| `fetched_at`, `effective_from`, `effective_to` | 抓取时间与法条生效区间 |
| `record_count`, `checksum` | 记录数与内容校验和（用于识别无变化） |
| `status` | active / superseded / expired |

**只追加，不修改。** 每次导入生成新版本；`checksum` 相同则不新建版本。

**`risk_control_rule`**

| 字段 | 说明 |
|---|---|
| `rule_code` | 规则标识 |
| `version_id` | 所属规则版本 |
| `eccn` | 适用 ECCN（可空） |
| `class_code` | 适用内部类目（可空） |
| `origin_country`, `dest_country` | `*` 表示不限 |
| `transit_countries` | 途经国约束 |
| `control_type` | embargo / license_required / tariff_high / end_use_restricted |
| `requires_license` | 布尔 |
| `severity` | low / medium / high / critical |
| `hard_constraint` | 是否禁止通行 |
| **`legal_basis`** | 法条原文 |
| **`source_ref`** | 法条 URL / 条款编号 |
| `effective_from`, `effective_to` | 生效区间 |

### 5.4 判定与方案

**`risk_check_run`** — 不可变审计记录

| 字段 | 说明 |
|---|---|
| `id`, `subject_type`, `subject_id` | 主体（delivery 或 route_request） |
| `trigger_type` | `rule_update` / `scheduled` / `pre_ship` / `manual` / `route_plan` |
| `route_snapshot` | 判定所用链路快照（JSON） |
| `commodity_snapshot` | 物项归类快照（类目 / ECCN / 确认人） |
| `rule_version_id` | 所用规则版本 |
| `engine_version` | 引擎版本 |
| `verdict` | clear / hit / unknown |
| `unknown_reason` | 见 §7.2 |
| `risk_level` | low / medium / high |
| `matched_rule_ids`, `evidence` | 命中规则与判定依据 |
| `idempotency_key` | 幂等键 |

**该表只追加，永不更新。** 复现判定 = 用 `rule_version_id` + `route_snapshot` + `engine_version` 重算，结果必须一致。

**`risk_route_plan`**

| 字段 | 说明 |
|---|---|
| `id`, `run_id`, `plan_index` | 关联与序号 |
| `segments_json` | 航段序列 |
| `total_days`, `total_cost`, `risk_score` | 汇总指标 |
| `passages_used` | 使用的咽喉点 |
| `transited_countries` | 途经国家集合 |
| `pareto_rank` | Pareto 支配层级 |
| `feasible`, `infeasible_reason` | 可行性与原因 |
| `confirmed_by`, `confirmed_at` | 人工确认留痕 |

**`risk_review_queue`** — 人工复核队列

| 字段 | 说明 |
|---|---|
| `run_id`, `reason` | 关联与原因 |
| `sla_due_at` | 处理时限 |
| `assignee`, `resolved_at`, `resolution` | 处理结果 |

### 5.5 与 delivery 的边界

`delivery_risk` 与 `delivery_recovery_action` 的属主仍是 `gsc-service-delivery`。risk 服务通过 Feign 调用其内部接口写入，不跨服务直接写表。

`RiskType` 新增两个枚举值：`export_control`、`geopolitical_route`。

---

## 6. 航线图构建

### 6.1 流程

```
1. 导入港口主数据（UN/LOCODE + 坐标 + 模式）
2. 生成候选港口对：区域内全连通 + 跨区域经枢纽 + 真实高运量直航白名单 + 空港两两直连
3. 对每个候选港口对，用 Eurostat 海运网络计算真实海路距离与经过的咽喉点
4. 剔除不合理结果（距离超过阈值、无通路、与直线距离比值异常）
5. 换算 transit_days 与 cost_index，落 risk_route_segment
```

该流程为**离线批处理**，不参与运行时请求。

### 6.2 规模与复杂度

| 项 | 数量 |
|---|---|
| 港口（海运） | 约 200 |
| 空港 | 约 30 |
| 候选港口对 | 数万 |
| 落库航段 | 约 2,000–4,000 |
| 批处理耗时 | 分钟级（一次性） |

运行时：图在内存中加载，路径搜索为毫秒级，**无外部调用**。

### 6.3 时效与成本换算

```
transit_days = distance_nm / (航速节数 × 24) + 港口挂靠开销（每次挂靠固定小时数）
cost_index   = distance_nm × 每海里成本系数(mode) + 挂靠固定费
```

航速与系数为**可配置参数**，带版本号，变更需留痕。参数取值以公开航程数据校准，校准依据写入配置说明。

**不做「单一校准系数」**——海路距离已由海运网络给出真实值，无需再估算。

### 6.4 咽喉点管控

`passages` 字段使得以下场景成为图上的约束：

| 场景 | 实现 |
|---|---|
| 红海/苏伊士不可通行 | 禁用 `passages` 含 `suez` 的航段 → 自动改走好望角 |
| 巴拿马运河限行 | 禁用含 `panama` 的航段 |
| 某国领海/港口受限 | 禁用该国的港口节点 |

由管理员在「航线图管理」中操作，变更记入审计日志。

---

## 7. 判定引擎

### 7.1 输入

```
物项：已人工确认的 class_code / ECCN（未确认 → unknown）
链路：起运港 → 途经港序列 → 目的港，映射为途经国家集合
规则：指定 rule_version_id 的规则集
```

### 7.2 三值输出

| verdict | 触发条件 |
|---|---|
| `clear` | 所有输入齐备，规则库有覆盖，无命中 |
| `hit` | 命中至少一条规则，取 severity 最高者为结论 |
| `unknown` | 任一前置条件不满足 |

`unknown_reason` 枚举（必须明确写进结论，不允许笼统的"未知"）：

| 原因 | 含义 |
|---|---|
| `COMMODITY_NOT_CLASSIFIED` | 物项未归类或归类未确认 |
| `RULE_DATA_STALE` | 规则版本超过新鲜度阈值 |
| `RULE_DATA_NO_COVERAGE` | 规则库对 (物项, 目的国) 无覆盖 |
| `ROUTE_UNRESOLVED` | 起运港/目的港缺失，或图中无通路 |
| `ENGINE_ERROR` | 引擎异常 |

### 7.3 数据新鲜度策略

```
规则版本年龄 > 阈值（默认 7 天，可配置）
    → 所有判定强制 unknown(RULE_DATA_STALE)
    → 管理端全局横幅告警
    → 监控指标告警
```

陈旧的合规数据会产生虚假的安全感，因此**过期数据不得输出 `clear`**。

### 7.4 unknown 必须有出口

`unknown` 自动进入 `risk_review_queue`，设定 SLA（默认 4 小时）。超时未处理升级告警。

生产系统里「标红没人管」等于静默放行，因此必须有闭环。

---

## 8. 点到点航线规划

### 8.1 算法

```
输入：起运港、目的港、物项类别、排除项（国家/咽喉点/运输方式）
1. 在图上移除被排除的节点与航段（硬约束）
2. Yen 算法求 K 条最短路径（K = 10，按时效为第一代价）
3. 对 K 条候选做三维 Pareto 非支配筛选（风险 / 时效 / 成本）
4. 返回至多 3 条非支配方案 + 1 条基线（原最短时效路线，作为对照）
5. 对每条方案执行 §7 判定，标注可行性与命中规则
```

**为什么是 Yen + Pareto**：单条最短路只给一个答案，无法体现取舍。先求候选集再筛非支配解，用户看到的是「快 2 天但贵 18%」与「便宜但多绕一个国家」，而非一个不可协商的推荐。这是供应链决策的真实形态。

复杂度 O(K·n·(m + n·log n))，数千节点规模为毫秒级。

### 8.2 无解处理

所有路径均触碰硬约束时，返回空方案 + 明确原因（哪条约束导致无解），并给出可行的降级建议：

- 改换运输方式（海运转空运）
- 改换起运港/目的港
- 申请出口许可证后走原路线

**不得返回低质量或违规方案凑数。**

---

## 9. 可靠性与降级

| 场景 | 行为 |
|---|---|
| `gsc-service-risk` 不可用 | 业务主流程不受影响；判定记为 `unknown(ENGINE_ERROR)` 并进复核队列 |
| 规则数据过期 | 强制 `unknown(RULE_DATA_STALE)`，不输出 `clear` |
| 物项未归类 | `unknown(COMMODITY_NOT_CLASSIFIED)`，不自动归类 |
| 图中无通路 | `unknown(ROUTE_UNRESOLVED)` |
| 规则源抓取失败 | 保留当前版本，触发告警；连续失败超过阈值则触发过期策略 |
| LLM 超时 | 降级为模板文案；判定结论不受影响（LLM 不参与判定） |
| 路径搜索无解 | 返回空方案 + 原因 + 降级建议 |

### 9.1 幂等

- MQ 为至少一次投递
- 检测以 `idempotency_key = hash(subject_id + rule_version_id + route_snapshot + engine_version + commodity_snapshot)` 去重
- 相同键重复投递不产生新 `risk_check_run`

### 9.2 容错

| 依赖 | 策略 |
|---|---|
| 外部规则源 HTTP | 超时 + 重试（指数退避）+ 熔断 + 失败告警 |
| Feign 调 delivery/trade | 超时 + 熔断；失败计入 `ENGINE_ERROR` 并进复核队列 |
| 路径搜索 | 有超时上限，超时返回 `unknown(ENGINE_ERROR)` |

---

## 10. 安全与审计

| 项 | 要求 |
|---|---|
| 鉴权 | 全部经网关；`/internal/**` 网关层屏蔽 |
| 规则修改权限 | 独立权限点 `risk:rule:write`，**双人复核**后生效 |
| 方案确认 | 记录确认人与时间，写入 `audit_log` |
| 判定记录 | `risk_check_run` 只追加不可改，不可删除 |
| 数据留痕 | 每次规则导入记录来源、抓取时间、校验和、记录数 |
| 敏感信息 | 物项描述、交易对手信息按租户隔离 |

---

## 11. 可观测性

### 11.1 指标

| 指标 | 用途 |
|---|---|
| `risk_check_total{verdict, trigger}` | 检测量与三值分布 |
| `risk_unknown_ratio` | 未知率，健康度核心指标 |
| `risk_rule_data_age_days` | 规则数据新鲜度 |
| `risk_review_queue_backlog` / `risk_review_overdue` | 复核队列积压与超时 |
| `risk_route_plan_duration` | 路径规划耗时 |
| `risk_rule_fetch_failure_total` | 规则源抓取失败 |
| `risk_graph_edges_disabled` | 因管控被禁用航段数（异常波动有诊断价值） |

### 11.2 告警

- 规则数据年龄 > 阈值
- `unknown` 率突增
- 复核队列超 SLA
- 规则源连续抓取失败
- 路径规划 P95 超阈值

### 11.3 日志

结构化日志，全部携带 `run_id`，可把一次判定从入口到落库串起来。

---

## 12. 接口设计

### 12.1 对外（网关 `/api/risk/**`）

| 接口 | 用途 |
|---|---|
| `GET /api/risk/ports?keyword=&mode=` | 港口查询（下拉） |
| `GET /api/risk/countries` | 国家及风险等级 |
| `POST /api/risk/route/plan` | **点到点路线规划**（起运港、目的港、物项、排除项） |
| `POST /api/risk/check/{deliveryId}` | 对交付触发检测 |
| `GET /api/risk/runs/{subjectType}/{subjectId}` | 检测历史 |
| `GET /api/risk/runs/{runId}/plans` | 该次检测的候选方案 |
| `POST /api/risk/plans/{planId}/confirm` | 确认方案 → 写处置工单 |
| `GET /api/risk/health` | 规则数据新鲜度、引擎状态 |

### 12.2 管理端（`/api/admin/risk/**`，需 `risk:rule:write`）

| 接口 | 用途 |
|---|---|
| `POST /api/admin/risk/rules/import` | 触发规则导入 |
| `GET /api/admin/risk/rule-versions` | 版本列表与差异 |
| `GET /api/admin/risk/rules` | 规则查询 |
| `POST /api/admin/risk/segments/generate` | 重建航线图 |
| `GET /api/admin/risk/segments` | 航段列表与启停 |
| `POST /api/admin/risk/categories/confirm` | 确认物项归类 |
| `GET /api/admin/risk/review-queue` | 复核队列 |

### 12.3 内部（`/internal/risk/**`）

| 接口 | 调用方 |
|---|---|
| `POST /internal/risk/assess` | delivery 发货前检查 |
| `POST /internal/risk/replay` | 按指定规则版本重放判定（审计用） |

### 12.4 AI 工具

注册 `risk_check_delivery` 与 `risk_plan_route` 两个工具，使 AI 助手能回答「这单有没有管制风险」「上海到鹿特丹怎么走」并给出可点击的方案。

---

## 13. 前端

| 页面 | 内容 |
|---|---|
| **路线规划（新增）** | 起运港、目的港、物项类别、排除国家/咽喉点 → 方案卡片对比（时效/成本/风险/途经国/咽喉点）+ 合规标注 + 确认 |
| `ShipmentManagement.vue` | 发货表单增加起运港、目的港下拉（必选） |
| `RiskDetail.vue` | 「管制判定」区块：三值结论、命中规则、法条原文、`unknown_reason` 与处理建议；「改线方案」对比 |
| `RiskDashboard.vue` | 国家维度风险分布、unknown 率、规则数据新鲜度 |
| **规则库管理（新增）** | 版本列表与差异对比、规则查询、物项归类确认队列 |
| **航线图管理（新增）** | 航段列表、启停开关、咽喉点管控（如"禁用苏伊士"）、可视化 |

---

## 14. 测试

| 层次 | 内容 |
|---|---|
| 算法单测 | 三维边权、Pareto 支配判定、Yen 的 K 路径正确性（小图手工验算） |
| 判定单测 | 三值逻辑全分支、五种 `unknown_reason`、硬/软约束 |
| 图构建测试 | 距离计算结果对已知航线的校验（如上海→鹿特丹应在合理区间） |
| 一致性测试 | 同一输入 + 同一规则版本重放，判定结果必须完全一致 |
| 集成测试 | Feign 落库、MQ 事件驱动重算、规则导入全流程 |
| 故障注入 | risk 服务不可用、LLM 超时、规则源失败、图无解、规则过期 |
| 数据质量 | 规则版本校验和、航段距离异常检测、港口坐标有效性 |

---

## 15. 交付阶段

| 阶段 | 交付 | 退出标准 |
|---|---|---|
| M1 基础 | 服务脚手架、12 张表、港口主数据、规则版本机制 | 服务可注册、可部署、可查询空规则 |
| M2 航线图 | Eurostat 海运网络集成、航段批处理生成、咽喉点建模 | 已知主干航线的距离落在人工核对的合理区间 |
| M3 判定引擎 | 规则导入器（EAR/EU/CN）、三值判定、unknown 队列、新鲜度策略 | 重放一致性测试通过、五种 unknown_reason 全覆盖 |
| M4 规划 | Yen + Pareto、方案生成、LLM 解释 | 无解场景正确返回、Pareto 解通过手工验算 |
| M5 集成与前端 | Feign 落地、六个页面、AI 工具 | 端到端走通：发货 → 判定 → 命中 → 改线 → 确认 → 工单 |
| M6 上线准备 | 指标、告警、审计、压测、运维文档 | 告警可触发、审计可追溯、压测达标 |

---

## 16. 已知局限

| 局限 | 影响 | 缓解 |
|---|---|---|
| 无 TMS/AIS 接入 | 检测的是**计划路线**合规，不是实际轨迹 | 产品明确标注「计划路线筛查」；轨迹合规作为独立能力后续接入 |
| Eurostat 海运图为可视化级精度 | 时效估算存在偏差 | 界面标注为估算值；不用于承诺交期 |
| ECCN 归类依赖人工 | 归类未确认时全部 `unknown` | 提供 AI 建议 + 批量确认工作台；归类率作为运营指标 |
| 规则库覆盖受限于权威源结构 | 部分判例、临时管制可能未结构化 | 保留人工添加补充规则的通道，与权威版本分开标记 |
| 空运的飞越国判定简化 | 仅建模国家层面飞越限制，不建空中走廊 | 明确标注；后续可接入航线数据 |
| 处置建议不自动执行 | 全流程需人工确认 | 这是刻意的：合规决策不应自动执行 |

---

## 17. 与既有系统的关系

| 既有能力 | 关系 |
|---|---|
| OpenSanctions 实体筛查 | **互补不替代**：实体名单管「和谁做生意」，本设计管「运什么东西到哪去」 |
| `delivery_risk` 生命周期 | **复用**：新风险类型接入既有分级、通知、工单 |
| Open-Meteo 天气链路 | **并列**：同为外部风险信号，共用预警通道 |
| 智能匹配引擎 | **独立**：备选供应商推荐另行复用，不在本设计范围 |
| AI 助手 | **接入**：新增两个工具，可被对话调用 |
| 承运商域（仅有 RBAC 种子） | **不涉及**：独立缺口，另行处理 |
