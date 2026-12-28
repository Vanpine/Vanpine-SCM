package cn.greensmartplanet.gsc.framework.security;

import cn.greensmartplanet.gsc.framework.tenant.TenantContextHolder;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.stream.Collectors;

/**
 * JWT 认证过滤器 — 每次请求进来时，从Token中解析用户身份，从Redis中读取权限
 * <p>
 * 这是整个安全体系的"守门员"：
 * 1. 从请求头拿 Token
 * 2. 解析 Token → 得到 userId、tenantId、用户名
 * 3. 从 Redis 读取权限缓存（miss 时回源 DB）
 * 4. 把租户ID放入 TenantContextHolder
 * 5. 把用户信息告诉 Spring Security（这样后续 @PreAuthorize 注解才能生效）
 * <p>
 * 权限不存 JWT → 管理员修改角色权限后，清除 Redis 缓存即可实时生效，无需用户重新登录。
 * <p>
 * 微服务拆分：PermissionProvider 改用 ObjectProvider 延迟解析，
 * 无权限实现的服务降级为空权限列表（只认证不授权）。
 * <p>
 * 不处理的请求：{@code /internal/**} 由 InternalAuthFilter 的共享密钥鉴权，
 * 见 {@link #shouldNotFilter(HttpServletRequest)}。
 *
 * @author gsc
 */
