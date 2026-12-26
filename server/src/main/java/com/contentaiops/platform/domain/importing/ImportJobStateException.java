package com.contentaiops.platform.domain.importing;

/** 导入任务状态不允许当前操作时抛出的领域异常。 */
public class ImportJobStateException extends RuntimeException {
    /** 使用中文原因创建状态异常。 */
    public ImportJobStateException(String message) {
        super(message);
    }
}
