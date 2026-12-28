package cn.greensmartplanet.gsc.risk.support;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 国家归一化：六源里的原始标签必须收敛到同一个 ISO2，识别不了的必须返回 null 而不是原样透传。
 */
class CountryNormalizerTest {

    @Test
    @DisplayName("英文国名 → ISO2")
    void toIso2_englishName() {
        assertEquals("CN", CountryNormalizer.toIso2("China"));
        assertEquals("US", CountryNormalizer.toIso2("United States"));
        assertEquals("JP", CountryNormalizer.toIso2("Japan"));
    }

    @Test
    @DisplayName("中文国名 → ISO2")
    void toIso2_chineseName() {
        assertEquals("CN", CountryNormalizer.toIso2("中国"));
        assertEquals("US", CountryNormalizer.toIso2("美国"));
    }

    @Test
    @DisplayName("ISO2 / ISO3 码 → ISO2")
    void toIso2_code() {
        assertEquals("CN", CountryNormalizer.toIso2("CN"));
        assertEquals("CN", CountryNormalizer.toIso2("CHN"));
        assertEquals("US", CountryNormalizer.toIso2("USA"));
    }

    @Test
    @DisplayName("官方长名与口语简称的别名")
    void toIso2_alias() {
        assertEquals("RU", CountryNormalizer.toIso2("Russian Federation"));
        assertEquals("IR", CountryNormalizer.toIso2("Iran (Islamic Republic of)"));
        assertEquals("KR", CountryNormalizer.toIso2("South Korea"));
        assertEquals("KP", CountryNormalizer.toIso2("DPRK"));
        assertEquals("TW", CountryNormalizer.toIso2("Taiwan, Province of China"));
        assertEquals("HK", CountryNormalizer.toIso2("Hong Kong"));
        assertEquals("VE", CountryNormalizer.toIso2("Venezuela (Bolivarian Republic of)"));
        assertEquals("CD", CountryNormalizer.toIso2("Democratic Republic of the Congo"));
    }

    @Test
    @DisplayName("大小写与多余空白不敏感")
    void toIso2_caseAndWhitespaceInsensitive() {
        assertEquals("CN", CountryNormalizer.toIso2("  china  "));
        assertEquals("CN", CountryNormalizer.toIso2("CHINA"));
        assertEquals("US", CountryNormalizer.toIso2("united   states"));
        assertEquals("US", CountryNormalizer.toIso2("usa"));
    }

    @Test
    @DisplayName("无法识别与空值 → null（调用方丢弃，不原样透传）")
    void toIso2_unknownOrBlank() {
        assertNull(CountryNormalizer.toIso2(null));
        assertNull(CountryNormalizer.toIso2(""));
        assertNull(CountryNormalizer.toIso2("   "));
        assertNull(CountryNormalizer.toIso2("Atlantis"));
        assertNull(CountryNormalizer.toIso2("N/A"));
    }

    @Test
    @DisplayName("六个采集器的真实原始值都能归一（回归护栏）")
    void toIso2_realCollectorValues() {
        // GDELT sourcecountry / GDACS gdacs:country 的英文国名形态
        List<String> englishNames = List.of(
                "China", "United States", "Japan", "Germany", "Brazil",
                "India", "Indonesia", "Philippines", "Turkey", "Vietnam");
        // Federal Register 硬编码 + OpenSanctions 分号多值拆分后的单体 + UN 国籍文本
        List<String> mixed = List.of("US", "Russian Federation", "Syrian Arab Republic", "Myanmar");

        englishNames.forEach(raw -> assertTrue(CountryNormalizer.toIso2(raw) != null,
                "英文国名应能识别：" + raw));
        mixed.forEach(raw -> assertTrue(CountryNormalizer.toIso2(raw) != null,
                "混合形态应能识别：" + raw));
    }

    @Test
    @DisplayName("ISO2 → 中文名；未知码原样返回，不返回空串")
    void displayName() {
        assertEquals("中国", CountryNormalizer.displayName("CN"));
        assertEquals("美国", CountryNormalizer.displayName("US"));
        assertNull(CountryNormalizer.displayName(null));
        // 未知码兜底为原值，保证前端不会渲染空白
        assertEquals("ZZ", CountryNormalizer.displayName("ZZ"));
    }

    @Test
    @DisplayName("rawAliasesOf：同一国家的多种原始写法都要能用于列表过滤")
    void rawAliasesOf_coversAllRawForms() {
        // 库里 countries 列存的是原始写法，按 CN 过滤必须把这几种都下推到 SQL
        List<String> aliases = CountryNormalizer.rawAliasesOf("CN");

        assertTrue(aliases.contains("CN"), "ISO2");
        assertTrue(aliases.contains("CHN"), "ISO3");
        assertTrue(aliases.contains("China"), "英文名");
        assertTrue(aliases.contains("中国"), "中文名");
    }

    @Test
    @DisplayName("rawAliasesOf：大小写不敏感；空值与未知码返回空集合")
    void rawAliasesOf_edgeCases() {
        assertEquals(CountryNormalizer.rawAliasesOf("CN"), CountryNormalizer.rawAliasesOf("cn"));
        assertTrue(CountryNormalizer.rawAliasesOf(null).isEmpty());
        assertTrue(CountryNormalizer.rawAliasesOf("").isEmpty());
        assertTrue(CountryNormalizer.rawAliasesOf("ZZ").isEmpty());
    }

