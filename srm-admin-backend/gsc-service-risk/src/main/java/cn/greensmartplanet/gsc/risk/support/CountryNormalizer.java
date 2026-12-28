package cn.greensmartplanet.gsc.risk.support;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.MissingResourceException;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 国家标签归一化 —— 采集源给出的国家名/码 → ISO 3166-1 alpha-2
 * <p>
 * 为什么需要这一层：六个源的 {@code countries} 字段格式不统一，同一个国家会裂成多个值 ——
 * GDELT/GDACS 给英文国名（{@code "China"}）、Federal Register 硬编码 {@code "US"}、
 * RSS 新闻源没有国家字段（需从正文扫描）。不做归一，世界地图上同一个国家
 * 会渲染成好几个色块，计数也会被拆散。
 * <p>
 * 为什么不建字典表：JDK 自带的 CLDR 数据已经把所有 ISO 国家的英文名、中文名、ISO2、ISO3
 * 都收录了，启动期反查一次即可，零依赖、零迁移成本。{@link #EXTRA_ALIASES} 只补 CLDR
 * 覆盖不到的「官方长名」写法（{@code "Russian Federation"}、{@code "Iran (Islamic Republic of)"} 等）。
 * <p>
 * 归一化发生在查询侧，{@code risk_intel_event.countries} 的存储格式保持原样 —— 历史数据
 * 无需回填即可生效。
 *
 * @author gsc
 */
public final class CountryNormalizer {

    /**
     * CLDR 未覆盖的常见写法 → ISO2
     * <p>
     * 主要是联邦公报/RSS 新闻里出现的联合国官方长名，以及口语简称。
     * 只收「确实会在源里出现」的写法，不做全量穷举 —— 覆盖不到的标签会被丢弃，不会报错。
     */
    private static final Map<String, String> EXTRA_ALIASES = Map.ofEntries(
            // 美国 / 英国
            Map.entry("USA", "US"),
            Map.entry("U.S.", "US"),
            Map.entry("U.S.A.", "US"),
            Map.entry("United States of America", "US"),
            Map.entry("UK", "GB"),
            Map.entry("U.K.", "GB"),
            Map.entry("Great Britain", "GB"),
            Map.entry("Britain", "GB"),
            Map.entry("England", "GB"),
            Map.entry("Scotland", "GB"),
            Map.entry("Wales", "GB"),
            // 俄罗斯 / 独联体
            Map.entry("Russian Federation", "RU"),
            Map.entry("Moldova, Republic of", "MD"),
            Map.entry("Republic of Moldova", "MD"),
            // 东亚
            Map.entry("Viet Nam", "VN"),
            Map.entry("South Korea", "KR"),
            Map.entry("Korea, Republic of", "KR"),
            Map.entry("Republic of Korea", "KR"),
            Map.entry("Korea South", "KR"),
            Map.entry("North Korea", "KP"),
            Map.entry("Korea, Democratic People's Republic of", "KP"),
            Map.entry("Democratic People's Republic of Korea", "KP"),
            Map.entry("DPRK", "KP"),
            Map.entry("Taiwan, Province of China", "TW"),
            Map.entry("Chinese Taipei", "TW"),
            // CLDR 的英文名随版本变化：新版本把 HK/MO/TR 改成了 "Hong Kong SAR China" /
            // "Macao SAR China" / "Türkiye"，而源里仍常用旧写法，两边都要收
            Map.entry("Hong Kong", "HK"),
            Map.entry("Hong Kong SAR", "HK"),
            Map.entry("Hong Kong SAR China", "HK"),
            Map.entry("Macao", "MO"),
            Map.entry("Macau", "MO"),
            Map.entry("Macao SAR", "MO"),
            Map.entry("Macao SAR China", "MO"),
            // 中东
            Map.entry("Iran (Islamic Republic of)", "IR"),
            Map.entry("Islamic Republic of Iran", "IR"),
            Map.entry("Syrian Arab Republic", "SY"),
            Map.entry("UAE", "AE"),
            Map.entry("State of Palestine", "PS"),
            Map.entry("Palestine", "PS"),
            Map.entry("Palestinian Territory", "PS"),
            Map.entry("Palestinian Territories", "PS"),
            // 欧洲
            Map.entry("Türkiye", "TR"),
            Map.entry("Turkiye", "TR"),
            Map.entry("Turkey", "TR"),
            Map.entry("Czech Republic", "CZ"),
            Map.entry("Holland", "NL"),
            Map.entry("The Netherlands", "NL"),
            Map.entry("Macedonia", "MK"),
            Map.entry("North Macedonia", "MK"),
            // 非洲
            Map.entry("Ivory Coast", "CI"),
            Map.entry("Cote d'Ivoire", "CI"),
            Map.entry("Côte d'Ivoire", "CI"),
            Map.entry("Congo", "CG"),
            Map.entry("Republic of the Congo", "CG"),
            Map.entry("Congo-Brazzaville", "CG"),
            Map.entry("DR Congo", "CD"),
            Map.entry("Congo, Democratic Republic of the", "CD"),
            Map.entry("Democratic Republic of the Congo", "CD"),
            Map.entry("Congo-Kinshasa", "CD"),
            Map.entry("United Republic of Tanzania", "TZ"),
            Map.entry("Cape Verde", "CV"),
            Map.entry("Swaziland", "SZ"),
            // 拉美 / 东南亚
            Map.entry("Bolivia (Plurinational State of)", "BO"),
            Map.entry("Plurinational State of Bolivia", "BO"),
            Map.entry("Venezuela (Bolivarian Republic of)", "VE"),
            Map.entry("Bolivarian Republic of Venezuela", "VE"),
            Map.entry("Burma", "MM"),
            Map.entry("Lao PDR", "LA"),
            Map.entry("Lao People's Democratic Republic", "LA"),
            Map.entry("Brunei Darussalam", "BN"),
            Map.entry("East Timor", "TL")
    );

    /** 归一化后的别名 → ISO2（小写键，启动期构建一次后只读） */
    private static final Map<String, String> ALIAS_TO_ISO2;
    /** ISO2 → 中文名 */
    private static final Map<String, String> ISO2_TO_NAME_ZH;
    /**
     * ISO2 → 该国家在数据里可能出现的**原始写法**集合（保留大小写）
     * <p>
     * 用于列表按国家过滤：{@code countries} 列存的是原始标签（"China"/"CN"/"中国" 混在一起），
     * 要按 ISO2 过滤必须把该国家的所有原始写法都喂给 SQL 做 JSON_CONTAINS。
     * 注意不能直接用小写键 —— JSON 里存的是原样文本，大小写必须精确匹配。
     */
    private static final Map<String, List<String>> ISO2_TO_RAW_ALIASES;

    /**
     * 正文扫描的别名筛选规则
     * <p>
     * ASCII 别名必须 ≥ 4 字符：{@code ALIAS_TO_ISO2} 里混着 ISO2/ISO3 码
     * （"in"→印度、"us"→美国、"it"→意大利、"no"→挪威、"at"→奥地利…），
     * 这些码在自由正文里几乎必然误命中（"in the port of…"）。
     * <p>
     * 非 ASCII（中文名）不受长度限制：「中国」「美国」「日本」都是两个汉字，
     * 按 4 字符卡会让中文正文一个都扫不出来；而中文国名与其它词的碰撞远少于英文缩写
     * （"印度尼西亚" 会因长度倒序匹配先于 "印度"，不会串）。
     */
    private static boolean isTextScanAlias(String alias) {
        if (alias.length() >= TEXT_SCAN_MIN_ALIAS_LENGTH) {
            return true;
        }
        return alias.chars().anyMatch(c -> c > 127);
    }
    /** 正文扫描的 ASCII 别名最短长度 */
    private static final int TEXT_SCAN_MIN_ALIAS_LENGTH = 4;
    /** 单条文本最多识别几个国家：避免一句长摘要把十几个国家都算上，把地图刷花 */
    private static final int TEXT_SCAN_MAX_HITS = 5;

    /** 正文扫描索引：小写别名 → ISO2（只收 ≥ 4 字符的写法） */
    private static final Map<String, String> TEXT_ALIAS_TO_ISO2;
    /**
     * 正文扫描正则
     * <p>
     * 备选项按**长度倒序**排列 —— Java 的交替是「先匹配先赢」，长名必须排在短名前，
     * 否则 "nigeria" 会先命中 "niger"，把尼日利亚的事件记到尼日尔头上。
     * 边界用「前后不能是 ASCII 字母」而不是 {@code \b}：{@code \b} 对中文不成立，
     * 而 {@code \p{L}} 同样会把汉字算作字母 —— 「中国就美国加征关税」里「中国」后面紧跟「就」，
     * 用 {@code \p{L}} 判边界会整句扫不出国家。只需要挡住 "in" 命中 "India" 这类
     * 英文词内碰撞，所以限定 ASCII 字母即可。
     */
    private static final Pattern TEXT_COUNTRY_PATTERN;

    static {
        Map<String, String> aliasToIso2 = new HashMap<>(1024);
        Map<String, String> iso2ToNameZh = new HashMap<>(256);
        Map<String, List<String>> iso2ToRawAliases = new HashMap<>(256);
        for (String iso2 : Locale.getISOCountries()) {
            // 注意：new Locale(...) 在 Java 19+ 已废弃（改用 Locale.of），但本项目编译级别为 17，
            // Locale.of 不存在。升级到 21 时此处需同步替换。
            Locale locale = new Locale("", iso2);
            iso2ToNameZh.put(iso2, locale.getDisplayCountry(Locale.SIMPLIFIED_CHINESE));

            // 优先级：ISO2/ISO3 码 > 英文名 > 中文名；putIfAbsent 保证先写入的胜出，
            // 避免 CLDR 里偶发的同名地区互相覆盖
            index(aliasToIso2, iso2ToRawAliases, iso2, iso2);
            index(aliasToIso2, iso2ToRawAliases, iso3Of(locale), iso2);
            String englishName = locale.getDisplayCountry(Locale.ENGLISH);
            index(aliasToIso2, iso2ToRawAliases, englishName, iso2);
            // CLDR 英文名常带括号附注（"Myanmar (Burma)"），源里通常只写主名，两种都收
            index(aliasToIso2, iso2ToRawAliases, stripEnglishParenthetical(englishName), iso2);
            index(aliasToIso2, iso2ToRawAliases, locale.getDisplayCountry(Locale.SIMPLIFIED_CHINESE), iso2);
        }
        // 别名最后写入：CLDR 已有的写法不会被覆盖，只补空缺
        EXTRA_ALIASES.forEach((alias, iso2) -> index(aliasToIso2, iso2ToRawAliases, alias, iso2));

        ALIAS_TO_ISO2 = Collections.unmodifiableMap(aliasToIso2);
        ISO2_TO_NAME_ZH = Collections.unmodifiableMap(iso2ToNameZh);
        Map<String, List<String>> frozenRaw = new HashMap<>(iso2ToRawAliases.size());
        iso2ToRawAliases.forEach((iso2, aliases) -> frozenRaw.put(iso2, List.copyOf(aliases)));
        ISO2_TO_RAW_ALIASES = Collections.unmodifiableMap(frozenRaw);

        // 正文扫描索引：从全量别名里筛出够长的写法，再按长度倒序拼成一个正则
        Map<String, String> scanAliases = new LinkedHashMap<>();
        aliasToIso2.forEach((alias, iso2) -> {
            if (isTextScanAlias(alias)) {
                scanAliases.put(alias, iso2);
            }
        });
        TEXT_ALIAS_TO_ISO2 = Collections.unmodifiableMap(scanAliases);
        List<String> ordered = new ArrayList<>(scanAliases.keySet());
        ordered.sort(Comparator.comparingInt(String::length).reversed());
        String alternation = ordered.stream().map(Pattern::quote).collect(Collectors.joining("|"));
        TEXT_COUNTRY_PATTERN = Pattern.compile("(?<![A-Za-z])(?:" + alternation + ")(?![A-Za-z])",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    private CountryNormalizer() {
    }

    /**
     * 原始国家标签 → ISO 3166-1 alpha-2
     * <p>
     * 接受英文名（{@code "China"}）、中文名（{@code "中国"}）、ISO2（{@code "CN"}）、
     * ISO3（{@code "CHN"}）与常见别名（{@code "USA"}）。大小写与多余空白不敏感。
     *
     * @param raw 源里的原始值，可为 null/空白
     * @return ISO2 大写两字母码；无法识别或入参为空时返回 null（调用方丢弃该标签，不上地图）
     */
    public static String toIso2(String raw) {
        String key = normalizeKey(raw);
        return key == null ? null : ALIAS_TO_ISO2.get(key);
    }

    /**
     * ISO2 → 中文国家名，供前端地图 tooltip / 事件流展示
     *
     * @param iso2 ISO 3166-1 alpha-2
     * @return 中文名；ISO2 为空返回 null；CLDR 无中文名时原样返回 iso2（保证不返回空串）
     */
    public static String displayName(String iso2) {
        if (iso2 == null) {
            return null;
        }
        return ISO2_TO_NAME_ZH.getOrDefault(iso2, iso2);
    }

    /**
     * 原始标签 → 一组 ISO2 码
     * <p>
     * 有的源会把多个国家塞进一个值里 —— 实测 GDACS 的 {@code gdacs:country} 会给出
     * {@code "South Sudan, Central African Republic"} 这种逗号分隔的组合值。
     * 直接按整串查归一表会识别失败并丢弃，导致这两个国家在地图上凭空消失。
     * <p>
     * 因此先按分隔符（半角/全角逗号、分号、顿号）切开，再逐个归一。
     *
     * @param raw 源里的原始值，可为 null/空白
     * @return 去重后的 ISO2 列表（保持出现顺序）；全部无法识别时返回空列表
     */
    public static List<String> toIso2List(String raw) {
        String trimmed = Texts.trimToNull(raw);
        if (trimmed == null) {
            return List.of();
        }
        // 先整体匹配：多数标签本身就是单个国家，避免无谓的切分
        String whole = toIso2(trimmed);
        if (whole != null) {
            return List.of(whole);
        }
        // 整体识别不了，再按多值分隔符拆开逐段尝试
        List<String> codes = new ArrayList<>(2);
        for (String part : trimmed.split("[,;、，；]")) {
            String iso2 = toIso2(part);
            if (iso2 != null && !codes.contains(iso2)) {
                codes.add(iso2);
            }
        }
        return codes;
    }

    /**
     * 原始国家标签去重：同一国家的多个写法只保留第一个
     * <p>
     * {@code countries} 列存的是源给的原始标签，统计时 SQL 先按原始标签分组
     * （{@code GROUP BY jt.raw} + {@code COUNT(DISTINCT e.id)}），再由 Java 合并成 ISO2。
     * 若同一条事件既带 {@code "US"} 又带 {@code "United States"}，两个标签各算一次，
     * 合并后这一个事件就被计了两次 —— 地图与 KPI 数字虚高。
     * <p>
     * 在写入侧去重是成本最低的堵法：不改存储格式（仍是原始标签，列表页照常显示原文），
     * 只保证一条事件里同一国家只出现一次。
     * <p>
     * ⚠️ 已知局限：{@code "South Sudan, Central African Republic"} 这类多国组合标签
     * 与单独的 {@code "South Sudan"} 仍会各算一次。彻底解决需要把归一映射下推成 SQL 映射表，
     * 当前 318 条可见事件里没有任何一条命中这两种情况，先不引入那张表。
     *
     * @param rawTags 源给的原始国家标签，可为 null
     * @return 去重后的标签列表（保持出现顺序）；入参为 null 时原样返回
     */
    public static List<String> dedupeByCountry(List<String> rawTags) {
        if (rawTags == null || rawTags.size() <= 1) {
            return rawTags;
        }
        Set<String> seen = new LinkedHashSet<>(rawTags.size());
        List<String> result = new ArrayList<>(rawTags.size());
        for (String raw : rawTags) {
            String trimmed = Texts.trimToNull(raw);
            if (trimmed == null) {
                continue;
            }
            // 去重键用归一后的 ISO2；识别不了的标签退回原文小写，避免同一段自由文本重复出现
            List<String> iso2Codes = toIso2List(trimmed);
            String key = iso2Codes.isEmpty()
                    ? trimmed.toLowerCase(Locale.ROOT)
                    : String.join(",", iso2Codes);
            if (seen.add(key)) {
                result.add(trimmed);
            }
        }
        return result;
    }

    /**
     * ISO2 → 该国家在数据里可能出现的全部原始写法
     * <p>
     * 供列表按国家过滤使用：{@code countries} 列存的是原始标签，按 ISO2 过滤时
     * 必须把该国家的所有写法（{@code "China"}、{@code "CN"}、{@code "CHN"}、{@code "中国"}…）
     * 一并下推到 SQL 里做 JSON_CONTAINS，否则会漏掉一部分事件。
     * <p>
     * ⚠️ 已知局限：多国组合标签（{@code "South Sudan, Central African Republic"}）里的
     * 单个国家无法用 JSON_CONTAINS 精确命中 —— 数组元素是整串而非拆开的单项。
     * 这里刻意不改成 LIKE 模糊匹配：{@code "Niger"} 会误命中 {@code "Nigeria"}，
     * 漏一条比筛错一批更可接受。地图侧用 {@link #toIso2List} 拆分，不受此限制。
     *
     * @param iso2 ISO 3166-1 alpha-2
     * @return 原始写法列表（保留大小写）；ISO2 为空或未收录时返回空列表
     */
    public static List<String> rawAliasesOf(String iso2) {
        if (iso2 == null) {
            return List.of();
        }
        return ISO2_TO_RAW_ALIASES.getOrDefault(iso2.toUpperCase(Locale.ROOT), List.of());
    }

    /**
     * 从自由正文里扫出被提到的国家
     * <p>
     * 存在的理由：RSS 新闻源（gCaptain / Supply Chain Dive / Hellenic Shipping）**没有国家字段**，
     * 而地图、按国家筛选、关注国家都依赖 {@code countries} 列。不扫正文的话，
     * 新闻事件能进列表却永远上不了地图。
     * <p>
     * 这是**启发式匹配**，不是地名实体识别：只认 {@link #TEXT_ALIAS_TO_ISO2} 里 ≥ 4 字符的
     * 国家名写法（中文名两个汉字起），不做上下文消歧。因此存在少量假阳性
     * （"Chad" 作人名、"Georgia" 指美国州），代价可接受 —— 它只影响地图着色与国家筛选，
     * 不改变事件本身的真实性。
     *
     * @param text 标题 + 摘要等自由文本，可为 null
     * @return 去重后的 ISO2 列表（保持出现顺序），最多 {@link #TEXT_SCAN_MAX_HITS} 个；
     *         无命中返回空列表
     */
    public static List<String> scanCountries(String text) {
        String trimmed = Texts.trimToNull(text);
        if (trimmed == null) {
            return List.of();
        }
        Set<String> codes = new LinkedHashSet<>();
        Matcher matcher = TEXT_COUNTRY_PATTERN.matcher(trimmed);
        while (matcher.find() && codes.size() < TEXT_SCAN_MAX_HITS) {
            String iso2 = TEXT_ALIAS_TO_ISO2.get(matcher.group().toLowerCase(Locale.ROOT));
            if (iso2 != null) {
                codes.add(iso2);
            }
        }
        return List.copyOf(codes);
    }

    /** 归一化查找键：去首尾空白 + 折叠连续空白 + 转小写 */
    private static String normalizeKey(String raw) {
        String trimmed = Texts.trimToNull(raw);
        if (trimmed == null) {
            return null;
        }
        return trimmed.replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    /**
     * 写入别名索引
     * <p>
     * 正向索引用 putIfAbsent（先写先赢，避免同名地区互相覆盖）；
     * 反向索引无条件追加（同一国家的多种写法都要能被过滤命中）。
     * 反向索引只在正向索引真正接纳该写法时记录，保证「能归一」与「能过滤」两个集合一致。
     */
    private static void index(Map<String, String> aliasToIso2,
                              Map<String, List<String>> iso2ToRawAliases,
                              String alias, String iso2) {
        String key = normalizeKey(alias);
        if (key == null) {
            return;
        }
        String previous = aliasToIso2.putIfAbsent(key, iso2);
        String owner = previous == null ? iso2 : previous;
        // 原始写法保留大小写，SQL 侧 JSON_CONTAINS 是精确匹配
        List<String> raws = iso2ToRawAliases.computeIfAbsent(owner, code -> new ArrayList<>());
        String raw = alias.trim();
        if (!raws.contains(raw)) {
            raws.add(raw);
        }
    }

    /** ISO3 码；部分属地 CLDR 未收录，缺资源时返回 null 跳过 */
    private static String iso3Of(Locale locale) {
        try {
            return locale.getISO3Country();
        } catch (MissingResourceException e) {
            return null;
        }
    }

    /**
     * 去掉英文名里的括号附注：{@code "Myanmar (Burma)"} → {@code "Myanmar"}
     * <p>
     * 只处理英文名。中文名不能这样剥 —— CLDR 用全角括号区分易混国家
     * （「刚果（布）」vs「刚果（金）」），剥掉就分不清了。
     *
     * @return 主名；无括号或剥完为空时原样返回
     */
    private static String stripEnglishParenthetical(String name) {
        if (name == null) {
            return null;
        }
        int index = name.indexOf('(');
        if (index <= 0) {
            return name;
        }
        String main = name.substring(0, index).trim();
        return main.isEmpty() ? name : main;
    }
}
