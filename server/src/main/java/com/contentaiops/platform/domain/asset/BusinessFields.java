package com.contentaiops.platform.domain.asset;

import java.util.LinkedHashMap;
import java.util.Map;

/** 内容版本和需求共用的业务字段边界，字段只参与分类与匹配，不能授予权限。 */
public final class BusinessFields {
    /** 限制单个版本的元数据规模。 */
    public static final int MAX_FIELDS = 20;
    /** 字段名按 Unicode 码点计，允许中文业务名。 */
    private static final int NAME_LIMIT = 64;
    /** 短文本值保留前导零和大小写。 */
    private static final int VALUE_LIMIT = 256;

    /** 仅提供纯校验与快照方法。 */
    private BusinessFields() {}

    /** 去除首尾空白后检查重名，禁止静默丢失任何匹配条件。 */
    public static Map<String, String> freeze(Map<String, String> fields) {
        if (fields == null || fields.isEmpty()) return Map.of();
        if (fields.size() > MAX_FIELDS) throw new IllegalArgumentException("业务字段最多 20 项");
        Map<String, String> snapshot = new LinkedHashMap<>();
        fields.forEach((name, value) -> {
            String key = singleLine(name, NAME_LIMIT, "字段名");
            if (snapshot.putIfAbsent(key, singleLine(value, VALUE_LIMIT, "字段值")) != null) {
                throw new IllegalArgumentException("业务字段名不能重复");
            }
        });
        return Map.copyOf(snapshot);
    }

    /** 标识和短文本均须非空，避免换行或控制字符破坏检索与导出。 */
    private static String singleLine(String raw, int limit, String field) {
        String value = raw == null ? "" : raw.strip();
        if (value.isBlank()
                || value.codePointCount(0, value.length()) > limit
                || value.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException(field + "须为 1 至 " + limit + " 个字符的单行文本");
        }
        return value;
    }
}