    @Test
    @DisplayName("多国组合标签要拆开：GDACS 会给 'South Sudan, Central African Republic'")
    void toIso2List_splitsCombinedLabel() {
        // 实测数据，整串查归一表会失败，必须按分隔符拆
        assertEquals(List.of("SS", "CF"),
                CountryNormalizer.toIso2List("South Sudan, Central African Republic"));
        assertEquals(List.of("CN", "US"), CountryNormalizer.toIso2List("China;United States"));
        // 全角分隔符也要能拆
        assertEquals(List.of("CN", "JP"), CountryNormalizer.toIso2List("中国，日本"));
    }

    @Test
    @DisplayName("单国标签不被误拆，重复国家去重，空值返回空集合")
    void toIso2List_singleAndEdgeCases() {
        assertEquals(List.of("CN"), CountryNormalizer.toIso2List("China"));
        assertEquals(List.of("CN"), CountryNormalizer.toIso2List("中国"));
        // 同一国家重复出现只保留一次
        assertEquals(List.of("CN"), CountryNormalizer.toIso2List("China,CN"));
        assertTrue(CountryNormalizer.toIso2List(null).isEmpty());
        assertTrue(CountryNormalizer.toIso2List("").isEmpty());
        assertTrue(CountryNormalizer.toIso2List("Atlantis, Shangri-La").isEmpty());
    }

    // ==================== 正文扫描（RSS 新闻源用） ====================

    @Test
    @DisplayName("从新闻标题里扫出国家：取自真实 gCaptain / Supply Chain Dive 标题")
    void scanCountries_realHeadlines() {
        assertEquals(List.of("OM"),
                CountryNormalizer.scanCountries("Two Tankers Attacked Off Oman, UKMTO Says"));
        assertEquals(List.of("CN"),
                CountryNormalizer.scanCountries("US, China extend trade truce by six months as talks continue"));
        assertEquals(List.of("CN"),
                CountryNormalizer.scanCountries("Container rates climb as ships reroute around South China Sea"));
    }

    @Test
    @DisplayName("中文正文同样能扫：两字国名不被长度规则挡掉")
    void scanCountries_chineseText() {
        assertEquals(List.of("CN", "US"),
                CountryNormalizer.scanCountries("中国就美国加征关税提出交涉"));
    }

    @Test
    @DisplayName("长名优先：Nigeria 不能把事件记到 Niger 头上")
    void scanCountries_longestMatchWins() {
        assertEquals(List.of("NG"), CountryNormalizer.scanCountries("Nigeria oil exports resume"));
        assertEquals(List.of("NE"), CountryNormalizer.scanCountries("Niger coup prompts sanctions"));
    }

    @Test
    @DisplayName("ISO2/ISO3 码不参与正文扫描：'in the port of' 不能命中印度")
    void scanCountries_ignoresShortCodes() {
        assertTrue(CountryNormalizer.scanCountries("Cargo is in the port of Singapore bound for Asia").contains("SG"));
        assertTrue(CountryNormalizer.scanCountries("in the port of Rotterdam").isEmpty());
    }

    @Test
    @DisplayName("空值与无国家文本返回空集合，命中数量有上限")
    void scanCountries_edgeCases() {
        assertTrue(CountryNormalizer.scanCountries(null).isEmpty());
        assertTrue(CountryNormalizer.scanCountries("   ").isEmpty());
        assertTrue(CountryNormalizer.scanCountries("Freight rates fall again").isEmpty());
        // 单条文本最多 5 个国家，避免一句长摘要把地图刷花
        List<String> many = CountryNormalizer.scanCountries(
                "China, Japan, Germany, France, Brazil, India, Canada and Mexico all affected");
        assertTrue(many.size() <= 5, "命中数量必须收敛，实际取到：" + many);
    }

    @Test
    @DisplayName("同一国家的多个写法只保留第一个，不同国家全部保留")
    void dedupeByCountry_keepsOnePerCountry() {
        // "US" / "United States" / "USA" 归一后都是 US → 只留第一个
        assertEquals(List.of("US"),
                CountryNormalizer.dedupeByCountry(List.of("US", "United States", "USA")));
        // 不同国家不能误删
        assertEquals(List.of("CN", "United States", "Japan"),
                CountryNormalizer.dedupeByCountry(List.of("CN", "United States", "Japan")));
        // 单元素 / null / 空列表原样返回
        assertEquals(List.of("CN"), CountryNormalizer.dedupeByCountry(List.of("CN")));
        assertNull(CountryNormalizer.dedupeByCountry(null));
        assertTrue(CountryNormalizer.dedupeByCountry(List.of()).isEmpty());
        // 识别不了的标签按原文小写去重，同一段自由文本不重复入库
        assertEquals(List.of("Atlantis"),
                CountryNormalizer.dedupeByCountry(List.of("Atlantis", "atlantis")));
    }
}
