package com.contentaiops.platform.application.extension;
/** 对外只提供稳定故障码和处理办法，不透传扩展异常信息。 */
public class ExtensionFailure extends RuntimeException {
    /** 协议故障类别。 */
    public enum Code {
        /** 无并发前置条件。 */
        PRECONDITION_REQUIRED,
        /** 目标版本不再一致。 */
        STALE_VERSION,
        /** 预检与实际状态不一致。 */
        EXT_PREVIEW_STALE,
        /** 当前空间已停用。 */
        EXT_DISABLED,
        /** 缺少所需行为。 */
        EXT_INCOMPATIBLE,
        /** 执行超时。 */
        EXT_TIMEOUT,
        /** 规则返回非法或异常。 */
        EXT_BAD_RESULT,
        /** 模块依赖或状态冲突。 */
        EXT_CONFLICT
    }
    /** 不从扩展错误推断响应类别。 */
    public final Code code;
    /** 使用宿主提供的业务提示。 */
    public ExtensionFailure(Code code, String message) {
        super(message);
        this.code = code;
    }
}
