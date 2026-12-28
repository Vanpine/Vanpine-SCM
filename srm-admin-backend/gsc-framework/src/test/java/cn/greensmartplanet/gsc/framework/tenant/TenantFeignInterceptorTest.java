package cn.greensmartplanet.gsc.framework.tenant;

import cn.greensmartplanet.gsc.common.constant.SystemConstants;
import feign.RequestTemplate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * TenantFeignInterceptor 透传内容测试。
 * <p>
 * 安全要求：服务间调用只带内部密钥 + 租户头，<b>不转发用户的 Authorization</b>。
 * 下游 TenantFilter 只要密钥校验通过就直接读 X-Tenant-Id 头，从不回看 JWT，
 * 所以取消转发不会影响租户解析，只是消除了凭据向每个下游扩散的泄露面。
 *
 * @author gsc
 */
class TenantFeignInterceptorTest {

    private static final String INTERNAL_SECRET = "test-internal-secret";

    @AfterEach
    void clearRequestContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    @DisplayName("透传内部密钥与租户头，但不转发 Authorization")
    void forwardsTenantHeadersButNotAuthorization() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/admin/contracts");
        request.addHeader(SystemConstants.HEADER_TENANT_ID, "100");
        request.addHeader(SystemConstants.HEADER_TENANT_CODE, "TENANT_A");
        request.addHeader("Authorization", "Bearer user-access-token");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        RequestTemplate template = new RequestTemplate();
        new TenantFeignInterceptor(INTERNAL_SECRET).apply(template);

        assertThat(header(template, SystemConstants.HEADER_INTERNAL_SECRET)).contains(INTERNAL_SECRET);
        assertThat(header(template, SystemConstants.HEADER_TENANT_ID)).contains("100");
        assertThat(header(template, SystemConstants.HEADER_TENANT_CODE)).contains("TENANT_A");
        assertThat(header(template, "Authorization"))
                .as("用户 token 不得转发给下游服务")
                .isNull();
    }

    @Test
    @DisplayName("无请求上下文（定时任务 / MQ 消费）→ 只注入内部密钥，不抛异常")
    void withoutRequestContext_onlySecretInjected() {
        RequestTemplate template = new RequestTemplate();
        new TenantFeignInterceptor(INTERNAL_SECRET).apply(template);

        assertThat(header(template, SystemConstants.HEADER_INTERNAL_SECRET)).contains(INTERNAL_SECRET);
        assertThat(header(template, SystemConstants.HEADER_TENANT_ID)).isNull();
    }

    /** 按头名大小写不敏感取值（Feign 各版本对头名大小写的处理不一致） */
    private static Collection<String> header(RequestTemplate template, String name) {
        Optional<Map.Entry<String, Collection<String>>> entry = template.headers().entrySet().stream()
                .filter(e -> e.getKey().equalsIgnoreCase(name))
                .findFirst();
        return entry.map(Map.Entry::getValue).orElse(null);
    }
}
