# gsc-service-risk · 地缘风险情报域（Phase 0）

负责「外部地缘信号 → 事件入库 → 每日汇总 + 查询/概览」，服务端口 `3086`。
对外提供管理端查询接口 `/api/admin/risk-intel/**`，内部提供 `/internal/risk-intel/overview` 给工作台聚合。

```
外部源 → 采集器（限频/退避/解析） → 入库服务（SimHash 合并 + 唯一键幂等）
                                        ↓
                                  risk_intel_event
                                        ↓
                              每日 08:30 日报 → risk_intel_digest
```

## 1. 建表脚本

`src/main/resources/db/2026-12-16-risk-intel-phase0.sql`（MySQL 8.0+，可重复执行）

> 仓库的 `srm-admin-backend/deploy/` 与 `/sql/**` 在 `srm-admin-backend/.gitignore` 中被忽略，
> 迁移脚本放在这里才能随代码一起评审与交付；命名沿用既有 `YYYY-MM-DD-描述.sql` 约定。
> 上线时把该文件按既有流程执行到目标库即可。

| 表 | 用途 | 本阶段是否写入 |
|---|---|---|
| `risk_intel_source` | 数据源配置与采集状态 | ✅ 读 + 状态回写 |
| `risk_intel_event` | 归一化地缘事件 | ✅ 写入 |
| `risk_intel_event_entity` | 事件↔供应商/订单/航线暴露关联 | ❌（Phase 2） |
| `risk_intel_alert` | 告警记录 | ❌（Phase 2） |
| `risk_intel_watchlist` | 租户订阅 | ❌（Phase 1/2） |
| `risk_intel_port` | 港口基础数据 | ❌（后续） |
| `risk_intel_chokepoint` | 关键通道数据 | ❌（后续） |
| `risk_intel_digest` | 每日汇总 | ✅ upsert |

事件核心字段按规格 §7.1；`event_type`/`status` 用 VARCHAR + Java 枚举（与仓库既有
`risk_type`/`risk_status` 写法一致，新增枚举值不需要 `ALTER TABLE`）。
相对 §7.1 新增两列：`merged_into_id`（相似合并指向的主事件）与 `tenant_id`（公共字段规范）。

## 2. 数据源（均无需 key）

> 制裁名单类源（`ofac` / `opensanctions` / `un`）已于 2026-12-26 下线（见
> `db/2026-12-26-risk-intel-disable-sanction-sources.sql`），现行采集为 GDELT、GDACS、
> Federal Register 与三个 RSS 新闻源；下表保留历史记录。

| 源编码 | 地址 | 周期 | 解析到的字段 |
|---|---|---|---|
| `gdelt` | `https://api.gdeltproject.org/api/v2/doc/doc` | 15 分钟 | `external_id`=文章 URL、`title`、`url`、`published_at`=seendate、`countries`=sourcecountry、`actors`=domain/lang |
| `gdacs` | `https://www.gdacs.org/xml/rss.xml` | 15 分钟 | `external_id`=guid、`title`、`summary`=description+severity、`url`=link、`published_at`=pubDate、`countries`=gdacs:country、`severity`←alertlevel（Red 90 / Orange 70 / Green 40） |
| `federal_register` | `https://www.federalregister.gov/api/v1/documents.json` | 30 分钟 | `external_id`=document_number、`title`、`summary`=abstract、`url`=html_url、`published_at`=publication_date、`actors`=agencies+type、`countries`=US |
| `ofac` | `https://sanctionslistservice.ofac.treas.gov/api/PublicationPreview/exports/SDN.CSV` | 60 分钟 | `external_id`=ent_num、`title`=SDN_Name、`summary`=Program+Type+Remarks、`url`=OFAC Details.aspx?id=ent_num、`actors`=Program/Type |
| `opensanctions` | `https://data.opensanctions.org/datasets/latest/sanctions/index.json` → `targets.simple.csv` | 60 分钟 | `external_id`=实体 id、`title`=name、`url`=实体页、`published_at`=last_change、`countries`=countries、`actors`=schema+program_ids |
| `un` | `https://scsanctions.un.org/resources/xml/en/consolidated.xml` | 60 分钟 | `external_id`=DATAID、`title`=姓名、`summary`=名单类型+参考号、`published_at`=LISTED_ON、`countries`=NATIONALITY、`actors`=UN_LIST_TYPE |

