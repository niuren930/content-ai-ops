package com.contentaiops.platform.application.error;

/** 应用用例可预期的失败类型，由接口适配器转换为对应 HTTP 状态。 */
public final class ApplicationExceptions {
    private ApplicationExceptions() {}

    public static class BadRequest extends RuntimeException {
        public BadRequest(String message) {
            super(message);
        }
    }

    public static class Conflict extends RuntimeException {
        public Conflict(String message) {
            super(message);
        }
    }

    public static class NotFound extends RuntimeException {
        public NotFound(String message) {
            super(message);
        }
    }

    public static class Forbidden extends RuntimeException {
        public Forbidden(String message) {
            super(message);
        }
    }
}
