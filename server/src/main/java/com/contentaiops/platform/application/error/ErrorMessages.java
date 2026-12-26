package com.contentaiops.platform.application.error;

import java.util.Locale;

/**
 * 用户可见错误提示与校验文案的静态定义。
 *
 * <p>保留 HTTP 错误码和异常类型为英文机器标识，仅集中维护面向用户的中文提示，便于统一调整和国际化。
 */
public final class ErrorMessages {
    /** 静态消息常量类不允许实例化。 */
    private ErrorMessages() {}

    /** 用户名必填提示。 */
    public static final String USERNAME_REQUIRED = "用户名不能为空";

    /** 用户名长度提示。 */
    public static final String USERNAME_SIZE = "用户名长度必须在 {min} 到 {max} 个字符之间";

    /** 密码必填提示。 */
    public static final String PASSWORD_REQUIRED = "密码不能为空";

    /** 密码长度提示。 */
    public static final String PASSWORD_SIZE = "密码长度必须在 {min} 到 {max} 个字符之间";

    /** 显示名称必填提示。 */
    public static final String DISPLAY_NAME_REQUIRED = "显示名称不能为空";

    /** 显示名称长度提示。 */
    public static final String DISPLAY_NAME_SIZE = "显示名称长度必须在 {min} 到 {max} 个字符之间";

    /** 工作空间名称必填提示。 */
    public static final String WORKSPACE_NAME_REQUIRED = "工作空间名称不能为空";

    /** 工作空间名称长度提示。 */
    public static final String WORKSPACE_NAME_SIZE = "工作空间名称不能超过 {max} 个字符";

    /** 时区必填提示。 */
    public static final String TIMEZONE_REQUIRED = "时区不能为空";

    /** 时区长度提示。 */
    public static final String TIMEZONE_SIZE = "时区不能超过 {max} 个字符";

    /** 成员用户名必填提示。 */
    public static final String MEMBER_USERNAME_REQUIRED = "成员用户名不能为空";

    /** 角色必填提示。 */
    public static final String ROLE_REQUIRED = "角色不能为空";

    /** 角色代码长度提示。 */
    public static final String ROLE_SIZE = "角色代码不能超过 {max} 个字符";

    /** 资产标题必填提示。 */
    public static final String ASSET_TITLE_REQUIRED = "资产标题不能为空";

    /** 资产标题长度提示。 */
    public static final String ASSET_TITLE_SIZE = "资产标题不能超过 {max} 个字符";

    /** 页码最小值提示。 */
    public static final String PAGE_CANNOT_BE_NEGATIVE = "页码不能小于 0";

    /** 每页数量最小值提示。 */
    public static final String SIZE_TOO_SMALL = "每页数量不能小于 1";

    /** 每页数量最大值提示。 */
    public static final String SIZE_TOO_LARGE = "每页数量不能超过 100";

    /** 分页对象每页数量范围提示。 */
    public static final String INVALID_PAGE_SIZE = "每页数量必须在 1 到 100 之间";

    /** 未登录或登录失效提示。 */
    public static final String AUTHENTICATION_REQUIRED = "请先登录";

    /** 默认资源不存在提示。 */
    public static final String RESOURCE_NOT_FOUND = "请求的资源不存在";

    /** 默认资源冲突提示。 */
    public static final String RESOURCE_CONFLICT = "资源状态与现有记录冲突";

    /** 通用参数错误提示。 */
    public static final String INVALID_REQUEST = "请求参数无效";

    /** 路径或查询参数类型错误提示。 */
    public static final String INVALID_PARAMETER_TYPE = "请求参数格式不正确";

    /** 必填请求头缺失提示。 */
    public static final String MISSING_REQUEST_HEADER = "缺少必要的请求头";

    /** 请求体解析失败提示。 */
    public static final String MALFORMED_REQUEST_BODY = "请求体格式错误或包含未知字段";

    /** 未预期系统异常提示。 */
    public static final String INTERNAL_SERVER_ERROR = "服务器内部错误，请稍后重试";

    /** 资产不存在提示。 */
    public static final String ASSET_NOT_FOUND = "资产不存在";

    /** 资产创建失败提示。 */
    public static final String ASSET_CREATE_FAILED = "资产创建失败，请稍后重试";

