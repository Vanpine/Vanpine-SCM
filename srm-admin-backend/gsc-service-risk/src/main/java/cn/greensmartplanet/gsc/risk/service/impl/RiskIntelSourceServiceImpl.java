package cn.greensmartplanet.gsc.risk.service.impl;

import cn.greensmartplanet.gsc.risk.entity.RiskIntelSource;
import cn.greensmartplanet.gsc.risk.mapper.RiskIntelSourceMapper;
import cn.greensmartplanet.gsc.risk.service.RiskIntelSourceService;
import cn.greensmartplanet.gsc.risk.support.Texts;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * 数据源配置读写（采集入口读、采集结束回写状态与游标）
 *
 * @author gsc
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RiskIntelSourceServiceImpl implements RiskIntelSourceService {

    /** last_error 列宽（DDL VARCHAR(500)） */
    private static final int ERROR_MAX = 500;

    private final RiskIntelSourceMapper sourceMapper;

    /**
     * 按源编码取启用的源。
     *
     * @return 未初始化（DDL 种子未执行）或已禁用时返回 null，由调用方跳过本轮
     */
    public RiskIntelSource findEnabled(String sourceCode) {
        RiskIntelSource source = sourceMapper.selectByCode(sourceCode);
        if (source == null) {
            // 表里没有这行通常是建表脚本还没执行：只告警，不让服务启动失败（其它源仍可工作）
            log.warn("[风险采集][{}] 数据源未在 risk_intel_source 中初始化，跳过本轮", sourceCode);
            return null;
        }
        if (source.getEnabled() == null || source.getEnabled() == 0) {
            log.info("[风险采集][{}] 数据源已禁用，跳过本轮", sourceCode);
            return null;
        }
        return source;
    }

    /** 采集成功：回写游标 + 时间 + 计数 */
    public void markSuccess(RiskIntelSource source, String cursor) {
        sourceMapper.markSuccess(source.getId(), Texts.truncate(cursor, 255), LocalDateTime.now());
    }

    /** 采集失败：回写原因（截断到列宽，不含任何凭据/请求头） */
    public void markFailure(RiskIntelSource source, String error) {
        sourceMapper.markFailure(source.getId(), Texts.truncate(
                error == null ? "unknown" : error, ERROR_MAX), LocalDateTime.now());
    }
}
