package com.contentaiops.platform.application.port.out.file;

import java.util.List;

/** 本机向量端口只接受受控文本，端点、模型及输出维度都由部署方固定。 */
public interface EmbeddingModel {
    /** 运行配置仅供服务端使用。
     * @param enabled 是否启用本机语义索引及可选混合检索
     * @param profile 模型、端点、维度和切分规则的固定代次，变更时旧向量不可用
     * @param threshold 仅保留余弦相似度达到该阈值的候选
     * @param hourlyLimit 每空间后台索引、前台查询各自的滚动一小时请求数上限
     */
    record Settings(boolean enabled, String profile, double threshold, int hourlyLimit) {}
    /** 查询与建索引使用同一固定代次。 */
    Settings settings();
    /** 批量生成有限、已归一化的向量，顺序与输入一致。 */
    List<float[]> encode(List<String> texts);
    /** 检索任务指令只添加到问题，不混入源文件或保存的引文。 */
    default float[] question(String text) {
        return encode(List.of("Instruct: Given a question, retrieve passages that directly answer it\nQuery: " + text))
                .getFirst();
    }
}
