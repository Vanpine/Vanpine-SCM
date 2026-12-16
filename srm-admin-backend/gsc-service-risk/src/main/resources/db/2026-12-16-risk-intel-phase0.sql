-- ============================================================
-- 地缘风险监控 Phase 0：8 张情报表 + 6 个免费数据源种子
-- 适用：MySQL 8.0+
-- 幂等：重复执行不会报错、不会产生重复数据（CREATE TABLE IF NOT EXISTS / INSERT ... WHERE NOT EXISTS）
-- 执行前请先备份：mysqldump <db> risk_intel_source risk_intel_event risk_intel_event_entity \
--   risk_intel_alert risk_intel_watchlist risk_intel_port risk_intel_chokepoint risk_intel_digest > risk_intel.bak.sql
--
-- 字段口径来自《GSC 地缘政治与大国博弈实时监控能力规格》§7.1：
--   event_type / status 用 VARCHAR + Java 枚举而非 MySQL 原生 ENUM，与仓库既有
--   risk_type / risk_status 写法一致，新增枚举值不需要 ALTER TABLE。
-- 公共字段（tenant_id/create_time/update_time/is_deleted）按 CLAUDE.md §4 统一补齐；
-- 情报源与事件为平台级数据（tenant_id=0），租户隔离在订阅/告警侧（watchlist/alert）生效。
-- ============================================================

