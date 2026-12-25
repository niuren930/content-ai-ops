package com.contentaiops.platform.domain;

/** 领域规则异常的中文提示静态定义。 */
public final class DomainMessages {
    /** 静态消息常量类不允许实例化。 */
    private DomainMessages() {}

    /** 资产标题为空提示。 */
    public static final String ASSET_TITLE_MUST_NOT_BE_BLANK = "资产标题不能为空";

    /** 资产标题超长提示。 */
    public static final String ASSET_TITLE_TOO_LONG = "资产标题不能超过 512 个字符";

    /** 发布动作名称。 */
    public static final String ASSET_PUBLISH_ACTION = "发布";

    /** 下架动作名称。 */
    public static final String ASSET_WITHDRAW_ACTION = "下架";

    /** 空文件提示。 */
    public static final String FILE_MUST_NOT_BE_EMPTY = "文件内容不能为空";

    /** 文件名超长提示。 */
    public static final String FILE_NAME_TOO_LONG = "文件名不能超过 512 个字符";

    /** SHA-256 摘要格式错误提示。 */
    public static final String FILE_SHA256_INVALID = "文件 SHA-256 摘要格式无效";

    /** 存储对象键缺失提示。 */
    public static final String FILE_OBJECT_KEY_REQUIRED = "文件存储对象键不能为空";

    /** 存储修订号非法提示。 */
    public static final String FILE_STORAGE_REVISION_INVALID = "文件存储修订号必须大于 0";

    /** 文件安全状态流转非法提示。 */
    public static final String FILE_SECURITY_TRANSITION_INVALID = "文件当前安全状态不允许执行目标操作";

    /** 未知工作空间角色提示前缀。 */
    public static final String UNKNOWN_WORKSPACE_ROLE_PREFIX = "未知的工作空间角色：";

    /** 生成资产状态流转失败提示。 */
    public static String assetStateNotAllowed(String action, Object status) {
        return "资产当前状态为 " + status + "，不能执行" + action + "操作";
    }

    /** 生成未知工作空间角色提示。 */
    public static String unknownWorkspaceRole(String value) {
        return UNKNOWN_WORKSPACE_ROLE_PREFIX + value;
    }
}
