package com.contentaiops.platform.domain.planning;

/** 计划、需求、覆盖和缺口状态不允许目标操作。 */
public class PlanningStateException extends RuntimeException {
    /** 构造计划领域状态异常，message 为中文业务错误说明。 */
    public PlanningStateException(String message) {
        super(message);
    }
}
