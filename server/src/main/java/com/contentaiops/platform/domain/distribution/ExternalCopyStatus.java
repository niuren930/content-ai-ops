package com.contentaiops.platform.domain.distribution;

/** 撤回后已知外部副本的处置状态。 */
public enum ExternalCopyStatus {
    /** 已发现外部副本，尚未核实清理或停用。 */
    PENDING_DISPOSITION,
    /** 已核实外部副本完成停用、收回或替换。 */
    VERIFIED
}
