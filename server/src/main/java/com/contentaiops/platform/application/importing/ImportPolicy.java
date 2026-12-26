package com.contentaiops.platform.application.importing;

/** CSV 导入策略，集中保存单次导入允许的最大数据行数。 */
public record ImportPolicy(int maxRows) {
    /** 确保行数上限为正数。 */
    public ImportPolicy {
        if (maxRows <= 0) {
            throw new IllegalArgumentException("CSV 导入行数上限必须大于 0");
        }
    }
}
