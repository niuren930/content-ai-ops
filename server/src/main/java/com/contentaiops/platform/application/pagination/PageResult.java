package com.contentaiops.platform.application.pagination;

import java.util.List;

/** 应用层分页结果；仓储多取一条记录，用于判断是否还有下一页。 */
public record PageResult<T>(List<T> items, int page, int size, boolean hasMore) {
    /** 将仓储多取一条记录的查询结果裁剪为标准分页结果。 */
    public static <T> PageResult<T> fromFetched(List<T> fetched, PageRequest request) {
        boolean hasMore = fetched.size() > request.size();
        List<T> items = hasMore ? fetched.subList(0, request.size()) : fetched;
        return new PageResult<>(List.copyOf(items), request.page(), request.size(), hasMore);
    }
}
