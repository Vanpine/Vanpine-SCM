package cn.greensmartplanet.gsc.framework.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * JwtAuthenticationFilter 对 /internal/** 的跳过逻辑测试。
 * <p>
 * 背景：/internal/** 是服务间 Feign 专用接口，安全边界是
 * 安全组 → 网关 InternalBlockWebFilter → 服务的 InternalAuthFilter（X-Internal-Secret）。
 * 共享密钥能调所有 /internal/**，比只代表单个用户的 JWT 更强，
 * 因此内部调用不需要再跑一遍 JWT 解析（白名单 + 权限缓存 = 两次跨公网 Redis 往返）。
 * <p>
 * 必须保留 JWT 的例外：/internal/ai/tool —— 它在无工具令牌时回退登录态。
 *
 * @author gsc
 */
class JwtAuthenticationFilterInternalSkipTest {

    private static final String TOKEN = "test-access-token";

    @Test
    @DisplayName("/internal/** → shouldNotFilter 返回 true")
    void internalPath_skips() {
        JwtAuthenticationFilter filter = newFilter();

        assertThat(filter.shouldNotFilter(new MockHttpServletRequest("GET", "/internal/trade/contracts"))).isTrue();
        assertThat(filter.shouldNotFilter(new MockHttpServletRequest("POST", "/internal/risk/events"))).isTrue();
        // 其它服务的 /internal/ai/* 也跳过
        assertThat(filter.shouldNotFilter(new MockHttpServletRequest("POST", "/internal/ai/delivery/list"))).isTrue();
    }

    @Test
    @DisplayName("/internal/ai/tool → 不跳过（无工具令牌时回退登录态，仍需 JWT）")
    void aiToolPath_doesNotSkip() {
        JwtAuthenticationFilter filter = newFilter();

        assertThat(filter.shouldNotFilter(new MockHttpServletRequest("POST", "/internal/ai/tool"))).isFalse();
    }

    @Test
    @DisplayName("/api/** 与 /internal 前缀相似的路径 → 不跳过")
    void nonInternalPath_doesNotSkip() {
        JwtAuthenticationFilter filter = newFilter();

        assertThat(filter.shouldNotFilter(new MockHttpServletRequest("GET", "/api/admin/contracts"))).isFalse();
        // 仅前缀相同但不是 /internal/ 下的路径
        assertThat(filter.shouldNotFilter(new MockHttpServletRequest("GET", "/internal-api/x"))).isFalse();
    }

    @Test
    @DisplayName("内部接口实际请求：放行且完全不碰 Redis / JWT")
    void internalRequest_skipsJwtAndRedis() throws Exception {
        JwtTokenProvider jwtTokenProvider = mock(JwtTokenProvider.class);
        @SuppressWarnings("unchecked")
        RedisTemplate<String, Object> redisTemplate = mock(RedisTemplate.class);
        JwtAuthenticationFilter filter = newFilter(jwtTokenProvider, redisTemplate);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/internal/trade/contracts");
        request.addHeader("Authorization", "Bearer " + TOKEN);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).as("应放行到下游").isNotNull();
        assertThat(response.getStatus()).isEqualTo(200);
        verifyNoInteractions(redisTemplate);
        verifyNoInteractions(jwtTokenProvider);
    }

    private JwtAuthenticationFilter newFilter() {
        return newFilter(mock(JwtTokenProvider.class), newRedisTemplate());
    }

    private JwtAuthenticationFilter newFilter(JwtTokenProvider jwtTokenProvider,
                                              RedisTemplate<String, Object> redisTemplate) {
        @SuppressWarnings("unchecked")
        ObjectProvider<PermissionProvider> permissionProvider = mock(ObjectProvider.class);
        return new JwtAuthenticationFilter(jwtTokenProvider, redisTemplate, permissionProvider,
                mock(PermissionCache.class));
    }

    @SuppressWarnings("unchecked")
    private RedisTemplate<String, Object> newRedisTemplate() {
        return mock(RedisTemplate.class);
    }
}