@Slf4j
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    /** 内部接口前缀：服务间调用专用，鉴权由 InternalAuthFilter 的共享密钥负责 */
    private static final String INTERNAL_PREFIX = "/internal/";

    /** 例外：该接口无工具令牌时回退登录态，仍需 JWT 认证 */
    private static final String AI_TOOL_PATH = "/internal/ai/tool";

    /** 白名单读取失败后的重试间隔（毫秒） */
    private static final long WHITELIST_RETRY_MILLIS = 100;

    private final JwtTokenProvider jwtTokenProvider;
    private final RedisTemplate<String, Object> redisTemplate;
    private final ObjectProvider<PermissionProvider> permissionProvider;
    private final PermissionCache permissionCache;

    public JwtAuthenticationFilter(JwtTokenProvider jwtTokenProvider,
                                   RedisTemplate<String, Object> redisTemplate,
                                   ObjectProvider<PermissionProvider> permissionProvider,
                                   PermissionCache permissionCache) {
        this.jwtTokenProvider = jwtTokenProvider;
        this.redisTemplate = redisTemplate;
        this.permissionProvider = permissionProvider;
        this.permissionCache = permissionCache;
    }

    /**
     * 跳过内部接口的 JWT 解析
     * <p>
     * /internal/** 是服务间 Feign 专用接口（SecurityConfig 里 permitAll），
     * 真正的边界是三道：安全组 → 网关 InternalBlockWebFilter（一律 403）
     * → 本服务的 InternalAuthFilter（X-Internal-Secret 常量时间比较）。
     * 该密钥能调所有 /internal/**，比只代表单个用户的 JWT 更强，
     * 再跑一遍 JWT 解析（白名单 + 权限缓存两次 Redis 往返）不增加任何安全性。
     * <p>
     * 例外 /internal/ai/tool：它在没有工具令牌时会回退登录态，必须保留 JWT 认证。
     *
     * @param request 当前请求
     * @return true 表示本过滤器不处理该请求
     */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return uri.startsWith(INTERNAL_PREFIX) && !AI_TOOL_PATH.equals(uri);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        // 第1步：从请求头提取Token
        String token = extractToken(request);

        // 第2步：Token存在且有效，类型为 access，且在Redis白名单中，才解析。
        // 整段包在 try 里：Redis 连接假死时 isValidToken / loadPermissions 都会抛异常，
        // 不捕获会变成 500 堆栈（机器睡眠/空闲超时后 NAT 回收 TCP 是常见诱因）。
        try {
            if (StringUtils.hasText(token) && jwtTokenProvider.validateToken(token)
                    && isAccessToken(token) && isValidToken(token, response)) {
                // 第3步：从Token中解析出用户信息
                Long userId = jwtTokenProvider.getUserIdFromToken(token);
                Long tenantId = jwtTokenProvider.getTenantIdFromToken(token);
                String tenantCode = jwtTokenProvider.getTenantCodeFromToken(token);
                String username = jwtTokenProvider.getUsernameFromToken(token);
                Long firmId = jwtTokenProvider.getFirmIdFromToken(token);
                List<String> roles = jwtTokenProvider.getRolesFromToken(token);

                // 第4步：从 Redis 读取权限缓存，miss 时回源 DB 并写入缓存
                List<String> permissions = loadPermissions(userId);

                // 第5步：把租户信息放入 ThreadLocal
                if (tenantId != null) TenantContextHolder.setTenantId(tenantId);
                if (tenantCode != null) TenantContextHolder.setTenantCode(tenantCode);

                // 第6步：权限列表转 Spring Security 格式
                List<SimpleGrantedAuthority> authorities = permissions.stream()
                        .map(SimpleGrantedAuthority::new)
                        .collect(Collectors.toList());

                // 第7步：构建 JwtUserDetails 并设置认证
                JwtUserDetails userDetails = JwtUserDetails.builder()
                        .userId(userId).tenantId(tenantId).tenantCode(tenantCode)
                        .username(username).firmId(firmId).roles(roles).authorities(authorities).build();
                UsernamePasswordAuthenticationToken authentication =
                        new UsernamePasswordAuthenticationToken(userDetails, null, authorities);
                SecurityContextHolder.getContext().setAuthentication(authentication);
            }
        } catch (DataAccessException e) {
            // 鉴权依赖（Redis 白名单 / 权限缓存回源 DB）不可用 → 不能放行：
            // 登出、踢人都依赖白名单，放行等于绕过安全校验。
            // 返回 503 而不是 500：这是依赖不可用，不是代码缺陷，前端可提示稍后重试。
            //
            // ⚠️ 必须捕获 DataAccessException 而不是只捕获 ConnectionFailure/SystemException：
            // 笔记本睡眠/唤醒或网络抖动后，连接可能"半死"——命令既没报连接断开、也没返回，
            // Lettuce 等到命令超时（spring.data.redis.timeout=3s）抛的是
            // QueryTimeoutException（TransientDataAccessException 子类），不是连接异常。
            // 只捕获连接异常会让这种情况逃出过滤器，变成 500 + 完整堆栈。
            log.warn("鉴权依赖不可用，拒绝本次鉴权: {}", e.getMessage());
            response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("{\"code\":503,\"message\":\"服务暂时不可用，请稍后重试\"}");
            return;
        }

        // 第9步：无论如何都继续往下走（没Token也放行，由SecurityConfig决定是否拦截）
        filterChain.doFilter(request, response);
    }

    /**
     * 加载权限：版本一致则用缓存，否则回源 DB 并回写
     * <p>
     * 版本比对交给 PermissionCache —— 权限变更时递增 permsVersion 即可判定失效，
     * 不依赖「删缓存」这一副作用，避免缓存仍在但权限已陈旧的窗口。
     */
    private List<String> loadPermissions(Long userId) {
        return permissionCache.load(userId, permissionProvider.getIfAvailable());
    }

    /**
     * 类型校验：鉴权过滤器只认 access token，refresh token 不能当登录凭证用
     */
    private boolean isAccessToken(String token) {
        return JwtTokenProvider.TOKEN_TYPE_ACCESS.equals(jwtTokenProvider.getTokenType(token));
    }

    /**
     * 白名单校验：Token 必须在 Redis 中存在且一致才有效
     * 无效时检查是否有踢出原因，有则返回具体错误消息给前端
     */
    private boolean isValidToken(String token, HttpServletResponse response) throws IOException {
        Long userId = jwtTokenProvider.getUserIdFromToken(token);
        String storedToken = (String) getWithRetry("accessToken:" + userId);
        if (token.equals(storedToken)) return true;  // Token 有效
        // Token 无效 → 检查是否有踢出原因
        String reason = (String) redisTemplate.opsForValue().get("kickReason:" + userId);
        if (reason != null) {
            redisTemplate.delete("kickReason:" + userId);  // 只提示一次
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("{\"code\":401,\"message\":\"" + reason + "\"}");
            return false;
        }
        return false;  // 普通过期，无特殊原因
    }

    /**
     * 读取 Token 白名单，失败重试一次
     * <p>
     * 白名单是纯幂等读，跨公网 Redis 偶发命令超时（睡眠唤醒 / NAT 静默回收 TCP 后连接假死）
     * 时换一次重试即可恢复；不重试的话单次超时直接变成 503，
     * 用户会看到整页"服务暂时不可用"。
     * <p>
     * 重试仍失败则原样抛出，由 doFilterInternal 统一转成 503（不放行）。
     *
     * @param key 白名单 key
     * @return 白名单中保存的 Token，不存在为 null
     */
    private Object getWithRetry(String key) {
        try {
            return redisTemplate.opsForValue().get(key);
        } catch (DataAccessException e) {
            log.warn("白名单读取失败，{}ms 后重试一次: key={}, cause={}", WHITELIST_RETRY_MILLIS, key, e.getMessage());
            try {
                Thread.sleep(WHITELIST_RETRY_MILLIS);
            } catch (InterruptedException ie) {
                // 线程被中断（如服务关闭）：恢复中断标记并放弃重试
                Thread.currentThread().interrupt();
                throw e;
            }
            return redisTemplate.opsForValue().get(key);
        }
    }

    /**
     * 从请求头提取 Bearer Token
     */
    private String extractToken(HttpServletRequest request) {
        String bearerToken = request.getHeader("Authorization");
        if (StringUtils.hasText(bearerToken) && bearerToken.startsWith("Bearer ")) {
            return bearerToken.substring(7);
        }
        return null;
    }
}
