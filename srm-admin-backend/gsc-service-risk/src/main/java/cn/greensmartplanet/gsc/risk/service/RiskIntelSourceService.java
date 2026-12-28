package cn.greensmartplanet.gsc.risk.service;

import cn.greensmartplanet.gsc.risk.entity.RiskIntelSource;

/**
 * 数据源配置读写（采集入口读、采集结束回写状态与游标）
 *
 * @author gsc
 */
public interface RiskIntelSourceService {

    /**
     * 按源编码取启用的源。
     *
     * @return 未初始化（DDL 种子未执行）或已禁用时返回 null，由调用方跳过本轮
     */
    RiskIntelSource findEnabled(String sourceCode);

    /** 采集成功：回写游标 + 时间 + 计数 */
    void markSuccess(RiskIntelSource source, String cursor);

    /** 采集失败：回写原因（截断到列宽，不含任何凭据/请求头） */
    void markFailure(RiskIntelSource source, String error);
}
