package com.contentaiops.platform.domain.audit;

/** 审计动作代码。与数据库中保存的字符串一一对应，新增动作时在此登记。 */
public enum AuditAction {
    /** 查看文件生命周期元数据。 */
    FILE_LIFECYCLE_READ,
    /** 业务归档文件并保留字节。 */
    FILE_ARCHIVE,
    /** 核对完整性后恢复文件。 */
    FILE_RESTORE,
    /** 二次确认后物理清理无引用文件。 */
    FILE_PURGE,
    /** 管理员修改空间文件保留策略。 */
    FILE_RETENTION_UPDATE,
    /** 管理员修改空间上传限制。 */
    UPLOAD_POLICY_UPDATE,
    /** 上传尝试因网络或后台超时收敛而失败。 */
    UPLOAD_JOB_INTERRUPTED,
    /** 本人登记可恢复上传的有序摘要清单。 */
    UPLOAD_PARTS_BEGIN,
    /** 本人已核对全部分片并开始合并。 */
    UPLOAD_PARTS_ASSEMBLE,
    /** 用户注册。 */
    AUTH_REGISTER,
    /** 用户登录。 */
    AUTH_LOGIN,
    /** 用户登出。 */
    AUTH_LOGOUT,
    /** 查询可访问的工作空间列表。 */
    WORKSPACE_LIST,
    /** 创建工作空间。 */
    WORKSPACE_CREATE,
    /** 管理员变更空间模式或启用的模块。 */
    WORKSPACE_FEATURES_UPDATE,
    /** 新增、修订或停用工作空间资料类型。 */
    CONTENT_TYPE_SAVE,
    /** 新建、改名、停用或恢复单位。 */
    UNIT_SAVE,
    /** 成员主动将自己的站内提醒标为已读。 */
    INBOX_READ,
    /** 成员加入组织单位。 */
    UNIT_ASSIGN,
    /** 成员移出组织单位。 */
    UNIT_REMOVE,
    /** 非工作空间有效成员访问被拒绝。 */
    WORKSPACE_ACCESS,
    /** 工作空间成员权限不足导致操作被拒绝。 */
    WORKSPACE_ACTION,
    /** 查询工作空间成员列表。 */
    MEMBERSHIP_LIST,
    /** 添加工作空间成员。 */
    MEMBERSHIP_ADD,
    /** 修改成员角色或有效状态。 */
    MEMBERSHIP_UPDATE,
    /** 计划管理者查询可复用的受众组名称。 */
    AUDIENCE_SEARCH,
    /** 批量分配中实际新增的成员关联。 */
    AUDIENCE_ADD,
    /** 批量分配中实际移除的成员关联。 */
    AUDIENCE_REMOVE,
    /** 创建自定义角色。 */
    ROLE_CREATE,
    /** 修改权限、范围或启用状态。 */
    ROLE_UPDATE,
    /** 删除未使用的角色。 */
    ROLE_DELETE,
    /** 查询资产列表。 */
    ASSET_LIST,
    /** 新建个人文件夹。 */
    FOLDER_CREATE,
    /** 重命名个人文件夹。 */
    FOLDER_RENAME,
    /** 删除个人文件夹并解除归类。 */
    FOLDER_DELETE,
    /** 整理个人目录中的资产。 */
    FOLDER_ORGANIZE,
    /** 变更团队分类标签。 */
    ASSET_LABEL,
    /** 更新本人收藏。 */
    ASSET_FAVORITE,
    /** 创建资产。 */
    ASSET_CREATE,
    /** 读取单个资产。 */
    ASSET_READ,
    /** 更新资产信息。 */
    ASSET_UPDATE,
    /** 发布资产。 */
    ASSET_PUBLISH,
    /** 下架资产。 */
    ASSET_WITHDRAW,
    /** 申请整理建议时记录本人和来源版本，不写模型输入输出。 */
    METADATA_SUGGEST,
    /** 采纳建议并成功登记草稿时关联运行记录。 */
    METADATA_ADOPT,
    VERSION_CREATE,
    VERSION_SUBMIT,
    VERSION_REVIEW,
    LICENSE_VERIFY,
    VERSION_PUBLISH,
    VERSION_WITHDRAW,
    /** 上传文件并关联到资产。 */
    FILE_UPLOAD,
    /** 查询资产关联文件列表。 */
    FILE_LIST,
    /** 下载文件内容。 */
    FILE_DOWNLOAD,
    /** 在线读取受保护的文件。 */
    FILE_PREVIEW,
    /** 读取受控正文检索结果，不在审计记录中保存输入和片段。 */
    FILE_TEXT_SEARCH,
    /** 按正式版授权查询问答原文，不保存问题。 */
    KNOWLEDGE_ASK,
    /** 读取小尺寸图片封面。 */
    FILE_THUMBNAIL,
    /** 创建独立上传任务并完成服务端预检。 */
    UPLOAD_JOB_CREATE,
    /** 确认上传任务并登记为资产、版本关联或跳过。 */
    UPLOAD_JOB_CONFIRM,
    /** 取消未确认的上传任务。 */
    UPLOAD_JOB_CANCEL,
    /** 对失败或隔离上传任务提交替换文件进行单项重试。 */
    UPLOAD_JOB_RETRY,
    /** 取消整个上传批次中未入库的任务。 */
    UPLOAD_BATCH_CANCEL,
    /** 创建 CSV 批量导入任务并生成逐行预览。 */
    IMPORT_JOB_CREATE,
    /** 确认 CSV 批量导入任务并写入逐行结果。 */
    IMPORT_JOB_CONFIRM,
    /** 完成文件恶意内容扫描。 */
    FILE_SECURITY_SCAN,
    /** 文件安全扫描本次失败，原请求追踪保持，重试或终态另由任务记录。 */
    FILE_SECURITY_SCAN_FAILED,
    /** 创建内容准备计划。 */
    PLAN_CREATE,
    /** 修改或启用内容准备计划。 */
    PLAN_UPDATE,
    /** 创建或修订计划需求。 */
    REQUIREMENT_WRITE,
    /** 发起覆盖计算并追加不可变批次。 */
    COVERAGE_RUN,
    /** 创建制作单并预占缺口。 */
    WORK_ORDER_CREATE,
    /** 按当前可见范围核对制作与审核指标。 */
    PRODUCTION_REPORT,
    /** 按清单开放快照核对领取与实际使用。 */
    USAGE_REPORT,
    /** 分派、接单、拒接或取消制作单。 */
    WORK_ORDER_UPDATE,
    /** 提交不可变制作稿件。 */
    DELIVERABLE_SUBMIT,
    /** 审核制作稿件并记录逐项结论。 */
    DELIVERABLE_REVIEW,
    /** 将通过审核的稿件发布为正式资产版本。 */
    WORK_ORDER_PUBLISH,
    /** 创建发布清单及其不可变修订。 */
    RELEASE_CREATE,
    /** 追加发布清单修订。 */
    RELEASE_UPDATE,
    /** 锁定或开放发布清单。 */
    RELEASE_LOCK,
    /** 录入或核验渠道回执。 */
    RECEIPT_RECORD,
    /** 开放发布清单供目标受众领取。 */
    RELEASE_OPEN,
    /** 关闭发布清单。 */
    RELEASE_CLOSE,
    /** 撤回发布清单并使其领取失效。 */
    RELEASE_INVALIDATE,
    /** 创建受控领取记录。 */
    CLAIM_CREATE,
    /** 查看、下载或确认使用领取内容。 */
    CLAIM_ACCESS,
    /** 领取记录随撤回或清单失效而终止。 */
    CLAIM_INVALIDATE,
    /** 更新外部副本处置状态。 */
    EXTERNAL_COPY_RESOLVE,
    /** 提交使用反馈。 */
    FEEDBACK_CREATE,
    /** 分流、处理、关闭、不采纳或重开反馈。 */
    FEEDBACK_MANAGE,
    /** 生成当前权限范围内的业务导出摘要。 */
    EXPORT_CREATE,
    /** 生成当前权限范围内的业务明细。 */
    EXPORT_DETAILS,
    /** 下载导入失败及待补证据行。 */
    IMPORT_ERRORS_DOWNLOAD,
    /** 签发站内邀请。 */
    INVITATION_ISSUE,
    /** 重新签发并作废旧邀请。 */
    INVITATION_REISSUE,
    /** 撤销未接受的邀请。 */
    INVITATION_REVOKE,
    /** 受邀账号确认加入空间。 */
    INVITATION_ACCEPT,
    /** 预览报告。 */
    REPORT_PREVIEW,
    /** 生成报告。 */
    REPORT_GENERATE,
    /** 查看报告版本。 */
    REPORT_READ,
    /** 导出报告。 */
    REPORT_EXPORT,
    /** 下载报告。 */
    REPORT_DOWNLOAD,
    /** 分享报告。 */
    REPORT_SHARE,
    /** 撤销报告分享。 */
    REPORT_REVOKE,
    /** 重试报告作业。 */
    REPORT_RETRY,
    /** 反馈报告问题。 */
    REPORT_FEEDBACK,
    /** 预检行业规则变更。 */
    INDUSTRY_PREVIEW,
    /** 变更行业规则绑定。 */
    INDUSTRY_CHANGE,
    /** 查阅已冻结行业统计和需求证据。 */
    INDUSTRY_INSIGHTS,
    /** 已授权的只读行业证据查询。 */
    INDUSTRY_TOOL
}