    /** 资产并发修改冲突提示。 */
    public static final String ASSET_UPDATE_CONFLICT = "资产已被其他请求修改或删除，请刷新后重试";

    public static final String VERSION_PUBLICATION_REQUIRED = "请先完成版本、许可和独立审核流程；旧资产直接发布入口已停用";
    public static final String ASSET_FILES_IMMUTABLE = "正式或已撤回资产不能追加附件，请创建独立新版本";
    public static final String FILE_ACCESS_UNAVAILABLE = "文件当前没有可访问的资产关联";
    public static final String ASSET_WITHDRAWN = "资产已撤回，不能读取其文件";
    public static final String MEMBER_NOT_FOUND = "成员不存在";
    public static final String MEMBERSHIP_UPDATE_CONFLICT = "成员配置已变更，请刷新后重试";
    public static final String LAST_ADMINISTRATOR_REQUIRED = "不能停用或移除最后一名有效管理员的管理角色";
    public static final String OWNER_ROLE_IMMUTABLE = "所有者身份不能通过成员角色配置转移或移除";
    public static final String INVALID_MEMBERSHIP_STATUS = "成员状态无效";

    /** 上传请求缺少文件部件提示。 */
    public static final String FILE_REQUIRED = "请选择要上传的文件";

    /** 空文件提示。 */
    public static final String FILE_EMPTY = "文件内容不能为空";

    /** 上传大小超过容器限制提示。 */
    public static final String FILE_TOO_LARGE = "文件大小超过上传限制";

    /** 文件不存在提示。 */
    public static final String FILE_NOT_FOUND = "文件不存在";

    /** 文件对象创建失败提示。 */
    public static final String FILE_CREATE_FAILED = "文件记录创建失败，请稍后重试";

    /** 资产文件关联创建失败提示。 */
    public static final String FILE_ATTACH_FAILED = "文件关联创建失败，请稍后重试";

    /** 文件存储失败提示。 */
    public static final String FILE_STORAGE_FAILED = "文件存储失败，请稍后重试";

    /** 文件内容不可读取提示。 */
    public static final String FILE_CONTENT_UNAVAILABLE = "文件内容不可用，请稍后重试";

    /** 文件安全状态并发更新冲突提示。 */
    public static final String FILE_UPDATE_CONFLICT = "文件安全状态已被其他处理更新，请稍后重试";

    /** 处理任务创建失败提示。 */
    public static final String PROCESSING_TASK_CREATE_FAILED = "文件处理任务创建失败，请稍后重试";

    /** 读取上传临时内容失败提示。 */
    public static final String FILE_READ_FAILED = "读取上传文件失败，请稍后重试";

    /** 风险文件禁止下载提示。 */
    public static final String FILE_QUARANTINED = "文件存在安全风险，禁止下载";

    /** 文件尚未通过安全扫描提示。 */
    public static final String FILE_SECURITY_PENDING = "文件尚未通过安全扫描，请稍后再试";

    /** 安全扫描最终失败后禁止下载提示。 */
    public static final String FILE_SCAN_FAILED_BLOCKED = "文件安全扫描未通过，禁止下载";

    /** 上传任务不存在提示。 */
    public static final String UPLOAD_JOB_NOT_FOUND = "上传任务不存在";

    /** 上传批次不存在提示。 */
    public static final String UPLOAD_BATCH_NOT_FOUND = "上传批次不存在";

    /** 上传任务状态不可确认提示。 */
    public static final String UPLOAD_NOT_CONFIRMABLE = "上传任务当前状态不可确认登记";

    /** 上传任务重复确认冲突提示。 */
    public static final String UPLOAD_CONFIRM_CONFLICT = "上传任务已按其他动作确认，不能重复处理";

    /** 上传任务并发更新冲突提示。 */
    public static final String UPLOAD_JOB_UPDATE_CONFLICT = "上传任务已被其他请求处理，请刷新后重试";

    /** 上传文件隔离或扫描失败提示。 */
    public static final String UPLOAD_FILE_BLOCKED = "文件安全检查未通过，不能确认登记";

    /** 新建资产缺少标题提示。 */
    public static final String UPLOAD_TITLE_REQUIRED = "新建资产时资产标题不能为空";

    /** 关联资产或追加版本缺少资产 ID 提示。 */
    public static final String UPLOAD_LINK_ASSET_REQUIRED = "关联资产或追加版本时必须指定资产";

