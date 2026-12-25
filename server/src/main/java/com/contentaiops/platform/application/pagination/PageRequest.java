package com.contentaiops.platform.application.pagination;

import com.contentaiops.platform.application.error.ErrorMessages;

/** 应用层分页请求，page 从 0 开始，size 最大 100。 */
public record PageRequest(int page, int size) {
    /** 校验页码与每页数量范围，防止生成无效分页参数。 */
    public PageRequest {
        if (page < 0) {
            throw new IllegalArgumentException(ErrorMessages.PAGE_CANNOT_BE_NEGATIVE);
        }
        if (size < 1 || size > 100) {
            throw new IllegalArgumentException(ErrorMessages.INVALID_PAGE_SIZE);
        }
    }

    /** 计算数据库查询的偏移量，使用 long 避免页码乘法溢出。 */
    public long offset() {
        return (long) page * size;
    }

    /** 返回实际查询条数，多取一条用于判断是否存在下一页。 */
    public int fetchSize() {
        return size + 1;
    }
}
