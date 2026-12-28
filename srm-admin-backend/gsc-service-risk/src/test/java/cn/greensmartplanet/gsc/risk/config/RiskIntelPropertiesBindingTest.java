package cn.greensmartplanet.gsc.risk.config;

import cn.greensmartplanet.gsc.risk.enums.RiskEventType;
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
    @DisplayName("application.yml 能完整绑定：各源地址齐全、限频 ≥ 5 秒")
    void bindShippedYaml() throws Exception {
        RiskIntelProperties properties = bindApplicationYml();

        RiskIntelProperties.Sources sources = properties.getSources();
        assertEquals("https://api.gdeltproject.org/api/v2/doc/doc", sources.getGdelt().getUrl());
        assertEquals("https://www.gdacs.org/xml/rss.xml", sources.getGdacs().getUrl());
        assertEquals("https://www.federalregister.gov/api/v1/documents.json",
                sources.getFederalRegister().getUrl());

        // 限频必须真实生效：所有源不少于 5 秒；GDELT 放宽到 15 秒且单轮只打一次
        // （实测该源有未公开的按 IP 请求配额，重试只会更快耗尽它）
        assertEquals(15_000L, sources.getGdelt().getMinIntervalMillis());
        assertEquals(1, sources.getGdelt().getMaxAttempts());
        assertTrue(sources.getGdacs().getMinIntervalMillis() >= 5_000L);
        assertTrue(sources.getFederalRegister().getMinIntervalMillis() >= 5_000L);

        // 所有源默认启用
        assertTrue(sources.getGdelt().isEnabled());
        assertTrue(sources.getGdacs().isEnabled());
        assertTrue(sources.getFederalRegister().isEnabled());

        // 联邦公报：机构与类型列表不能为空，否则查回来的全是无关文件
        assertFalse(sources.getFederalRegister().getAgencies().isEmpty());
        assertFalse(sources.getFederalRegister().getTypes().isEmpty());
        assertFalse(sources.getGdelt().getQuery().isBlank());

        // RSS 新闻源：code/url 必须齐全（缺失会导致采集器注册失败或打空地址），
        // 兜底类型必须中性 —— 设成具体类型会把所有未识别新闻都打成那个类型
        assertFalse(sources.getNewsFeeds().isEmpty(), "news-feeds 不能为空，否则没有新闻来源");
        sources.getNewsFeeds().forEach(feed -> {
            assertFalse(feed.getCode() == null || feed.getCode().isBlank(), "RSS 源必须有 code");
            assertTrue(feed.getUrl() != null && feed.getUrl().startsWith("https://"),
                    "RSS 源地址必须是 https：" + feed.getCode());
            assertTrue(feed.getMinIntervalMillis() >= 5_000L, "RSS 源限频不能低于 5 秒");
            assertEquals(RiskEventType.OTHER, feed.getFallbackType(),
                    "兜底类型必须中性，否则未识别新闻会被整体误分类：" + feed.getCode());
        });

        // 去重与重试参数
        assertEquals(24, properties.getDedup().getWindowHours());
        assertEquals(5, properties.getDedup().getSimhashHammingDistance());
        assertEquals(3, properties.getHttp().getMaxAttempts());
    }

    private RiskIntelProperties bindApplicationYml() throws Exception {
        List<PropertySource<?>> sources = new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yml"));
        Binder binder = new Binder(ConfigurationPropertySources.from(sources));
        return binder.bind("gsc.risk-intel", Bindable.of(RiskIntelProperties.class))
                .orElseThrow(() -> new IllegalStateException("application.yml 中缺少 gsc.risk-intel 配置"));
    }
}
