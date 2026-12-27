package com.contentaiops.platform.domain.file;

/**
 * 空间文件保留策略；默认不开放物理清理，引用保护不能由配置解除。
 * @param minimumRetentionDays 自文件创建和最近归档时间中较晚者起算的最少保留天数，每天为二十四小时
 * @param physicalDeletionEnabled 是否允许管理员对无任何引用的遗留文件发起二次确认清理
 * @param lockVersion 策略并发版本，零表示默认策略
 */
public record FileRetentionPolicy(int minimumRetentionDays, boolean physicalDeletionEnabled, long lockVersion) {
    /** 保留期限限制为一至三万六千五百天，禁止零保留期及负版本。 */
    public FileRetentionPolicy {
        if (minimumRetentionDays < 1 || minimumRetentionDays > 36500 || lockVersion < 0)
            throw new IllegalArgumentException("保留期限须为 1–36500 天，版本不得为负数");
    }
    /** 未配置空间默认保留三十天，关闭物理删除。 */
    public static FileRetentionPolicy defaults() {
        return new FileRetentionPolicy(30, false, 0);
    }
}
