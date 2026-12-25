package cn.greensmartplanet.gsc.risk.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 配置绑定自检：直接读随包发布的 application.yml 并绑定到 RiskIntelProperties。
 * <p>
 * 防止两类线上事故：
 * <ol>
 *   <li>YAML 键写错（如 federal-register 拼错）导致源地址为 null，采集全线静默失败；</li>
 *   <li>限频配置丢失，默认值意外变成 0 而绕过「1 请求 / 5–10 秒」的约束。</li>
 * </ol>
 *
 * @author gsc
 */
class RiskIntelPropertiesBindingTest {

    @Test
    @DisplayName("application.yml 能完整绑定：六个源地址齐全、限频 ≥ 5 秒")
    void bindShippedYaml() throws Exception {
        RiskIntelProperties properties = bindApplicationYml();

        RiskIntelProperties.Sources sources = properties.getSources();
        assertEquals("https://api.gdeltproject.org/api/v2/doc/doc", sources.getGdelt().getUrl());
        assertEquals("https://www.gdacs.org/xml/rss.xml", sources.getGdacs().getUrl());
        assertEquals("https://www.federalregister.gov/api/v1/documents.json",
                sources.getFederalRegister().getUrl());
        assertEquals("https://sanctionslistservice.ofac.treas.gov/api/PublicationPreview/exports/SDN.CSV",
                sources.getOfac().getUrl());
        assertEquals("https://data.opensanctions.org/datasets/latest/sanctions/index.json",
                sources.getOpensanctions().getIndexUrl());
        assertEquals("https://scsanctions.un.org/resources/xml/en/consolidated.xml", sources.getUn().getUrl());

        // 限频必须真实生效：GDELT 5 秒，其余源不少于 5 秒
        assertEquals(5_000L, sources.getGdelt().getMinIntervalMillis());
        assertTrue(sources.getGdacs().getMinIntervalMillis() >= 5_000L);
        assertTrue(sources.getFederalRegister().getMinIntervalMillis() >= 5_000L);
        assertTrue(sources.getOfac().getMinIntervalMillis() >= 5_000L);
        assertTrue(sources.getOpensanctions().getMinIntervalMillis() >= 5_000L);
        assertTrue(sources.getUn().getMinIntervalMillis() >= 5_000L);

        // 所有源默认启用
        assertTrue(sources.getGdelt().isEnabled());
        assertTrue(sources.getGdacs().isEnabled());
        assertTrue(sources.getFederalRegister().isEnabled());
        assertTrue(sources.getOfac().isEnabled());
        assertTrue(sources.getOpensanctions().isEnabled());
        assertTrue(sources.getUn().isEnabled());

        // 联邦公报：机构与类型列表不能为空，否则查回来的全是无关文件
        assertFalse(sources.getFederalRegister().getAgencies().isEmpty());
        assertFalse(sources.getFederalRegister().getTypes().isEmpty());
        assertFalse(sources.getGdelt().getQuery().isBlank());

        // 去重与重试参数
        assertEquals(24, properties.getDedup().getWindowHours());
        assertEquals(5, properties.getDedup().getSimhashHammingDistance());
        assertEquals(3, properties.getHttp().getMaxAttempts());
        assertTrue(properties.getHttp().getBulkReadTimeoutMillis()
                > properties.getHttp().getReadTimeoutMillis(), "全量名单下载必须有更长读超时");
    }

    private RiskIntelProperties bindApplicationYml() throws Exception {
        List<PropertySource<?>> sources = new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yml"));
        Binder binder = new Binder(ConfigurationPropertySources.from(sources));
        return binder.bind("gsc.risk-intel", Bindable.of(RiskIntelProperties.class))
                .orElseThrow(() -> new IllegalStateException("application.yml 中缺少 gsc.risk-intel 配置"));
    }
}
