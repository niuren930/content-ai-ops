package com.contentaiops.sdk;

import java.util.*;

/** 声明只读工具，执行前由宿主核对输入和身份。 */
public interface AIToolProvider {
    /** 声明只读工具，执行前由宿主核对输入和身份。 */
    ToolSpec describe();
    /** 仅允许受控查询，结果需由宿主再次核对。 */
    ToolResult invoke(Map<String, String> input, QueryPort queryPort, InvocationContext context);
    /** 只读证据查询，不暴露数据库连接。 */
    interface QueryPort {
        /** 仅返回主体有权访问的标识。 */
        List<UUID> find(Map<String, String> filters, int limit);
    }
    /** 工具声明。
     * @param key 稳定编码
     * @param version 规则版本
     * @param description 中文说明
     * @param inputSchema 输入结构
     * @param outputSchema 输出结构
     * @param requiredAction 读取权限
     * @param timeoutMs 超时毫秒
     * @param maxRows 最大记录数
     * @param modelVisibleFields 允许交给模型的字段
     */
    public record ToolSpec(
            String key,
            int version,
            String description,
            String inputSchema,
            String outputSchema,
            String requiredAction,
            int timeoutMs,
            int maxRows,
            Set<String> modelVisibleFields) {
        /** 复制授权字段。 */
        public ToolSpec {
            modelVisibleFields = Set.copyOf(modelVisibleFields);
        }
    }
    /** 仅返回证据指针。
     * @param evidenceIds 证据标识集合
     * @param reason 无值原因
     */
    public record ToolResult(List<UUID> evidenceIds, String reason) {
        /** 复制证据标识。 */
        public ToolResult {
            evidenceIds = List.copyOf(evidenceIds);
        }
    }
}
