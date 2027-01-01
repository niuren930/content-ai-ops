package com.contentaiops.sdk;

import java.util.List;

/** 项目在构建时显式装配模块，清单与实现必须逐项相符。 */
public interface IndustryModule {
    /** 模块内嵌清单的 UTF-8 原始字节，不从网络或用户输入获取。 */
    byte[] manifest();
    /** 一次性提供全部实现和准确的语义版本。 */
    List<Provider> providers();
    /** 可为模块的资料类型和字段编码提供本地化名称，旧模块默认使用稳定编码。 */
    default java.util.Map<String, String> labels(String locale) {
        return java.util.Map.of();
    }
    /** 声明能力本身和准确版本，类型由实现接口确定。
     * @param key 本模块命名空间内的能力键
     * @param version 行为版本
     * @param implementation 只实现一种公开能力接口的对象
     */
    public record Provider(String key, int version, Object implementation) {}
}
