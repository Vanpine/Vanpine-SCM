package cn.greensmartplanet.gsc.common.constant;

/**
 * 系统常量类 — 存放项目中所有不会变的"固定值"
 * 比如：平台超管的ID是0、JWT过期时间是2小时、密码最多输错5次 等等
 *
 * @author gsc
 */
public final class SystemConstants {

    /**
     * 平台租户的 id，对应 tenant 表 id=1（种子数据手动指定）
     */
    public static final Long PLATFORM_TENANT_ID = 1L;
    /**
     * 超级管理员角色编码 — 只有平台超管才有这个角色
     */
    public static final String ROLE_SUPER_ADMIN = "SUPER_ADMIN";
    /**
     * 超级管理员通配权限码 — 拥有它即拥有全部权限（前端守卫据此放行平台超管）
     */
    public static final String PERM_SUPER_ADMIN_WILDCARD = "*:*:*";
    /**
     * 企业管理员角色编码 — 每个企业租户的第一个用户就是这个角色
     */
    public static final String ROLE_TENANT_ADMIN = "TENANT_ADMIN";
    /**
     * 尽调预审角色 — 入驻后尚未尽调通过，只能进尽调页
     */
    public static final String ROLE_DUE_DILIGENCE = "DUE_DILIGENCE";
    /**
     * 事务所角色 — 只能进事务所工作台
     */
    public static final String ROLE_FIRM = "FIRM";
    /**
     * HTTP 请求头里放租户ID的 header 名称
     */
    public static final String HEADER_TENANT_ID = "X-Tenant-Id";
    /**
     * HTTP 请求头里放租户编码的 header 名称（网关注入，与租户ID配套）
     */
    public static final String HEADER_TENANT_CODE = "X-Tenant-Code";
    /**
     * HTTP 请求头里放内部共享密钥的名称 — 网关与 Feign 注入，下游校验通过才信任租户头
     */
    public static final String HEADER_INTERNAL_SECRET = "X-Internal-Secret";
    /**
     * 登录Token有效期：7200秒 = 2小时
     */
    public static final long JWT_EXPIRATION = 7200L;
    /**
     * 刷新Token有效期：604800秒 = 7天，用户7天内不用重新登录
     */
    public static final long JWT_REFRESH_EXPIRATION = 604800L;
    /**
     * 密码最多输错几次就锁定
     */
    public static final int MAX_LOGIN_RETRY = 5;
    /**
     * 输错密码后锁定多久（秒）：900秒 = 15分钟
     */
    public static final long LOGIN_LOCK_SECONDS = 900L;


    /*
     *  登录页面 用户密码试错次数记录的key
     * */
    public static final String RETRY_KEY = "retry:key:";

    /** 密码重置验证码 Redis key 前缀 */
    public static final String PWD_RESET_CODE_PREFIX = "pwdReset:code:";
    /** 密码重置发送频率限制 Redis key 前缀 */
    public static final String PWD_RESET_SEND_PREFIX = "pwdReset:send:";

