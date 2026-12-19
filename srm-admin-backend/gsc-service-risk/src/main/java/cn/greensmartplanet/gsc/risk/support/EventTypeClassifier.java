package cn.greensmartplanet.gsc.risk.support;

import cn.greensmartplanet.gsc.risk.enums.RiskEventType;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 事件类型关键词分类器（Phase 0 的粗分类）
 * <p>
 * 说明：正式的事件类型由 Phase 1 的 Python 抽取服务给出（规格 §9.1）；
 * 这里只根据标题/摘要里的强信号做一次确定性归类，保证 Phase 0 日报里的类型分布可用、
 * 且同一文本每次分类结果一致（可单测）。识别不到任何信号时用调用方给的兜底类型。
 * <p>
 * 匹配规则：
 * <ul>
 *   <li>英文/数字关键词用词边界正则（{@code \b}），避免 "war" 命中 "software" 这类误判；</li>
 *   <li>中文关键词没有词边界，用包含匹配；</li>
 *   <li>规则顺序即优先级：制裁 → 出口管制 → 关税 → 航线 → 港口 → 冲突。</li>
 * </ul>
 *
 * @author gsc
 */
public final class EventTypeClassifier {

    /** 按优先级排列的规则：命中任意关键词即归类 */
    private static final List<Rule> RULES = List.of(
            new Rule(RiskEventType.SANCTION, "sanction", "ofac", "sdn", "designated",
                    "designation", "embargo", "制裁", "名单"),
            new Rule(RiskEventType.EXPORT_CONTROL, "export control", "export administration", "entity list",
                    "dual-use", "dual use", "export restriction", "export license",
                    "bureau of industry and security", "出口管制", "两用物项"),
            new Rule(RiskEventType.TARIFF, "tariff", "antidumping", "anti-dumping",
                    "countervailing", "duty", "duties", "关税", "反倾销", "反补贴"),
            new Rule(RiskEventType.ROUTE_DISRUPTION, "red sea", "suez", "panama canal", "shipping route",
                    "route disruption", "strait", "运河", "海峡", "航线中断", "绕行"),
            new Rule(RiskEventType.PORT_CONGESTION, "port congestion", "port closure", "port strike",
                    "terminal congestion", "港口拥堵", "港口停摆", "罢工"),
            new Rule(RiskEventType.CONFLICT, "conflict", "war", "military", "missile", "attack",
                    "border clash", "冲突", "战争", "袭击", "军事")
    );

    private EventTypeClassifier() {
    }

    /**
     * 归类。
     *
     * @param text     标题 + 摘要（大小写不敏感）
     * @param fallback 识别不到时的兜底类型（如 GDELT 的源级默认类型）
     */
    public static RiskEventType classify(String text, RiskEventType fallback) {
        if (text == null || text.isBlank()) {
            return fallback;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        for (Rule rule : RULES) {
            for (Pattern pattern : rule.patterns()) {
                Matcher matcher = pattern.matcher(lower);
                if (matcher.find()) {
                    return rule.type();
                }
            }
        }
        return fallback;
    }

    /** 一条规则：类型 + 预编译关键词正则 */
    private record Rule(RiskEventType type, List<Pattern> patterns) {

        Rule(RiskEventType type, String... keywords) {
            this(type, compile(keywords));
        }

        private static List<Pattern> compile(String... keywords) {
            List<Pattern> patterns = new ArrayList<>(keywords.length);
            for (String keyword : keywords) {
                if (!isAscii(keyword)) {
                    // 中文没有词边界，包含匹配即可
                    patterns.add(Pattern.compile(Pattern.quote(keyword)));
                } else if (keyword.length() >= 6) {
                    // 较长的英文词允许词形变化（sanction → sanctions/sanctioned），但必须以词首开始
                    patterns.add(Pattern.compile("\\b" + Pattern.quote(keyword) + "\\w*"));
                } else {
                    // 短词（war/duty/ofac）必须整词匹配，避免 "war" 命中 "software"
                    patterns.add(Pattern.compile("\\b" + Pattern.quote(keyword) + "\\b"));
                }
            }
            return List.copyOf(patterns);
        }

        /** 是否全为 ASCII（中英混合的关键词按中文包含匹配处理更稳妥） */
        private static boolean isAscii(String keyword) {
            return keyword.chars().allMatch(c -> c < 128);
        }
    }
}
