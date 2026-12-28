package cn.greensmartplanet.gsc.risk.service.impl;

import cn.greensmartplanet.gsc.api.risk.dto.RiskIntelCountryRiskDTO;
import cn.greensmartplanet.gsc.api.risk.dto.RiskIntelEventBriefDTO;
import cn.greensmartplanet.gsc.api.risk.dto.RiskIntelOverviewDTO;
import cn.greensmartplanet.gsc.api.risk.dto.RiskIntelTypeCountDTO;
import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.PropertyAccessor;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.jsontype.impl.LaissezFaireSubTypeValidator;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.serializer.Jackson2JsonRedisSerializer;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 工作台概览缓存的可序列化性验证。
 * <p>
 * 为什么单独测这一条：概览 DTO 里带 {@code LocalDateTime}（事件发布时间）和嵌套泛型集合，
 * 而项目的 Redis 序列化器是「JSON + 默认类型信息」的特制 ObjectMapper ——
 * 只要有一处还原不回来，缓存就会永远 miss（异常被 catch 住，静默退化成每次都查库），
 * 表面上不报错，实际上优化等于没做。
 * <p>
 * 这里复制 {@code RedisConfig} 的序列化配置，做一次「存 → 取」往返，逐字段核对。
 *
 * @author gsc
 */
class RiskOverviewCacheSerializationTest {

    /** 与 RedisConfig#redisTemplate 完全一致的序列化器 */
    private static Jackson2JsonRedisSerializer<Object> redisSerializer() {
        // Spring Boot 的 Web ObjectMapper 自带 JavaTimeModule（LocalDateTime 靠它），必须一起注册
        ObjectMapper base = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        ObjectMapper redisMapper = base.copy();
        redisMapper.setVisibility(PropertyAccessor.ALL, JsonAutoDetect.Visibility.ANY);
        redisMapper.activateDefaultTyping(LaissezFaireSubTypeValidator.instance,
                ObjectMapper.DefaultTyping.NON_FINAL);
        return new Jackson2JsonRedisSerializer<>(redisMapper, Object.class);
    }

    @Test
    @DisplayName("概览 DTO 经 Redis 序列化器往返后，时间与嵌套集合都不丢")
    void overviewDto_roundTripThroughRedisSerializer() {
        LocalDateTime publishedAt = LocalDateTime.of(2026, 12, 27, 9, 30, 15);
        RiskIntelOverviewDTO source = RiskIntelOverviewDTO.builder()
                .highSeverity24h(5)
                .todayNew(12)
                .countryCount(1)
                .sourceCount(3)
                .countries(List.of(RiskIntelCountryRiskDTO.builder()
                        .countryCode("CN").nameZh("中国").eventCount(6)
                        .highCount(2).maxSeverity(88).build()))
                .types(List.of(new RiskIntelTypeCountDTO("POLICY", 4)))
                .latest(List.of(RiskIntelEventBriefDTO.builder()
                        .id("2136775323245498369")
                        .title("商务部新增稀土出口许可要求")
                        .eventType("EXPORT_CONTROL")
                        .severity(88)
                        .countryNameZh("中国")
                        .publishedAt(publishedAt)
                        .url("https://example.com/news/1")
                        .build()))
                .build();

        Jackson2JsonRedisSerializer<Object> serializer = redisSerializer();
        Object restored = serializer.deserialize(serializer.serialize(source));

        assertTrue(restored instanceof RiskIntelOverviewDTO, "必须还原成原类型，不能退化成 Map");
        RiskIntelOverviewDTO hit = (RiskIntelOverviewDTO) restored;
        assertEquals(5, hit.getHighSeverity24h());
        assertEquals(12, hit.getTodayNew());
        assertEquals(3, hit.getSourceCount());

        assertEquals(1, hit.getCountries().size());
        assertEquals("CN", hit.getCountries().get(0).getCountryCode());
        assertEquals(88, hit.getCountries().get(0).getMaxSeverity());

        assertEquals(1, hit.getTypes().size());
        assertEquals("POLICY", hit.getTypes().get(0).getEventType());
        assertEquals(4, hit.getTypes().get(0).getCount());

        assertEquals(1, hit.getLatest().size());
        RiskIntelEventBriefDTO event = hit.getLatest().get(0);
        assertEquals("商务部新增稀土出口许可要求", event.getTitle());
        assertNotNull(event.getPublishedAt(), "发布时间不能在往返中丢失");
        assertEquals(publishedAt, event.getPublishedAt(), "发布时间必须精确到秒一致");
    }
}
