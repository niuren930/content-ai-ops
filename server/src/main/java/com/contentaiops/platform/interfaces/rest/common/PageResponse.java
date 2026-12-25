package com.contentaiops.platform.interfaces.rest.common;

import com.contentaiops.platform.application.pagination.PageResult;
import java.util.List;
import java.util.function.Function;

/** 所有列表接口统一使用的不透明分页响应。 */
public record PageResponse<T>(List<T> items, int page, int size, boolean hasMore) {
    /** 将应用层分页结果转换为响应 DTO，并逐项执行领域到接口模型的映射。 */
    public static <S, T> PageResponse<T> from(PageResult<S> result, Function<S, T> mapper) {
        return new PageResponse<>(
                result.items().stream().map(mapper).toList(), result.page(), result.size(), result.hasMore());
    }
}
