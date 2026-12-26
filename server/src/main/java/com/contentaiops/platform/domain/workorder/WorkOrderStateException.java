package com.contentaiops.platform.domain.workorder;

/** 制作单、稿件和审核状态不允许目标操作。 */
public class WorkOrderStateException extends RuntimeException {
    public WorkOrderStateException(String message) {
        super(message);
    }
}
