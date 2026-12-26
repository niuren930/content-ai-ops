package com.contentaiops.platform.domain.importing;

/** 导入确认汇总：各结果计数之和必须等于输入行数，用于批量对账。 */
public record ImportSummary(int created, int appended, int linked, int skipped, int pendingEvidence, int failed) {
    /** 校验所有计数非负。 */
    public ImportSummary {
        if (created < 0 || appended < 0 || linked < 0 || skipped < 0 || pendingEvidence < 0 || failed < 0) {
            throw new IllegalArgumentException("导入汇总计数不能为负数");
        }
    }

    /** 返回未确认时的全零汇总。 */
    public static ImportSummary empty() {
        return new ImportSummary(0, 0, 0, 0, 0, 0);
    }

    /** 计算全部结果行数之和。 */
    public int total() {
        return created + appended + linked + skipped + pendingEvidence + failed;
    }
}
