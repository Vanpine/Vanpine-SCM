package cn.greensmartplanet.gsc.risk;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;

/**
 * 风险情报域服务启动入口（地缘风险监控 Phase 0）
 * <p>
 * 本服务当前只做「采集 → 去重 → 入库 → 日报生成」，不对外暴露 HTTP 接口：
 * 查询/订阅/推送/暴露映射在后续阶段由 gsc-api-risk 与前端接入。
 * <p>
 * 依赖：gsc-framework 提供 RestClient / Redis / @Scheduled 基建（见 GscFrameworkAutoConfiguration），
 * 本服务只补充 MyBatis 扫描与自身配置。
 *
 * @author gsc
 */
@SpringBootApplication
@EnableDiscoveryClient
@ConfigurationPropertiesScan("cn.greensmartplanet.gsc.risk.config")
@MapperScan("cn.greensmartplanet.gsc.risk.mapper")
public class GscRiskApplication {

    public static void main(String[] args) {
        SpringApplication.run(GscRiskApplication.class, args);
    }
}
