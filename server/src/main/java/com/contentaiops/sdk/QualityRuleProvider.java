package com.contentaiops.sdk;

import java.util.*;

/** 返回专业问题，不能代替独立审核。 */
public interface QualityRuleProvider {
    /** 返回专业问题，不能代替独立审核。 */
    List<Finding> check(Map<String, String> subject, String template, InvocationContext context);
    /** 单项预检事实。
     * @param key 检查项
     * @param templateRevision 模板修订
     * @param severity BLOCK拦截、REVIEW待审核、INFO提示
     * @param subjectId 具体版本
     * @param result 结果码
     * @param evidence 证据位置
     * @param messageKey 本地化文案键
     * @param suggestedFix 修复建议
     */
    public record Finding(
            String key,
            int templateRevision,
            String severity,
            UUID subjectId,
            String result,
            String evidence,
            String messageKey,
            String suggestedFix) {}
}
