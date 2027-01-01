package com.contentaiops.platform.application.port.out.asset;

import com.contentaiops.platform.domain.asset.MetadataAdvice;

/** 仅接受已授权且有长度限制的原句，不接受可执行动作或自定义地址。 */
public interface MetadataGenerator {
    /** 部署参数快照，不包含访问密钥。
     * @param engine OFF、RULES 或 MODEL
     * @param model 规则或模型标识
     * @param endpoint 运维指定的服务地址
     * @param hourlyLimit 每个空间滚动一小时调用次数上限
     * @param tokenLimit 单次输出令牌上限，规则模式为 0
     */
    record Settings(String engine, String model, String endpoint, int hourlyLimit, int tokenLimit) {}
    /** 取得本次服务运行参数。 */
    Settings settings();
    /** 调用期间不占有数据库连接。 */
    MetadataAdvice.Choice generate(MetadataAdvice.Input input);
    /** 在已授权的编号引文中选出一个直接回答问题的序号，0 表示证据不足，不能生成任意正文。 */
    int selectQuote(String question, java.util.List<String> quotes);
}
