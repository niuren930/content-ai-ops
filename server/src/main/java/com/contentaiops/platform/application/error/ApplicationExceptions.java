package com.contentaiops.platform.application.error;

/** 应用用例可预期的失败类型，由接口适配器转换为对应 HTTP 状态。 */
public final class ApplicationExceptions {
    /** 工具类不允许实例化。 */
    private ApplicationExceptions() {}

    /** 请求参数或业务输入不合法。 */
    public static class BadRequest extends RuntimeException {
        /** 使用中文提示创建参数错误异常。 */
        public BadRequest(String message) {
            super(message);
        }
    }

    /** 资源状态或唯一性发生冲突。 */
    public static class Conflict extends RuntimeException {
        /** 使用中文提示创建冲突异常。 */
        public Conflict(String message) {
            super(message);
        }
    }

    /** 目标资源不存在。 */
    public static class NotFound extends RuntimeException {
        /** 使用中文提示创建资源不存在异常。 */
        public NotFound(String message) {
            super(message);
        }
    }

    /** 当前主体无权执行目标操作。 */
    public static class Forbidden extends RuntimeException {
        /** 使用中文提示创建权限不足异常。 */
        public Forbidden(String message) {
            super(message);
        }
    }

    /** 文件存储读取或写入失败。 */
    public static class StorageFailure extends RuntimeException {
        /** 使用中文提示创建存储失败异常。 */
        public StorageFailure(String message) {
            super(message);
        }

        /** 使用中文提示和底层原因创建存储失败异常。 */
        public StorageFailure(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