    /** 用户权限缓存 Redis key 前缀（perms:{userId}），TTL = JWT 过期时间 */
    public static final String PERMS_CACHE_PREFIX = "perms:";
    /** 用户权限版本号 Redis key 前缀（permsVersion:{userId}），权限变更时 +1 */
    public static final String PERMS_VERSION_PREFIX = "permsVersion:";
    /** accessToken 白名单 Redis key 前缀（accessToken:{userId}） */
    public static final String ACCESS_TOKEN_PREFIX = "accessToken:";
    /** refreshToken 白名单 Redis key 前缀（refreshToken:{userId}） */
    public static final String REFRESH_TOKEN_PREFIX = "refreshToken:";
    /** 强制下线原因 Redis key 前缀（kickReason:{userId}），只提示一次 */
    public static final String KICK_REASON_PREFIX = "kickReason:";
    /** 用户菜单树缓存 Redis key 前缀（menuTree:{userId}），TTL = JWT 过期时间 */
    public static final String MENU_TREE_CACHE_PREFIX = "menuTree:";
    /** 菜单全局版本号 key（menuVersion），菜单增删改时 +1，使所有用户菜单缓存失效 */
    public static final String MENU_VERSION_KEY = "menuVersion";
    /**
     * 智能匹配推荐结果 Redis key 前缀（match:recommend:{requirementId}:{fieldHash}）
     * <p>
     * 匹配会扫最多 500 家画像，AI 引擎还要调 Python；广场重复点「智能推荐」走缓存，
     * fieldHash 随品类/地域/资质/描述变化，需求改了自然 miss，不必跨域主动失效。
     */
    public static final String MATCH_RECOMMEND_CACHE_PREFIX = "match:recommend:";
    /** 找需求推荐缓存：match:plaza-req:{tenantId}:{profileHash} */
    public static final String MATCH_PLAZA_REQ_CACHE_PREFIX = "match:plaza-req:";
    /**
     * 天气缓存 Redis key 前缀（weather:geo:{地名} / weather:now:{lat,lon} / weather:fc:{days}:{lat,lon}）
     * <p>
     * 交付多实例共享，避免每台都打 Open-Meteo；天气无租户隔离。
     */
    public static final String WEATHER_CACHE_PREFIX = "weather:";
    /** 天气缓存默认 TTL（秒），与 gsc.weather.cache-minutes 默认 10 分钟对齐 */
    public static final long WEATHER_CACHE_TTL = 600L;
    /** 天气 AI 建议 Redis key：weather:advice:{riskId} */
    public static final String WEATHER_ADVICE_CACHE_PREFIX = "weather:advice:";
    /** 天气 AI 建议缓存 TTL（秒）：6 小时，同一风险不反复打模型 */
    public static final long WEATHER_ADVICE_CACHE_TTL = 21600L;
    /** 天气 AI 建议生成锁 TTL（秒） */
    public static final long WEATHER_ADVICE_LOCK_TTL = 90L;
    /** 匹配推荐缓存 TTL（秒）：10 分钟，对接状态不进缓存、每次现查 */
    public static final long MATCH_RECOMMEND_CACHE_TTL = 600L;
    /** 详情页 AI 理由生成锁 TTL（秒），避免并发重复打 DeepSeek */
    public static final long MATCH_REASON_LOCK_TTL = 90L;
    /**
     * 画像向量对账锁 TTL（秒）：30 分钟。多实例只有一个能跑本轮对账；
     * 全量同步上限 500 条 × 每条一次 HTTP，实测分钟级，30 分钟留足余量防锁提前过期。
     */
    public static final long PROFILE_RECONCILE_LOCK_TTL = 1800L;
    /**
     * 制裁名单同步锁 TTL（秒）：30 分钟。多实例只有一个能跑同步；
     * 单次同步含下载约 70MB CSV + 解析 + 入库（约 1-3 分钟），30 分钟留足余量防锁提前过期。
     */
    public static final long SANCTION_SYNC_LOCK_TTL = 1800L;
    /**
     * 交付风险扫描锁 TTL（秒）：4 分钟。任务每 5 分钟触发一次，TTL 必须小于周期，
     * 保证锁不会跨轮次残留；扫描本身是分钟级以内，4 分钟足够覆盖单次执行。
     */
    public static final long DELIVERY_RISK_SCAN_LOCK_TTL = 240L;
    /**
     * 交期延误预警扫描锁 TTL（秒）：10 分钟。任务每天 9 点跑一次，
     * TTL 只需远大于单次扫描耗时；万一实例中途崩溃，过期后另一实例还能接着跑。
     */
    public static final long DELIVERY_DELAY_WARNING_LOCK_TTL = 600L;
    /**
     * 交付批次号分配锁 TTL（秒）：20。
     * <p>
     * 下限：持锁方只做「查最大批次号 + 插入」——毫秒级，事务内最多夹一次 Feign
     * （连接超时 3s），20 秒有足够余量。
     * <p>
     * 上限很关键：实例在持锁期间崩溃时锁不会主动释放，只能等 TTL。合同签署自动建首批
     * 走 MQ，重试窗口是 10s / 40s 两次 —— TTL 必须短于最后一次重试，
     * 否则三次都撞在残留锁上、消息进死信，该合同永远没有首批交付单。
     */
    public static final long DELIVERY_BATCH_NO_LOCK_TTL = 20L;
    /**
     * 工作台地缘风险概览缓存前缀（Redis，多实例共享）。
     * <p>key 形如 {@code risk:intel:overview:{窗口小时}:{事件条数}}。
     */
    public static final String RISK_INTEL_OVERVIEW_CACHE_PREFIX = "risk:intel:overview:";
    /**
     * 工作台地缘风险概览缓存 TTL（秒）：60。
     * <p>
     * 这份数据不含租户维度 —— 所有用户看到的是同一份，而采集源最快 15 分钟才更新一次。
     * 不加缓存时，每个用户每 60 秒都会把 6 条聚合查询（含一次 JSON_TABLE 展开）重算一遍，
     * 人数一多就是纯浪费。TTL 取 60 秒：比数据刷新快 15 倍，用户完全感知不到，
     * 又能把「N 个用户 × 每分钟」压成「每分钟 1 次」。
     */
    public static final long RISK_INTEL_OVERVIEW_CACHE_TTL = 60L;
    /**
     * 本地消息事务表（Outbox）扫描批量：单轮最多领取多少条待发送事件。
     * <p>
     * 领取走短事务（行锁只在领取瞬间持有），100 条足够覆盖日常峰值，
     * 又不至于一轮发送耗时过长导致卡死回收阈值被误触发。
     */
    public static final int OUTBOX_SCAN_BATCH_SIZE = 100;
    /**
     * Outbox 最大重试次数：发送失败累计达到该次数后进入失败终态，
     * 不再自动重试，由平台超管在运维接口人工重放。
     */
    public static final int OUTBOX_MAX_RETRY = 5;
    /**
     * Outbox 重试退避（秒）：下标为第 N 次失败后等待的秒数。
     * <p>10s → 1min → 5min → 30min → 30min，覆盖 broker 短抖动到较长故障窗口。</p>
     */
    public static final long[] OUTBOX_RETRY_BACKOFF_SECONDS = {10L, 60L, 300L, 1800L, 1800L};
    /**
     * Outbox「发送中」卡死回收阈值（秒）：超过该时间未更新视为发送方已崩溃，
     * 回收为待发送并计一次重试（消费端幂等，重复投递安全）。
     */
    public static final long OUTBOX_SENDING_TIMEOUT_SECONDS = 120L;
    /**
     * Outbox 已发送事件保留天数：每日清理删除超期已发送事件；
     * 失败终态事件永久保留，直到人工重放或处理。
     */
    public static final int OUTBOX_SENT_RETENTION_DAYS = 7;
    /** Outbox 清理单批条数：分批删除，避免一次删太多锁表/长事务 */
    public static final int OUTBOX_CLEANUP_BATCH_SIZE = 1000;
    /** Outbox 待发送事件最老年龄告警阈值（秒）：超过则打告警日志 */
    public static final long OUTBOX_PENDING_ALERT_SECONDS = 60L;
    /**
     * Outbox 单轮扫描时间预算（毫秒）：超过后释放剩余领取记录，下一轮再发。
     * 必须显著小于 {@link #OUTBOX_SENDING_TIMEOUT_SECONDS}：避免单轮发送过久，
     * 被其他实例的卡死回收误判为「发送方崩溃」而重复认领。
     */
    public static final long OUTBOX_ROUND_TIME_BUDGET_MILLIS = 30_000L;
    /**
     * 地缘情报采集锁 TTL（秒）—— 按源分档，都取「调度周期 - 1 分钟」，
     * 保证锁不跨轮次残留，同时覆盖单次采集（含限频等待与指数退避）的最长耗时。
     * <p>GDELT/GDACS/RSS 新闻每 15 分钟一轮；联邦公报每 30 分钟。
     */
    public static final long RISK_INTEL_GDELT_LOCK_TTL = 840L;
    public static final long RISK_INTEL_GDACS_LOCK_TTL = 840L;
    public static final long RISK_INTEL_FEDERAL_REGISTER_LOCK_TTL = 1740L;
    /** RSS 新闻源（gCaptain / Supply Chain Dive / Hellenic Shipping）：每 15 分钟一轮，TTL 14 分钟 */
    public static final long RISK_INTEL_NEWS_LOCK_TTL = 840L;
    /** 地缘风险日报生成锁 TTL（秒）：29 分钟，覆盖单日全量统计 + upsert */
    public static final long RISK_INTEL_DIGEST_LOCK_TTL = 1740L;
    /**
     * AI 会话生成锁 TTL（秒）：3 分钟。同一会话同时只允许一个生成中，
     * 取值需略大于「streaming 占位视为残留」的阈值（AiChatServiceImpl.STALE_STREAMING_SECONDS=150s），
     * 避免正常生成还没结束锁就过期、第二个请求趁虚而入。
     */
    public static final long AI_CHAT_GEN_LOCK_TTL = 180L;
    /**
     * AI 会话压缩锁 TTL（秒）：2 分钟。同一会话同时只允许一个实例做压缩——
     * CAS 只保证结果不互相覆盖，但多个实例会各自取同一批消息、各调一次大模型，纯属浪费。
     * 取值需大于「压缩调用本身的最长耗时」（Java 读超时 60s），留一倍余量。
     */
    public static final long AI_COMPACT_LOCK_TTL = 120L;
    /** 广场智能推荐单页上限，与前端 PAGE_SIZE_OPTIONS 对齐 */
    public static final int MATCH_RECOMMEND_MAX_PAGE_SIZE = 100;
    /**
     * 非超管不可分配的权限码 — 防止租户管理员自行提权
     * <p>
     * 通配码（*:*:*、admin）直接提权；tenant/menu 为平台专属功能（对应接口已限超管）。
     * 其余权限码（user/role/application/match 等）租户管理员可自由分配。
     */
    public static final java.util.Set<String> PLATFORM_ONLY_PERM_CODES =
            java.util.Set.of(PERM_SUPER_ADMIN_WILDCARD, "admin", "tenant", "menu");

    /**
     * 私有构造器，阻止外部 new 这个类（纯常量类不需要实例化）
     */
    private SystemConstants() {
    }
}
