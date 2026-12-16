package cn.greensmartplanet.gsc.risk.support;

import java.io.IOException;

/**
 * 采集请求最终失败（重试耗尽或不可重试）—— 只携带源编码与原因，不含凭据
 *
 * @author gsc
 */
public class RiskFetchException extends IOException {

    private final String sourceCode;
    private final int attempts;

    public RiskFetchException(String sourceCode, int attempts, String message, Throwable cause) {
        super("[" + sourceCode + "] 采集失败（尝试 " + attempts + " 次）：" + message, cause);
        this.sourceCode = sourceCode;
        this.attempts = attempts;
    }

    public String getSourceCode() {
        return sourceCode;
    }

    public int getAttempts() {
        return attempts;
    }
}
