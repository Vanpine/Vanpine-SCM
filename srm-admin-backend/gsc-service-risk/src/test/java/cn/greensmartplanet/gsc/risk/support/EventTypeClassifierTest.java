package cn.greensmartplanet.gsc.risk.support;

import cn.greensmartplanet.gsc.risk.enums.RiskEventType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 事件类型关键词分类：优先级、词边界、中文关键词
 */
class EventTypeClassifierTest {

    @Test
    @DisplayName("英文关键词：制裁 / 出口管制 / 关税 按优先级归类")
    void classify_englishKeywords() {
        assertEquals(RiskEventType.SANCTION,
                EventTypeClassifier.classify("OFAC announces new sanction designations", RiskEventType.OTHER));
        assertEquals(RiskEventType.EXPORT_CONTROL,
                EventTypeClassifier.classify("Additions to the Entity List under export controls",
                        RiskEventType.OTHER));
        assertEquals(RiskEventType.TARIFF,
                EventTypeClassifier.classify("Antidumping duty review on steel products", RiskEventType.OTHER));
    }

    @Test
    @DisplayName("短词必须整词匹配：software 不能被当成 war")
    void classify_shortKeywordNeedsWordBoundary() {
        assertEquals(RiskEventType.OTHER,
                EventTypeClassifier.classify("New software licensing rules published", RiskEventType.OTHER),
                "software 内含 war，但不应归为 CONFLICT");
        assertEquals(RiskEventType.CONFLICT,
                EventTypeClassifier.classify("War escalates along the border", RiskEventType.OTHER));
    }

    @Test
    @DisplayName("较长英文词允许词形变化")
    void classify_longKeywordAllowsSuffix() {
        assertEquals(RiskEventType.SANCTION,
                EventTypeClassifier.classify("Three companies were sanctioned this week", RiskEventType.OTHER));
        assertEquals(RiskEventType.CONFLICT,
                EventTypeClassifier.classify("Missile attacks reported overnight", RiskEventType.OTHER));
    }

    @Test
    @DisplayName("中文关键词包含匹配")
    void classify_chineseKeywords() {
        assertEquals(RiskEventType.EXPORT_CONTROL,
                EventTypeClassifier.classify("美国商务部宣布对华半导体出口管制新规", RiskEventType.OTHER));
        assertEquals(RiskEventType.TARIFF,
                EventTypeClassifier.classify("对进口钢材加征关税", RiskEventType.OTHER));
    }

    @Test
    @DisplayName("无关键词命中：用调用方兜底类型")
    void classify_noKeyword_fallback() {
        assertEquals(RiskEventType.WEATHER,
                EventTypeClassifier.classify("Tropical cyclone forms in the Bay of Bengal",
                        RiskEventType.WEATHER));
    }

    @Test
    @DisplayName("空文本：兜底类型")
    void classify_blank_fallback() {
        assertEquals(RiskEventType.OTHER, EventTypeClassifier.classify("  ", RiskEventType.OTHER));
        assertEquals(RiskEventType.POLICY, EventTypeClassifier.classify(null, RiskEventType.POLICY));
    }
}
