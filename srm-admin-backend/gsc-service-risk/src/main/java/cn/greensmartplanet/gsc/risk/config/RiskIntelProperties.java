package cn.greensmartplanet.gsc.risk.config;

import cn.greensmartplanet.gsc.risk.enums.RiskEventType;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * 地缘风险采集配置（统一在 application.yml / Nacos gsc-risk.yaml 维护）
 * <p>
 * 所有外部源地址、限频间隔、重试策略都走配置，代码里不写死：
 * 换源、调频率、临时关源（{@code enabled=false}）都不需要改代码重新发版。
 * <p>
 * ⚠️ 限频语义：{@code min-interval-millis} 是「同一源两次 HTTP 请求的最小间隔」。
 * 调度周期（15/30/60 分钟）远大于该值，限频真正约束的是单轮内的多次请求与失败重试。
 *
 * @author gsc
 */
@Data
@ConfigurationProperties(prefix = "gsc.risk-intel")
public class RiskIntelProperties {

    /** 通用 HTTP 与重试 */
    private final Http http = new Http();

    /** 去重（SimHash 指纹 24 小时内相似事件合并） */
    private final Dedup dedup = new Dedup();

    /** 每日汇总 */
    private final Digest digest = new Digest();

    /** 数据源 */
    private final Sources sources = new Sources();

    @Data
    public static class Http {
        /** 连接超时（毫秒） */
        private int connectTimeoutMillis = 10_000;
        /** 普通接口读超时（毫秒） */
        private int readTimeoutMillis = 60_000;
        /** 单个请求最大尝试次数（含首次） */
        private int maxAttempts = 3;
        /** 指数退避起始间隔（毫秒） */
        private long backoffBaseMillis = 5_000;
        /** 指数退避封顶间隔（毫秒） */
        private long backoffMaxMillis = 60_000;
    }

    @Data
    public static class Dedup {
        /** 相似合并观察窗口（小时） */
        private int windowHours = 24;
        /** SimHash 汉明距离阈值：64 位下距 5 对应相似度 1 - 5/64 ≈ 0.92 */
        private int simhashHammingDistance = 5;
        /** 每轮参与比较的历史事件上限（防单轮全表扫描） */
        private int candidateLimit = 5_000;
    }

    @Data
    public static class Digest {
        /** 单日汇总最多读取的事件条数（超出会告警，不静默截断） */
        private int windowLimit = 20_000;
        /** 汇总里保留的重点事件条数 */
        private int topEvents = 20;
    }

    @Data
    public static class Sources {
        private Gdelt gdelt = new Gdelt();
        private Basic gdacs = new Basic();
        private FederalRegister federalRegister = new FederalRegister();
        /** 航运/供应链垂直媒体的 RSS 新闻源（由 RiskIntelCollectServiceImpl 按列表装配采集器） */
        private List<RssFeed> newsFeeds = new ArrayList<>();
    }

    /** RSS 新闻源：无国家字段、无严重度，全部靠正文推断 */
    @Data
    public static class RssFeed {
        /** 源编码，必须与 risk_intel_source.source_code 一致 */
        private String code;
        /** 源名称（日志与列表展示） */
        private String name;
        /** RSS 地址 */
        private String url;
        private boolean enabled = true;
        private long minIntervalMillis = 10_000;
        /**
         * 兜底事件类型：{@code EventTypeClassifier} 按关键词识别不出时用这个。
         * <p>⚠️ 保持中性（OTHER）。若按媒体内容设成具体类型（如港口拥堵），
         * 等于把所有未识别新闻都打成该类型 —— 实测会把「波罗的海交易所主席致辞」
         * 「再保险安排」都标成港口拥堵。
         */
        private RiskEventType fallbackType = RiskEventType.OTHER;
    }

    /** GDELT 2.0 DOC API（对出口 IP 有未公开配额，见下） */
    @Data
    public static class Gdelt {
        private boolean enabled = true;
        /** DOC API 地址 */
        private String url;
        private long minIntervalMillis = 5_000;
        /** 单次返回条数（API 上限 250） */
        private int maxRecords = 100;
        /** 检索时间窗，如 1d / 15min */
        private String timespan = "1d";
        /** 检索式（GDELT DOC 语法，多个关键词用 OR 连接） */
        private String query;

        /**
         * 单轮最大尝试次数（含首次），为空则沿用 {@link Http#getMaxAttempts()}
         * <p>
         * GDELT 对出口 IP 有未公开的请求配额，用超后长时间 429（静默 6 分钟也不恢复），
         * 重试只会更快耗尽配额、并不能提高成功率。因此默认配成 1：单轮只打一次，
         * 失败就交给下一个 15 分钟周期。
         */
        private Integer maxAttempts;
        /** 退避起始间隔（毫秒），为空则沿用 {@link Http#getBackoffBaseMillis()} */
        private Long backoffBaseMillis;
        /** 退避封顶间隔（毫秒），为空则沿用 {@link Http#getBackoffMaxMillis()} */
        private Long backoffMaxMillis;
    }

    /** 结构最简单的一类源：一个地址、一种解析 */
    @Data
    public static class Basic {
        private boolean enabled = true;
        private String url;
        private long minIntervalMillis = 10_000;
    }

    /** 美国联邦公报 API */
    @Data
    public static class FederalRegister {
        private boolean enabled = true;
        private String url;
        private long minIntervalMillis = 10_000;
        /** 单页条数（API 上限 100） */
        private int perPage = 100;
        /** 回溯小时数：只取最近发布的文件 */
        private int lookbackHours = 48;
        /** 关注的机构 slug（商务部/财政部/USTR） */
        private List<String> agencies = new ArrayList<>();
        /** 关注的文件类型（RULE/NOTICE/PRESDOCU） */
        private List<String> types = new ArrayList<>();
    }


}