    /** 追加版本缺少版本内容提示。 */
    public static final String UPLOAD_VERSION_CONTENT_REQUIRED = "追加版本时必须提供版本内容";

    /** 追加版本引用文件与当前上传文件不一致提示。 */
    public static final String UPLOAD_VERSION_FILES_MISMATCH = "追加版本的版本文件必须且只能引用当前上传文件";

    /** 非失败或隔离任务不可重试提示。 */
    public static final String UPLOAD_JOB_NOT_RETRYABLE = "仅失败或隔离的上传任务可以重试";

    /** 原任务已存在有效重试任务时的冲突提示。 */
    public static final String UPLOAD_JOB_RETRY_ACTIVE = "该上传任务已有待确认或已登记的重试任务，请先处理现有任务";

    /** 单项重试未提交替换文件提示。 */
    public static final String UPLOAD_RETRY_FILE_REQUIRED = "请选择用于重试的文件";

    /** 上传队列时间筛选范围非法提示。 */
    public static final String UPLOAD_LIST_TIME_RANGE_INVALID = "创建时间筛选的开始时间不能晚于结束时间";

    /** 上传队列扩展名筛选格式非法提示。 */
    public static final String UPLOAD_LIST_EXTENSION_INVALID = "文件类型筛选仅支持 1 至 16 位字母或数字扩展名";

    /** 上传队列失败原因筛选过长提示。 */
    public static final String UPLOAD_LIST_FAILURE_CODE_TOO_LONG = "失败原因筛选不能超过 64 个字符";

    /** 导入任务不存在提示。 */
    public static final String IMPORT_JOB_NOT_FOUND = "导入任务不存在";

    /** 创建导入任务未指定上传批次提示。 */
    public static final String IMPORT_BATCH_REQUIRED = "创建导入任务必须指定上传批次";

    /** 导入请求缺少 CSV 文件提示。 */
    public static final String IMPORT_FILE_REQUIRED = "请选择要导入的 CSV 文件";

    /** 导入文件扩展名非 CSV 提示。 */
    public static final String IMPORT_CSV_ONLY = "导入文件扩展名必须为 .csv";

    /** 导入任务状态冲突提示。 */
    public static final String IMPORT_JOB_UPDATE_CONFLICT = "导入任务已被其他请求处理，请刷新后重试";

    /** 导入任务重复确认选择不一致提示。 */
    public static final String IMPORT_CONFIRM_CONFLICT = "导入任务已按其他选择确认，不能重复处理";

    /** 用户名重复提示。 */
    public static final String USERNAME_ALREADY_EXISTS = "用户名已存在";

    /** 登录凭据错误提示。 */
    public static final String INVALID_CREDENTIALS = "用户名或密码错误";

    /** 用户不存在提示。 */
    public static final String USER_NOT_FOUND = "用户不存在";

    /** BCrypt 密码长度限制提示。 */
    public static final String PASSWORD_TOO_LONG = "密码长度不能超过 72 个 UTF-8 字节";

    /** 工作空间角色非法提示。 */
    public static final String INVALID_WORKSPACE_ROLE = "工作空间角色无效";

    /** 用户已加入工作空间提示。 */
    public static final String USER_ALREADY_WORKSPACE_MEMBER = "用户已经是该工作空间的成员";

    /** 非工作空间有效成员提示。 */
    public static final String NOT_ACTIVE_WORKSPACE_MEMBER = "当前用户不是该工作空间的有效成员";

    /** 角色权限不足提示。 */
    public static final String ROLE_FORBIDDEN = "当前角色无权执行此操作";

    /** 数据完整性冲突日志模板。 */
    public static final String LOG_DATA_INTEGRITY_CONFLICT = "数据完整性冲突：{}";

    /** 未处理异常日志模板。 */
    public static final String LOG_UNHANDLED_EXCEPTION = "未处理的系统异常 requestId={} path={}";

    /** 生成单文件大小超限提示。 */
    public static String fileTooLarge(long maxBytes) {
        long mebibyte = 1024L * 1024L;
        if (maxBytes > 0 && maxBytes % mebibyte == 0) {
            return String.format(Locale.ROOT, "文件大小不能超过 %d MB", maxBytes / mebibyte);
        }
        return "文件大小不能超过 " + maxBytes + " 字节";
    }
}
