package com.contentaiops.platform.common;

public final class ApiExceptions {
    private ApiExceptions() {}

    public static class BadRequest extends RuntimeException {
        /** 创建客户端请求参数错误。 */
        public BadRequest(String message) {
            super(message);
        }
    }

    public static class Conflict extends RuntimeException {
        /** 创建资源冲突错误。 */
        public Conflict(String message) {
            super(message);
        }
    }

    public static class NotFound extends RuntimeException {
        /** 创建资源不存在错误。 */
        public NotFound(String message) {
            super(message);
        }
    }

    public static class Forbidden extends RuntimeException {
        /** 创建权限不足错误。 */
        public Forbidden(String message) {
            super(message);
        }
    }
}