限频（`gsc.risk-intel.sources.*.min-interval-millis`）：GDELT/GDACS 5000ms，其余 10000ms。
限频器对**每次 HTTP 请求（含重试）**生效；GDELT 429 按 5s→10s→20s…（封顶 60s）指数退避。

## 3. 去重与幂等

1. **幂等**：`uk_source_external(source_id, external_id)` + `INSERT IGNORE`。采集重放、多实例并发都只落一行。
2. **相似合并**：64 位 SimHash 指纹（`dedup_hash`），与 24 小时窗口内主事件比较，
   汉明距离 ≤ `simhash-hamming-distance`（默认 5 ≈ 相似度 0.92）判为同一事件 →
   `status=MERGED` + `merged_into_id` 指向主事件。保留这行是为了 Phase 1 的「多源印证」升级系数。
   - **制裁名单类源（`source_type=SANCTION`）不做相似合并**：名单条目是已核实的登记项
     （ent_num / DATAID 唯一），按名称相似合并会把两条不同的被制裁主体错误地并成一条。
   - 候选集用 8×8 位分块倒排（鸽巢原理），避免窗口内 O(n²) 比较。

> 单轮被 `max-records-per-run` 截断时**不推进游标**，下一轮继续补剩余增量，
> 不会因为游标前进而永久漏数据（截断条数会打 WARN）。

## 4. 每日汇总

`RiskIntelDigestScheduler` 每日 08:30 生成**前一天**的汇总（Redis 锁 + 幂等 upsert）：
分级计数（HIGH ≥75 / MEDIUM 50-74 / LOW <50）、类型/国家分布、重点事件（含原文链接）、中文摘要。
统计只计入 `RAW`/`NORMALIZED`，`MERGED`/`DISCARDED` 不计，避免同事件被多源重复计数。

## 5. 本阶段与规格的刻意偏离

| 项 | 规格 | 本阶段做法 | 原因 |
|---|---|---|---|
| 向量去重 | §9.2 SimHash + Milvus，相似度 ≥0.92 | 仅 SimHash，距离 ≤5（≈0.92） | Milvus 要等 Phase 1 抽取出长文本后才有意义；本阶段不引入向量库 |
| 严重度 | §9.1 LLM 抽取给出 severity/confidence | 采集端按源信号给基线值 | 抽取服务属 Phase 1 |
| 对外接口 | §11 事件查询/订阅/日报/SSE | 不实现，只落库 | PR 1 范围 |
| 制裁名单语义 | 名单为「状态」而非「事件」 | 每条名单实体转一条 SANCTION 事件，首轮全量回填，后续靠幂等增量 | 满足「每天 ≥20 条事件」与 Phase 1 供应商匹配所需 |
| UN 原文链接 | 每条事件带原文链接 | 统一指向官方 consolidated 名单页 | UN 的 XML 不提供逐条实体页面，不伪造深链 |
| event_type/status | MySQL ENUM | VARCHAR(32) + Java 枚举 | 与仓库既有枚举字段写法一致，避免 ALTER TABLE |

## 6. 本地验证

```bash
# 仅本模块（含依赖模块编译）
mvn -pl gsc-service-risk -am -DskipTests compile
# 单测（全部使用本地样本，不打外网）
mvn -pl gsc-service-risk -am test
```

单测覆盖：各采集器解析（本地样本）、SimHash 距离/索引、限频与指数退避、入库幂等与合并、
日报统计与幂等落库、采集锁与失败隔离、`application.yml` 配置绑定自检。
