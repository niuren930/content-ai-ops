package com.contentaiops.platform.application.pagination;

/** 应用层分页请求，page 从 0 开始，size 最大 100。 */
public record PageRequest(int page, int size) {
    public PageRequest {
        if (page < 0) {
            throw new IllegalArgumentException("page must be greater than or equal to 0");
        }
        if (size < 1 || size > 100) {
            throw new IllegalArgumentException("size must be between 1 and 100");
        }
    }

    public long offset() {
        return (long) page * size;
    }

    public int fetchSize() {
        return size + 1;
    }
}
