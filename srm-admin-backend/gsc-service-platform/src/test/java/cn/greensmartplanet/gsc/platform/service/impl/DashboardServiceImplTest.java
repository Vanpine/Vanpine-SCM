package cn.greensmartplanet.gsc.platform.service.impl;

import cn.greensmartplanet.gsc.api.delivery.DeliveryStatsClient;
import cn.greensmartplanet.gsc.api.delivery.dto.DeliveryStatsDTO;
import cn.greensmartplanet.gsc.api.risk.RiskIntelClient;
import cn.greensmartplanet.gsc.api.risk.dto.RiskIntelOverviewDTO;
import cn.greensmartplanet.gsc.api.trade.TradeStatsClient;
import cn.greensmartplanet.gsc.api.trade.dto.TradeStatsDTO;
import cn.greensmartplanet.gsc.common.result.R;
import cn.greensmartplanet.gsc.platform.mapper.DashboardStatsMapper;
import cn.greensmartplanet.gsc.platform.mapper.NotificationMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;

/**
 * 工作台 BFF 的降级契约：下游任一域不可用时，工作台必须照常渲染而不是整页 500
 * <p>
 * 回归背景（2026-12-26）：trade 侧一次瞬时 Redis 抖动让 {@code JwtAuthenticationFilter}
 * 返回 503，platform 的 Feign 调用直接抛 {@code FeignException}，
 * 整个工作台变成 500 —— 因为项目里的 {@code XxxClientFallbackFactory} 实际不生效
 * （classpath 无 CircuitBreaker 实现，{@code spring.cloud.openfeign.circuitbreaker.enabled} 也没开）。
 * 现在 {@code DashboardServiceImpl} 自己兜底，这条用例把行为钉死。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DashboardServiceImplTest {

    @Mock
    private DashboardStatsMapper dashboardStatsMapper;
    @Mock
    private NotificationMapper notificationMapper;
    @Mock
    private TradeStatsClient tradeStatsClient;
    @Mock
    private DeliveryStatsClient deliveryStatsClient;
    @Mock
    private RiskIntelClient riskIntelClient;

    @InjectMocks
    private DashboardServiceImpl service;

    /** 模拟下游 503：Feign 抛运行时异常，与线上表现一致 */
    private static RuntimeException downstream503() {
        return new IllegalStateException("feign.FeignException$ServiceUnavailable: [503] during [GET]");
    }

    @Test
    @DisplayName("交易域 503：工作台仍返回，采购指标降级为 0")
    void getDashboard_tradeUnavailable_degradesToZero() {
        when(tradeStatsClient.getDashboardStats(any())).thenThrow(downstream503());
        when(deliveryStatsClient.getDashboardStats(any())).thenReturn(R.ok(new DeliveryStatsDTO()));
        when(riskIntelClient.getOverview(anyInt(), anyInt())).thenReturn(R.ok(RiskIntelOverviewDTO.empty()));

        Map<String, Object> result = assertDoesNotThrow(
                () -> service.getDashboard(13L, List.of("BUYER"), 24));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> stats = (List<Map<String, Object>>) result.get("stats");
        assertNotNull(stats, "下游失败也必须返回 stats 容器");
        assertEquals(4, stats.size(), "采购视角仍有 4 张指标卡");
        stats.forEach(card -> assertEquals(0L, card.get("value"),
                "交易域不可用时指标应降级为 0，而不是让整页报错：" + card.get("label")));
    }

    @Test
    @DisplayName("交付域 503：同样降级，不影响交易域数字")
    void getDashboard_deliveryUnavailable_degradesOnlyDelivery() {
        TradeStatsDTO trade = new TradeStatsDTO();
        trade.setInquiryActive(7);
        when(tradeStatsClient.getDashboardStats(any())).thenReturn(R.ok(trade));
        when(deliveryStatsClient.getDashboardStats(any())).thenThrow(downstream503());
        when(riskIntelClient.getOverview(anyInt(), anyInt())).thenReturn(R.ok(RiskIntelOverviewDTO.empty()));

        Map<String, Object> result = assertDoesNotThrow(
                () -> service.getDashboard(13L, List.of("BUYER"), 24));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> stats = (List<Map<String, Object>>) result.get("stats");
        Map<String, Object> inquiry = stats.stream()
                .filter(c -> "进行中询盘".equals(c.get("label"))).findFirst().orElseThrow();
        Map<String, Object> accept = stats.stream()
                .filter(c -> "待验收交付".equals(c.get("label"))).findFirst().orElseThrow();

        assertEquals(7L, inquiry.get("value"), "交易域正常时数字应保留");
        assertEquals(0L, accept.get("value"), "交付域不可用时降级为 0");
    }

    @Test
    @DisplayName("风险域 503：riskIntel 返回空概览而不是 null，前端无需判空")
    void getDashboard_riskUnavailable_returnsEmptyOverview() {
        when(tradeStatsClient.getDashboardStats(any())).thenReturn(R.ok(new TradeStatsDTO()));
        when(deliveryStatsClient.getDashboardStats(any())).thenReturn(R.ok(new DeliveryStatsDTO()));
        when(riskIntelClient.getOverview(anyInt(), anyInt())).thenThrow(downstream503());

        Map<String, Object> result = assertDoesNotThrow(
                () -> service.getDashboard(13L, List.of("BUYER"), 24));

        Object risk = result.get("riskIntel");
        assertTrue(risk instanceof RiskIntelOverviewDTO, "必须返回空概览对象，不能是 null");
        assertEquals(0, ((RiskIntelOverviewDTO) risk).getHighSeverity24h());
    }

    @Test
    @DisplayName("超管：交易域 503 时平台合同总数降级为 0，租户计数照常走本地库")
    void getDashboard_superAdmin_tradeUnavailable() {
        when(dashboardStatsMapper.countTenantByStatuses(any())).thenReturn(5L);
        when(tradeStatsClient.getDashboardStats(isNull())).thenThrow(downstream503());
        when(riskIntelClient.getOverview(anyInt(), anyInt())).thenReturn(R.ok(RiskIntelOverviewDTO.empty()));

        Map<String, Object> result = assertDoesNotThrow(
                () -> service.getDashboard(null, List.of("SUPER_ADMIN"), 24));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> stats = (List<Map<String, Object>>) result.get("stats");
        Map<String, Object> tenantCard = stats.stream()
                .filter(c -> "租户总数".equals(c.get("label"))).findFirst().orElseThrow();
        Map<String, Object> contractCard = stats.stream()
                .filter(c -> "平台合同总数".equals(c.get("label"))).findFirst().orElseThrow();

        assertEquals(5L, tenantCard.get("value"), "本地库计数不受下游故障影响");
        assertEquals(0L, contractCard.get("value"), "交易域不可用时合同总数降级为 0");
    }

    @Test
    @DisplayName("越权回归：采购用户拿不到超管视角（角色只认登录态，不认前端传值）")
    void getDashboard_buyerNeverSeesSuperAdminPanel() {
        when(tradeStatsClient.getDashboardStats(any())).thenReturn(R.ok(new TradeStatsDTO()));
        when(deliveryStatsClient.getDashboardStats(any())).thenReturn(R.ok(new DeliveryStatsDTO()));
        when(riskIntelClient.getOverview(anyInt(), anyInt())).thenReturn(R.ok(RiskIntelOverviewDTO.empty()));

        Map<String, Object> result = service.getDashboard(13L, List.of("BUYER"), 24);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> stats = (List<Map<String, Object>>) result.get("stats");
        List<Object> labels = stats.stream().map(c -> c.get("label")).toList();
        assertFalse(labels.contains("租户总数"), "采购用户不能看到全平台租户总数");
        assertFalse(labels.contains("平台合同总数"), "采购用户不能看到全平台合同总数");
    }

    @Test
    @DisplayName("无角色声明：返回空面板而不是抛异常")
    void getDashboard_noRoles_returnsEmptyPanel() {
        when(riskIntelClient.getOverview(anyInt(), anyInt())).thenReturn(R.ok(RiskIntelOverviewDTO.empty()));

        Map<String, Object> result = assertDoesNotThrow(() -> service.getDashboard(13L, List.of(), 24));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> stats = (List<Map<String, Object>>) result.get("stats");
        assertTrue(stats.isEmpty(), "无角色时不应返回任何指标卡");
    }
}
