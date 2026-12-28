package cn.greensmartplanet.gsc.risk.support;

import cn.greensmartplanet.gsc.risk.enums.RiskEventType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 严重度评分：类型基线 + 文本强度修饰
 * <p>
 * 核心承诺是「已落地」比「在讨论」严重 —— 这条决定了工作台「高危」筛选是否有意义。
 * 用例里的标题都取自真实源（gCaptain / Hellenic Shipping / Federal Register）。
 */
class SeverityScorerTest {

    @Test
    @DisplayName("纯基线：文本没有强度词时就是类型分")
    void score_plainText_returnsBaseline() {
        assertEquals(45, SeverityScorer.score(RiskEventType.WEATHER, "Typhoon season outlook"));
        assertEquals(50, SeverityScorer.score(RiskEventType.POLICY, "Agency update"));
        assertEquals(75, SeverityScorer.score(RiskEventType.EXPORT_CONTROL, "Chip rules"));
    }

    @Test
    @DisplayName("已落地的关税比讨论中的关税高出一档 —— 这是「高危」有意义的前提")
    void score_effectiveVsProposed_separated() {
        // 已生效 + 全额：基線 65 + 强 15 + 中 6 = 86
        int effective = SeverityScorer.score(RiskEventType.TARIFF,
                "US to impose 100% tariff on anthracite coal imports");
        // 提案阶段：基线 65 + 中 6 − 弱 10 = 61
        int proposed = SeverityScorer.score(RiskEventType.TARIFF,
                "Proposed tariff changes seek comments from stakeholders");

        assertTrue(effective >= 75, "已生效的关税应达到高危线，实际：" + effective);
        assertTrue(proposed < 65, "提案阶段的关税应低于基线，实际：" + proposed);
        assertTrue(effective - proposed >= 20,
                "两者差距应足够明显，否则高危筛选区分不出，实际差：" + (effective - proposed));
    }

    @Test
    @DisplayName("强信号词：封禁/扣押/袭击/生效 都加成")
    void score_strongSignals() {
        assertTrue(SeverityScorer.score(RiskEventType.ROUTE_DISRUPTION,
                "Strait of Hormuz blockaded by naval forces") > 70);
        assertTrue(SeverityScorer.score(RiskEventType.CONFLICT,
                "Two tankers attacked off the coast") > 60);
        assertTrue(SeverityScorer.score(RiskEventType.POLICY,
                "New rule takes effect this week") > 50);
    }

    @Test
    @DisplayName("弱化信号：草案/征求意见/初步 都扣减")
    void score_mitigationSignals() {
        assertEquals(40, SeverityScorer.score(RiskEventType.POLICY,
                "Preliminary consultation with stakeholders"), "基線 50 − 弱 10 = 40");
        assertTrue(SeverityScorer.score(RiskEventType.POLICY,
                "Draft proposal seeks comments") < 50);
    }

    @Test
    @DisplayName("每组最多计一次：多个同类词不叠加")
    void score_eachGroupOnce() {
        int one = SeverityScorer.score(RiskEventType.TARIFF, "tariff");
        int many = SeverityScorer.score(RiskEventType.TARIFF,
                "tariff duty quota restriction penalty sanctions");
        assertEquals(one, many, "同类信号重复出现不应继续加分成倍增长");
    }

    @Test
    @DisplayName("词边界：ban 不命中 urban，war 不命中 software")
    void score_wordBoundary() {
        assertEquals(SeverityScorer.score(RiskEventType.PORT_CONGESTION, "Port update"),
                SeverityScorer.score(RiskEventType.PORT_CONGESTION, "Urban logistics software update"),
                "'urban'/'software' 不应触发 ban/war 这类强信号");
    }

    @Test
    @DisplayName("分数收敛在 0–100；空文本只返回基线")
    void score_bounds() {
        assertEquals(SeverityScorer.score(RiskEventType.POLICY, "Agency notice"),
                SeverityScorer.score(RiskEventType.POLICY, null), "null 文本只返回基线");
        int max = SeverityScorer.score(RiskEventType.EXPORT_CONTROL,
                "impose ban embargo blockade seize attack mandatory 100% take effect");
        assertTrue(max <= 100, "分数不得超过 100，实际：" + max);

        int min = SeverityScorer.score(RiskEventType.OTHER,
                "proposed draft seeks comments consultation preliminary");
        assertTrue(min >= 0, "分数不得为负，实际：" + min);
    }
}
