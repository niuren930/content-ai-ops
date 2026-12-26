package com.contentaiops.platform.domain.upload;

/** 上传任务状态不允许当前动作时抛出，对外映射为 409 冲突。 */
public class UploadJobStateException extends RuntimeException {
    /** 使用面向用户的中文原因构造异常。 */
    public UploadJobStateException(String message) {
        super(message);
    }
}