-- 1) 数据源配置
CREATE TABLE IF NOT EXISTS risk_intel_source (
    id                BIGINT       NOT NULL COMMENT '主键（雪花ID；种子数据用 1-6）',
    tenant_id         BIGINT       NOT NULL DEFAULT 0 COMMENT '租户ID，0=平台级公共源',
    source_code       VARCHAR(64)  NOT NULL COMMENT '源编码：gdelt/gdacs/federal_register/ofac/opensanctions/un',
    source_name       VARCHAR(128) NOT NULL COMMENT '源名称',
    source_type       VARCHAR(32)  NOT NULL COMMENT '源类型：NEWS/DISASTER/POLICY/SANCTION',
    base_url          VARCHAR(512) NOT NULL COMMENT '源地址（与 YML 配置同源，便于排查）',
    enabled           TINYINT(1)   NOT NULL DEFAULT 1 COMMENT '是否启用',
    min_interval_ms   INT          NOT NULL DEFAULT 5000 COMMENT '最小请求间隔（毫秒），限频真实生效口径',
    last_cursor       VARCHAR(255) NULL COMMENT '增量游标（如名单版本/上次发布时间）',
    last_fetched_at   DATETIME     NULL COMMENT '上次采集时间',
    last_success_at   DATETIME     NULL COMMENT '上次成功时间',
    last_status       VARCHAR(16)  NULL COMMENT '上次结果：SUCCESS/FAILED/SKIPPED',
    last_error        VARCHAR(500) NULL COMMENT '上次失败原因（截断，不含密钥）',
    success_count     INT          NOT NULL DEFAULT 0 COMMENT '累计成功轮次',
    failure_count     INT          NOT NULL DEFAULT 0 COMMENT '累计失败轮次',
    create_time       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    is_deleted        TINYINT(1)   NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_source_code (source_code)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='地缘情报数据源配置';

-- 2) 归一化地缘事件（规格 §7.1 核心字段 + 合并溯源）
CREATE TABLE IF NOT EXISTS risk_intel_event (
    id             BIGINT        NOT NULL COMMENT '主键（雪花ID）',
    tenant_id      BIGINT        NOT NULL DEFAULT 0 COMMENT '租户ID，0=平台级公共事件',
    source_id      BIGINT        NOT NULL COMMENT '来源ID -> risk_intel_source.id',
    external_id    VARCHAR(255)  NOT NULL COMMENT '源内唯一标识（入库幂等键之一）',
    dedup_hash     VARCHAR(32)   NOT NULL COMMENT 'SimHash 64 位指纹（16 位十六进制）',
    title          VARCHAR(512)  NOT NULL COMMENT '标题',
    summary        TEXT          NULL COMMENT '摘要',
    url            VARCHAR(1024) NOT NULL COMMENT '原文链接（强制非空）',
    evidence_quote TEXT          NULL COMMENT '原文引用（抽取依据，Phase 1 由 Python 回填）',
    published_at   DATETIME      NULL COMMENT '源发布时间（源未提供时回填采集时间）',
    fetched_at     DATETIME      NOT NULL COMMENT '采集时间',
    event_type     VARCHAR(32)   NOT NULL COMMENT '事件类型：POLICY/SANCTION/EXPORT_CONTROL/TARIFF/CONFLICT/ROUTE_DISRUPTION/PORT_CONGESTION/WEATHER/OTHER',
    severity       INT           NOT NULL DEFAULT 0 COMMENT '严重度 0-100（Phase 0 为源信号基线，Phase 1 由抽取服务覆盖）',
    confidence     DECIMAL(4, 3) NOT NULL DEFAULT 0.000 COMMENT '置信度 0-1',
    countries      JSON          NULL COMMENT '涉及国家/地区',
    actors         JSON          NULL COMMENT '涉及行为体',
    hs_codes       JSON          NULL COMMENT '受影响 HS 码',
    routes         JSON          NULL COMMENT '受影响航线',
    ports          JSON          NULL COMMENT '受影响港口',
    status         VARCHAR(16)   NOT NULL DEFAULT 'RAW' COMMENT '状态：RAW/NORMALIZED/MERGED/DISCARDED',
    merged_into_id BIGINT        NULL COMMENT 'SimHash 相似合并指向的主事件ID（status=MERGED 时有值）',
    create_time    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    is_deleted     TINYINT(1)    NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_source_external (source_id, external_id),
    KEY idx_dedup_hash (dedup_hash),
    KEY idx_fetched_at (fetched_at),
    KEY idx_type_fetched (event_type, fetched_at),
    KEY idx_merged_into (merged_into_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='归一化地缘风险事件';

-- 3) 事件与业务实体关联（暴露映射，Phase 2 写入）
CREATE TABLE IF NOT EXISTS risk_intel_event_entity (
    id             BIGINT       NOT NULL COMMENT '主键（雪花ID）',
    tenant_id      BIGINT       NOT NULL DEFAULT 0 COMMENT '租户ID',
    event_id       BIGINT       NOT NULL COMMENT '事件ID -> risk_intel_event.id',
    entity_type    VARCHAR(32)  NOT NULL COMMENT '实体类型：SUPPLIER/ORDER/ROUTE/PORT/HS_CODE/COUNTRY',
    entity_id      VARCHAR(64)  NOT NULL COMMENT '实体业务ID（供应商ID/交付单ID/航线码/港口码/HS码/国家码）',
    entity_name    VARCHAR(255) NULL COMMENT '实体展示名（快照，避免跨域回查）',
    match_dimension VARCHAR(32) NULL COMMENT '命中维度：DIRECT/COUNTRY/ROUTE/PORT/HS_CODE/INDUSTRY/GLOBAL',
    create_time    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    is_deleted     TINYINT(1)   NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_event_entity (event_id, entity_type, entity_id),
    KEY idx_entity (entity_type, entity_id),
    KEY idx_tenant_event (tenant_id, event_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='风险事件与供应商/订单/航线/港口/品类的暴露关联';

-- 4) 告警记录（Phase 2 生成；唯一键保证同一租户同一事件只告警一次）
CREATE TABLE IF NOT EXISTS risk_intel_alert (
    id              BIGINT       NOT NULL COMMENT '主键（雪花ID）',
    tenant_id       BIGINT       NOT NULL DEFAULT 0 COMMENT '租户ID',
    event_id        BIGINT       NOT NULL COMMENT '事件ID -> risk_intel_event.id',
    digest_id       BIGINT       NULL COMMENT '日报ID -> risk_intel_digest.id（MEDIUM 及以下可走日报）',
    alert_level     VARCHAR(16)  NOT NULL COMMENT '告警等级：HIGH/MEDIUM/LOW',
    score           INT          NOT NULL DEFAULT 0 COMMENT '评分 0-100（规格 §10.2）',
    title           VARCHAR(512) NOT NULL COMMENT '告警标题',
    message         TEXT         NULL COMMENT '告警正文（必须含证据链接与置信度）',
    status          VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT '状态：PENDING/SENT/FAILED/READ',
    notify_channels VARCHAR(255) NULL COMMENT '通知渠道：站内信/邮件/SSE',
    notified_at     DATETIME     NULL COMMENT '推送完成时间',
    create_time     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    is_deleted      TINYINT(1)   NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_tenant_event (tenant_id, event_id),
    KEY idx_tenant_level (tenant_id, alert_level, create_time),
    KEY idx_status (status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='地缘风险告警记录';

-- 5) 租户订阅配置
CREATE TABLE IF NOT EXISTS risk_intel_watchlist (
    id              BIGINT       NOT NULL COMMENT '主键（雪花ID）',
    tenant_id       BIGINT       NOT NULL DEFAULT 0 COMMENT '租户ID',
    watch_name      VARCHAR(128) NOT NULL COMMENT '订阅名称',
    keywords        JSON         NULL COMMENT '关注关键词',
    countries       JSON         NULL COMMENT '关注国家/地区（ISO2 列表）',
    hs_codes        JSON         NULL COMMENT '关注 HS 码',
    routes          JSON         NULL COMMENT '关注航线',
    min_severity    INT          NOT NULL DEFAULT 50 COMMENT '最低触发严重度',
    notify_channels JSON         NULL COMMENT '通知渠道配置',
    enabled         TINYINT(1)   NOT NULL DEFAULT 1 COMMENT '是否启用',
    create_time     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    is_deleted      TINYINT(1)   NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_tenant_enabled (tenant_id, enabled)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='租户地缘风险订阅配置';

-- 6) 港口基础数据
CREATE TABLE IF NOT EXISTS risk_intel_port (
    id             BIGINT        NOT NULL COMMENT '主键（雪花ID）',
    tenant_id      BIGINT        NOT NULL DEFAULT 0 COMMENT '租户ID，0=平台级公共数据',
    port_code      VARCHAR(16)   NOT NULL COMMENT '港口代码（UN/LOCODE，如 CNSHA）',
    port_name      VARCHAR(128)  NOT NULL COMMENT '港口名称',
    country_code   VARCHAR(8)    NULL COMMENT '国家/地区代码（ISO2）',
    region         VARCHAR(64)   NULL COMMENT '所属区域',
    latitude       DECIMAL(9, 6) NULL COMMENT '纬度',
    longitude      DECIMAL(9, 6) NULL COMMENT '经度',
    risk_level     VARCHAR(16)   NOT NULL DEFAULT 'NONE' COMMENT '当前风险等级：NONE/LOW/MEDIUM/HIGH',
    risk_updated_at DATETIME     NULL COMMENT '风险等级更新时间',
    create_time    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    is_deleted     TINYINT(1)    NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_port_code (port_code),
    KEY idx_country (country_code)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='港口基础数据与风险等级';

-- 7) 关键通道基础数据
CREATE TABLE IF NOT EXISTS risk_intel_chokepoint (
    id               BIGINT        NOT NULL COMMENT '主键（雪花ID）',
    tenant_id        BIGINT        NOT NULL DEFAULT 0 COMMENT '租户ID，0=平台级公共数据',
    chokepoint_code  VARCHAR(32)   NOT NULL COMMENT '通道代码（如 MALACCA/HORMUZ/SUEZ/RED_SEA）',
    chokepoint_name  VARCHAR(128)  NOT NULL COMMENT '通道名称',
    region           VARCHAR(64)   NULL COMMENT '所属区域',
    latitude         DECIMAL(9, 6) NULL COMMENT '纬度',
    longitude        DECIMAL(9, 6) NULL COMMENT '经度',
    description      VARCHAR(500)  NULL COMMENT '通道说明',
    risk_level       VARCHAR(16)   NOT NULL DEFAULT 'NONE' COMMENT '当前风险等级：NONE/LOW/MEDIUM/HIGH',
    risk_updated_at  DATETIME      NULL COMMENT '风险等级更新时间',
    create_time      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    is_deleted       TINYINT(1)    NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_chokepoint_code (chokepoint_code)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='海峡/运河等关键通道基础数据';

-- 8) 每日汇总（日报，规格 §11.4 数据来源）
CREATE TABLE IF NOT EXISTS risk_intel_digest (
    id             BIGINT       NOT NULL COMMENT '主键（雪花ID）',
    tenant_id      BIGINT       NOT NULL DEFAULT 0 COMMENT '租户ID，0=平台级全局日报',
    digest_date    DATE         NOT NULL COMMENT '汇总日期（自然日，Asia/Shanghai）',
    total_events   INT          NOT NULL DEFAULT 0 COMMENT '事件总数（不含 MERGED/DISCARDED）',
    high_count     INT          NOT NULL DEFAULT 0 COMMENT 'HIGH 事件数（severity >= 75）',
    medium_count   INT          NOT NULL DEFAULT 0 COMMENT 'MEDIUM 事件数（50-74）',
    low_count      INT          NOT NULL DEFAULT 0 COMMENT 'LOW 事件数（< 50）',
    source_count   INT          NOT NULL DEFAULT 0 COMMENT '有产出的数据源数量',
    type_counts    JSON         NULL COMMENT '按事件类型计数',
    country_counts JSON         NULL COMMENT '按国家/地区计数',
    top_events     JSON         NULL COMMENT '重点事件（含原文链接与严重度）',
    summary        TEXT         NULL COMMENT '中文摘要（供页面/助手直接展示）',
    generated_at   DATETIME     NOT NULL COMMENT '生成时间',
    create_time    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    is_deleted     TINYINT(1)   NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_tenant_digest_date (tenant_id, digest_date)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='地缘风险每日汇总';

-- ============================================================
-- 种子：六个免费数据源（id 固定 1-6，避免与雪花ID冲突；地址与 application.yml 保持一致）
-- 运行期按 source_code 查找，id 仅用于事件外键稳定
-- ============================================================
INSERT INTO risk_intel_source (id, source_code, source_name, source_type, base_url, min_interval_ms)
SELECT 1, 'gdelt', 'GDELT 2.0 DOC API', 'NEWS', 'https://api.gdeltproject.org/api/v2/doc/doc', 5000 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM risk_intel_source WHERE source_code = 'gdelt');

INSERT INTO risk_intel_source (id, source_code, source_name, source_type, base_url, min_interval_ms)
SELECT 2, 'gdacs', 'GDACS 全球灾害预警 RSS', 'DISASTER', 'https://www.gdacs.org/xml/rss.xml', 5000 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM risk_intel_source WHERE source_code = 'gdacs');

INSERT INTO risk_intel_source (id, source_code, source_name, source_type, base_url, min_interval_ms)
SELECT 3, 'federal_register', 'US Federal Register API', 'POLICY',
       'https://www.federalregister.gov/api/v1/documents.json', 10000 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM risk_intel_source WHERE source_code = 'federal_register');

INSERT INTO risk_intel_source (id, source_code, source_name, source_type, base_url, min_interval_ms)
SELECT 4, 'ofac', 'OFAC SDN CSV', 'SANCTION',
       'https://sanctionslistservice.ofac.treas.gov/api/PublicationPreview/exports/SDN.CSV', 10000 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM risk_intel_source WHERE source_code = 'ofac');

INSERT INTO risk_intel_source (id, source_code, source_name, source_type, base_url, min_interval_ms)
SELECT 5, 'opensanctions', 'OpenSanctions datasets', 'SANCTION',
       'https://data.opensanctions.org/datasets/latest/sanctions/index.json', 10000 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM risk_intel_source WHERE source_code = 'opensanctions');

INSERT INTO risk_intel_source (id, source_code, source_name, source_type, base_url, min_interval_ms)
SELECT 6, 'un', 'UN Security Council Consolidated List XML', 'SANCTION',
       'https://scsanctions.un.org/resources/xml/en/consolidated.xml', 10000 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM risk_intel_source WHERE source_code = 'un');

-- 校验：8 张表 + 6 个源
SELECT id, source_code, source_type, enabled FROM risk_intel_source WHERE is_deleted = 0 ORDER BY id;
