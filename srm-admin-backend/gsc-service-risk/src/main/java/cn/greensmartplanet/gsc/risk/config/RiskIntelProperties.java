package cn.greensmartplanet.gsc.risk.config;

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

    /** 六个免费数据源 */
    private final Sources sources = new Sources();

    @Data
    public static class Http {
        /** 连接超时（毫秒） */
        private int connectTimeoutMillis = 10_000;
        /** 普通接口读超时（毫秒） */
        private int readTimeoutMillis = 60_000;
        /** 全量名单下载读超时（毫秒）：OFAC 约 6MB、OpenSanctions 约 70MB */
        private int bulkReadTimeoutMillis = 300_000;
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
        private Snapshot ofac = new Snapshot();
        private OpenSanctions opensanctions = new OpenSanctions();
        private Snapshot un = new Snapshot();
    }

    /** GDELT 2.0 DOC API：受限最严，1 请求 / 5 秒，需指数退避 */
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

    /** 全量名单快照类源（OFAC SDN CSV、UN 安理会 consolidated XML） */
    @Data
    public static class Snapshot {
        private boolean enabled = true;
        private String url;
        private long minIntervalMillis = 10_000;
        /**
         * 单轮最多转成事件的条数（0 = 不限制）。
         * <p>名单首轮是全量回填，限流可按需下调；被截断的条数会打日志，不会静默丢弃。
         */
        private int maxRecordsPerRun = 0;
    }

    /** OpenSanctions datasets：先读 index.json 判版本，版本未变不重复下载 70MB 全量 CSV */
    @Data
    public static class OpenSanctions {
        private boolean enabled = true;
        /** 数据集索引（含最新 version 与各资源地址） */
        private String indexUrl;
        /** resources 里 targets.simple.csv 的资源名 */
        private String targetResource = "targets.simple.csv";
        private long minIntervalMillis = 10_000;
        /** 没有上次游标时，只回看最近 N 天的变更 */
        private int changeLookbackDays = 3;
        private int maxRecordsPerRun = 0;
    }
}
