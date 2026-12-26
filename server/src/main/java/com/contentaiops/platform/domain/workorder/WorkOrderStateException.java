package com.contentaiops.platform.domain.workorder;

/** 制作单、稿件和审核状态不允许目标操作。 */
public class WorkOrderStateException extends RuntimeException {
    /** 构造制作单状态异常，message 为中文业务错误说明。 */
    public WorkOrderStateException(String message) {
        super(message);
    }
}
