package com.contentaiops.platform.domain.planning;

/** 当前启用需求及其本次冻结修订的联合视图，供覆盖算法读取。 */
public record RequirementSnapshot(PlanRequirement requirement, RequirementRevision revision) {}
