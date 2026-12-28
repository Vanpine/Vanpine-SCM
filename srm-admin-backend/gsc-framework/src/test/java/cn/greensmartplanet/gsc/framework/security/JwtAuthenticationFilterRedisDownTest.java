package cn.greensmartplanet.gsc.framework.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * JwtAuthenticationFilter 在鉴权依赖不可用时的边界测试。
 * <p>
 * 回归背景（2026-12 生产日志）：笔记本睡眠/唤醒后池里的 TCP 被服务端或 NAT 静默丢弃，
 * 下一次请求要么触发 {@code Connection reset}，要么更常见——连接既没断也没响应，
 * Lettuce 一直等到命令超时抛 {@code QueryTimeoutException}。
 * 原实现只捕获 {@code RedisConnectionFailureException | RedisSystemException}，
 * 命令超时不在其中，异常直接逃出过滤器变成 500 + 完整堆栈。
 * <p>
 * 这里锁住两条语义（两种失败形态都要覆盖）：
 * <ul>
 *   <li>返回 503（依赖不可用），不是 500（代码缺陷）</li>
 *   <li><b>不放行</b> —— 白名单校验是登出/踢人的依据，Redis 挂了也不能跳过</li>
 * </ul>
 *
 * @author gsc
 */
class JwtAuthenticationFilterRedisDownTest {

    /** 测试用 access token（内容不参与解析，签名校验已 mock 掉） */
    private static final String TOKEN = "test-access-token";

    @Test
    @DisplayName("Redis 连接失败 → 503 且不放行到下游")
    void redisDown_returns503AndStopsChain() throws Exception {
        assertRejectedWith503(new RedisConnectionFailureException("redis down"));
    }

    @Test
    @DisplayName("Redis 命令超时（睡眠唤醒后最常见）→ 503 而不是 500")
    void redisCommandTimeout_returns503AndStopsChain() throws Exception {
        // 连接没断、命令没回 → Lettuce 抛 QueryTimeoutException（TransientDataAccessException）
        assertRejectedWith503(new QueryTimeoutException("Redis command timed out"));
    }

    @Test
    @DisplayName("权限缓存回源 DB 失败 → 同样 503（鉴权依赖不可用）")
    void permissionLoadFails_returns503() throws Exception {
        assertRejectedWith503(new DataAccessResourceFailureException("db down"));
    }

    @Test
    @DisplayName("白名单读取首次超时但重试成功 → 正常放行，不返回 503")
    void whitelistReadRetry_recoversRequest() throws Exception {
        // 1. Token 合法
        JwtTokenProvider jwtTokenProvider = mock(JwtTokenProvider.class);
        when(jwtTokenProvider.validateToken(TOKEN)).thenReturn(true);
        when(jwtTokenProvider.getTokenType(TOKEN)).thenReturn(JwtTokenProvider.TOKEN_TYPE_ACCESS);
        when(jwtTokenProvider.getUserIdFromToken(TOKEN)).thenReturn(1L);

        // 2. 白名单第一次抛超时，第二次返回真实 Token
        @SuppressWarnings("unchecked")
        RedisTemplate<String, Object> redisTemplate = mock(RedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, Object> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get("accessToken:1"))
                .thenThrow(new QueryTimeoutException("Redis command timed out"))
                .thenReturn(TOKEN);

        // 3. 权限缓存返回空列表（本用例只关心白名单重试）
        PermissionCache permissionCache = mock(PermissionCache.class);
        when(permissionCache.load(eq(1L), any())).thenReturn(List.of());

        @SuppressWarnings("unchecked")
        ObjectProvider<PermissionProvider> permissionProvider = mock(ObjectProvider.class);
        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(
                jwtTokenProvider, redisTemplate, permissionProvider, permissionCache);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/admin/contracts");
        request.addHeader("Authorization", "Bearer " + TOKEN);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).as("重试成功后应正常放行").isNotNull();
        assertThat(response.getStatus()).isEqualTo(200);
        verify(valueOps, times(2)).get("accessToken:1");
    }

    /**
     * 构造一个"JWT 合法但 Redis 读取抛指定异常"的过滤器，断言返回 503 且不放行。
     *
     * @param failure 模拟的 DataAccessException
     */
    private void assertRejectedWith503(RuntimeException failure) throws Exception {
        // 1. Token 本身是合法的 access token（故障点在依赖，不在 JWT）
        JwtTokenProvider jwtTokenProvider = mock(JwtTokenProvider.class);
        when(jwtTokenProvider.validateToken(TOKEN)).thenReturn(true);
        when(jwtTokenProvider.getTokenType(TOKEN)).thenReturn(JwtTokenProvider.TOKEN_TYPE_ACCESS);

        // 2. 白名单读取直接抛指定异常
        @SuppressWarnings("unchecked")
        RedisTemplate<String, Object> redisTemplate = mock(RedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, Object> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenThrow(failure);

        @SuppressWarnings("unchecked")
        ObjectProvider<PermissionProvider> permissionProvider = mock(ObjectProvider.class);

        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(
                jwtTokenProvider, redisTemplate, permissionProvider, mock(PermissionCache.class));

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/admin/contracts");
        request.addHeader("Authorization", "Bearer " + TOKEN);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus())
                .as("%s 应返回 503，不能是 500", failure.getClass().getSimpleName())
                .isEqualTo(503);
        assertThat(chain.getRequest())
                .as("白名单校验失败时不得放行到下游过滤器链")
                .isNull();
        assertThat(response.getContentAsString()).contains("503");
    }
}
