package cn.greensmartplanet.gsc.risk.support;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * JSON 列读写工具（countries/actors/hs_codes/routes/ports 以 JSON 文本落库）
 * <p>
 * 序列化失败不抛业务异常：JSON 列是展示/关联用的辅助字段，
 * 丢一个字段比让整条事件入库失败更可接受，但会返回 null 让调用方日志可见。
 *
 * @author gsc
 */
public final class JsonValues {

    private JsonValues() {
    }

    /** 字符串集合 → JSON 数组；空集合返回 null（列可为空，不写 "[]" 噪音） */
    public static String toArray(ObjectMapper mapper, Collection<String> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        try {
            return mapper.writeValueAsString(values);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    /** Map → JSON 对象；空 Map 返回 null */
    public static String toObject(ObjectMapper mapper, Map<String, ?> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        try {
            return mapper.writeValueAsString(values);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    /**
     * 任意对象 → JSON 文本（重点事件列表等结构体）。
     * <p>空集合返回 null（列可为空，不写 "[]" 噪音）。
     */
    public static String toJson(ObjectMapper mapper, Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Collection<?> collection && collection.isEmpty()) {
            return null;
        }
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    /** JSON 数组文本 → 字符串列表；非法内容返回空列表 */
    public static List<String> readArray(ObjectMapper mapper, String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return mapper.readValue(json, mapper.getTypeFactory()
                    .constructCollectionType(List.class, String.class));
        } catch (JsonProcessingException e) {
            return List.of();
        }
    }
}
