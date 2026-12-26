package com.contentaiops.platform.domain.planning;

/** 计划、需求、覆盖和缺口状态不允许目标操作。 */
public class PlanningStateException extends RuntimeException {
    public PlanningStateException(String message) {
        super(message);
    }
}
