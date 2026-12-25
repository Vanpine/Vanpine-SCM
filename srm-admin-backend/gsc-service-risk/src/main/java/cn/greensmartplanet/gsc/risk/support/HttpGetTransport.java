package cn.greensmartplanet.gsc.risk.support;

import java.io.IOException;

/**
 * HTTP GET 传输层抽象（便于单测用假实现替换真实网络）
 *
 * @author gsc
 */
@FunctionalInterface
public interface HttpGetTransport {

    /**
     * 发起一次 GET，返回响应体原始字节。
     *
     * @param url 已拼接好的完整地址
     * @return 响应体字节
     * @throws HttpStatusException 非 2xx（携带状态码，供上层判断是否重试）
     * @throws IOException         网络层异常（连接失败/超时）
     */
    byte[] get(String url) throws IOException;
}
