package cn.greensmartplanet.gsc.risk.support;

import cn.greensmartplanet.gsc.risk.enums.RiskEventType;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 事件严重度评分 —— 类型基线 + 文本强度修饰
 * <p>
 * 为什么需要它：早期的 {@code severity} 直接取 {@link SeverityBaselines#of}（按类型查表），
 * 同一类型的所有事件分数完全相同 —— 一条「美国对华加征 100% 关税」和一条「某国讨论关税草案」
 * 都是 65 分，工作台的「高危」筛选因此等价于「按类型筛选」，不携带任何事件本身的信息。
 * <p>
 * 现在的口径：{@code 基线(类型) + 强度修饰(文本) }，再收敛到 [0, 100]。
 * <ul>
 *   <li><b>强信号 +{@value #STRONG_BONUS}</b>：已经落地、不可逆或带强制力的动作
 *       （impose / ban / embargo / blockaded / seized / attack / 100% / effective immediately）；</li>
 *   <li><b>中信号 +{@value #MODERATE_BONUS}</b>：属于风险范畴但强度中性
 *       （sanction / tariff / duty / restriction / quota / disruption / congestion）；</li>
 *   <li><b>弱化信号 −{@value #MITIGATION_PENALTY}</b>：尚未落地、还在流程中
 *       （proposed / draft / seeks comment / considering / consultation / preliminary）。</li>
 * </ul>
 * 每一组**最多计一次**，避免「tariff…duty…quota」三个词把分数堆到失真。
 * <p>
 * 刻意不做的事：
 * <ul>
 *   <li>不用 "may" / "could" 做弱化信号 —— 歧义太大（"may" 还是月份）；</li>
 *   <li>不做实体关系或语义分析 —— 那是 Phase 1 抽取服务的职责，这里只要一个可单测、
 *       确定性、能区分「已落地」与「在讨论」的粗分。</li>
 * </ul>
 * 注：GDACS 不走这里 —— 它的 alertlevel（red/orange/green）本身就是权威强度信号，
 * 由 {@code GdacsRssCollector} 直接映射，比从标题猜更可靠。
 *
 * @author gsc
 */
public final class SeverityScorer {

    /** 强信号加成：已落地 / 强制 / 不可逆 */
    private static final int STRONG_BONUS = 15;
    /** 中信号加成：属于风险范畴但强度中性 */
    private static final int MODERATE_BONUS = 6;
    /** 弱化扣减：提案、草案、征求意见等尚未落地的状态 */
    private static final int MITIGATION_PENALTY = 10;
    private static final int MIN_SCORE = 0;
    private static final int MAX_SCORE = 100;

    /**
     * 强信号词
     * <p>全部加词边界，避免 "ban" 命中 "urban"、"war" 命中 "software"。
     * "100%" 要单独列，它是「全额」这种不可逆力度的强指示；
     * "take effect" / "in force" 表示政策已经落地生效，同样属于不可逆信号。
     */
    private static final Pattern STRONG = Pattern.compile(
            "\\b(?:impose[sd]?|imposing|ban[sned]?|embargo(?:es)?|blockad(?:e|ed|ing)"
                    + "|seiz(?:e|ed|ure)|shut\\s?down|halt(?:ed|s)?|suspend(?:ed|s)?"
                    + "|attack(?:s|ed|ing)?|strikes?|invad(?:e|ed|es|ing)|prohibit(?:s|ed)?"
                    + "|mandatory|100\\s?%|effective\\s+immediately|enters?\\s+into\\s+force"
                    + "|take[s]?\\s+effect|in\\s+force"
                    + "|escalat(?:e|ed|es|ing|ion))\\b");

    /** 中信号词：风险领域词，但不区分「已落地」还是「在讨论」 */
    private static final Pattern MODERATE = Pattern.compile(
            "\\b(?:sanction(?:s|ed|ing)?|tariffs?|dut(?:y|ies)|restriction(?:s)?"
                    + "|control(?:s)?|penalt(?:y|ies)|quotas?|disrupt(?:s|ed|ion|ions)?"
                    + "|congestion|shortages?|delays?|blacklist(?:s|ed)?)\\b");

    /**
     * 弱化信号词：还在提案/征求意见阶段
     * <p>把这类事件压到基线以下，让「讨论中的关税」和「已生效的关税」在高危筛选里区分开。
     */
    private static final Pattern MITIGATION = Pattern.compile(
            "\\b(?:propose[sd]?|proposing|proposal(?:s)?|draft(?:s)?"
                    + "|seeks?\\s+comments?|request(?:s|ed)?\\s+for\\s+comments?"
                    + "|public\\s+comments?|considering|consideration|consultation(?:s)?"
                    + "|stakeholders?|preliminary)\\b");

    private SeverityScorer() {
    }

    /**
     * 计算事件严重度。
     *
     * @param type 事件类型（决定基线）
     * @param text 用于判断强度的文本（通常是标题 + 摘要），可为 null
     * @return 0–100 的严重度
     */
    public static int score(RiskEventType type, String text) {
        int base = SeverityBaselines.of(type);
        String normalized = Texts.trimToNull(text);
        if (normalized == null) {
            return base;
        }
        String lower = normalized.toLowerCase(Locale.ROOT);

        // 每一组最多计一次：多个同类词叠加会把分数推到失真
        int score = base;
        if (STRONG.matcher(lower).find()) {
            score += STRONG_BONUS;
        }
        if (MODERATE.matcher(lower).find()) {
            score += MODERATE_BONUS;
        }
        if (MITIGATION.matcher(lower).find()) {
            score -= MITIGATION_PENALTY;
        }
        return Math.max(MIN_SCORE, Math.min(MAX_SCORE, score));
    }
}
