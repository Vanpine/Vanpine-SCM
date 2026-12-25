package cn.greensmartplanet.gsc.risk.support;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.MissingResourceException;

/**
 * 国家标签归一化 —— 采集源给出的国家名/码 → ISO 3166-1 alpha-2
 * <p>
 * 为什么需要这一层：六个源的 {@code countries} 字段格式不统一，同一个国家会裂成多个值 ——
 * GDELT/GDACS 给英文国名（{@code "China"}）、Federal Register 硬编码 {@code "US"}、
 * OpenSanctions 给分号分隔的多值、UN 给国籍自由文本。不做归一，世界地图上同一个国家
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
     * 主要是制裁名单/联邦公报里出现的联合国官方长名，以及口语简称。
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
