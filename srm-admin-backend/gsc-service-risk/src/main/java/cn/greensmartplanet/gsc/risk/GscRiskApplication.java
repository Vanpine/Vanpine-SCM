package cn.greensmartplanet.gsc.risk;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.ComponentScan;

/**
 * 风险情报域服务启动入口
 * <p>
 * 扫描范围：本包（gsc.risk）+ gsc.api 契约模块的 FallbackFactory。
 * ⚠️ 注意：@ComponentScan 显式声明会覆盖 @SpringBootApplication 默认扫描，
 * 必须把本服务包与 gsc.api 同时列出，否则业务 Controller/Service 不会注册。
 * 依赖：gsc-framework 提供 RestClient / Redis / @Scheduled 基建（见 GscFrameworkAutoConfiguration）。
 *
 * @author gsc
 */
@SpringBootApplication
@EnableDiscoveryClient
@EnableFeignClients("cn.greensmartplanet.gsc.api")
@MapperScan("cn.greensmartplanet.gsc.risk.mapper")
@ComponentScan({"cn.greensmartplanet.gsc.risk", "cn.greensmartplanet.gsc.api"})
@ConfigurationPropertiesScan("cn.greensmartplanet.gsc.risk.config")
public class GscRiskApplication {

    public static void main(String[] args) {
        SpringApplication.run(GscRiskApplication.class, args);
    }
}
