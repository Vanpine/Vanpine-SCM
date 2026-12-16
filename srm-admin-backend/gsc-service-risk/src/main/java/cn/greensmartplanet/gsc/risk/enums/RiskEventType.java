package cn.greensmartplanet.gsc.risk.enums;

/**
 * 地缘事件类型（与规格 §7.1 枚举一致，落库为 VARCHAR）
 *
 * @author gsc
 */
public enum RiskEventType {

    /** 政策：监管、出口许可、贸易政策等 */
    POLICY,
    /** 制裁：名单新增/变更、制裁公告 */
    SANCTION,
    /** 出口管制：实体清单、两用物项管制 */
    EXPORT_CONTROL,
    /** 关税：加征/反倾销/反补贴 */
    TARIFF,
    /** 冲突：战争、袭击、边境冲突 */
    CONFLICT,
    /** 航线中断：运河/海峡关闭、绕行 */
    ROUTE_DISRUPTION,
    /** 港口拥堵：停摆、罢工、积压 */
    PORT_CONGESTION,
    /** 天气与自然灾害：台风、洪水、地震、火山 */
    WEATHER,
    /** 其它 */
    OTHER
}
