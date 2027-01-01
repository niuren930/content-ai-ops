package com.contentaiops.platform.domain.insights;

import java.time.OffsetDateTime;
import java.util.*;

/** 确认后永久按原口径重放，禁止把历史任务范围从展示行数反推。
 * @param document 对创建者及有权收件人开放的统计结果
 * @param orders 所有参与制作指标的订单，即使不含明细也用于重新授权
 */
public record ReportSnapshot(Document document, List<UUID> orders) {
    /** 限制单次重放和全量鉴权的成本，超出时用户需收窄条件。 */
    public static final int MAX_ROWS = 2000;
    /** 三个内置模板，显示名同时用于预览和导出。 */
    public enum Template {
        /** 依据计划最近一次计算。 */
        READINESS("core.readiness", "内容准备报告"),
        /** 依据授权范围内的制作与审核队列。 */
        PRODUCTION("core.production", "制作与审核报告"),
        /** 依据清单修订与应领快照。 */
        USAGE("core.usage", "清单使用报告");
        /** 对外稳定键。 */
        public final String key;
        /** 模板名称。 */
        public final String title;
        /** 不从客户端接受标题。 */
        Template(String key, String title) {
            this.key = key;
            this.title = title;
        }
        /** 行业模板使用计划范围，实际模板身份还要按本空间与原批次复核。 */
        public static Template of(String key) {
            if (industry(key)) return READINESS;
            return Arrays.stream(values())
                    .filter(t -> t.key.equals(key))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("请选择报告模板"));
        }
    }
    /** 校验独立命名空间，未知核心键不能降级为行业模板。 */
    public static boolean industry(String key) {
        return key != null
                && key.length() <= 64
                && !key.startsWith("core.")
                && key.matches("[a-z][a-z0-9-]{0,39}[.][a-z][a-z0-9_]*");
    }
    /** 只允许本模板支持的参数，杜绝静默忽略筛选条件。
     * @param runId 行业报告使用的确切覆盖批次
     * @param bindingEpoch 分开统计不同代次
     * @param template 模板键
     * @param sourceId 准备计划或清单标识
     * @param period 制作周期
     * @param typeCode 制作资料类型
     * @param unitId 制作人当前所属组织
     * @param details 是否附业务明细
     * @param feedback 是否包含领取反馈处置计数
     */
    public record Parameters(
            String template,
            UUID sourceId,
            MetricPeriod period,
            String typeCode,
            UUID unitId,
            boolean details,
            boolean feedback,
            UUID runId,
            Long bindingEpoch) {
        /** 内置模板沿用既有请求，不能携带行业范围。 */
        public Parameters(
                String template,
                UUID sourceId,
                MetricPeriod period,
                String typeCode,
                UUID unitId,
                boolean details,
                boolean feedback) {
            this(template, sourceId, period, typeCode, unitId, details, feedback, null, null);
        }
        /** 预览与版本重放共用的参数边界。 */
        public Parameters {
            if (industry(template)
                    ? runId == null || bindingEpoch == null || bindingEpoch < 1
                    : runId != null || bindingEpoch != null) throw new IllegalArgumentException("请核对所选模板的覆盖批次与配置代次");
            var kind = Template.of(template);
            if (kind == Template.PRODUCTION) {
                if (sourceId != null
                        || period == null
                        || feedback
                        || typeCode != null && !typeCode.matches("[a-zA-Z0-9._-]{1,64}"))
                    throw new IllegalArgumentException("请核对制作周期与资料类型");
            } else if (sourceId == null
                    || period != null
                    || unitId != null
                    || typeCode != null
                    || feedback && kind != Template.USAGE) throw new IllegalArgumentException("请核对计划或清单与报告条件");
        }
    }
    /** 各格式共用结构，不允许存入凭据、模型输入或正文。
     * @param parameters 用户确认的条件
     * @param templateVersion 排版与字段版本
     * @param title 业务标题
     * @param observedAt 冻结数据时间
     * @param batchId 覆盖批次或清单修订，制作由版本定位
     * @param scope 业务范围与时间边界
     * @param notes 可核对的结论与限制
     * @param metrics 口径和值
     * @param rows 业务证据明细
     * @param exports 行业模板明确允许的导出格式，内置模板沿用原格式
     */
    public record Document(
            Parameters parameters,
            int templateVersion,
            String title,
            OffsetDateTime observedAt,
            UUID batchId,
            String scope,
            List<String> notes,
            List<Figure> metrics,
            List<Row> rows,
            Set<String> exports) {
        /** 兼容既有内置报告，无需改写已生成快照。 */
        public Document(
                Parameters parameters,
                int templateVersion,
                String title,
                OffsetDateTime observedAt,
                UUID batchId,
                String scope,
                List<String> notes,
                List<Figure> metrics,
                List<Row> rows) {
            this(parameters, templateVersion, title, observedAt, batchId, scope, notes, metrics, rows, null);
        }
        /** 保留顺序，拒绝半份明细。 */
        public Document {
            // 预览、后台生成和冷恢复均按同一顺序交付原模板允许的格式。
            if (industry(parameters.template()))
                exports = Collections.unmodifiableSortedSet(new TreeSet<>(Objects.requireNonNull(exports)));
            notes = List.copyOf(notes);
            metrics = List.copyOf(metrics);
            rows = List.copyOf(rows);
            if (rows.size() > MAX_ROWS) throw new IllegalArgumentException("明细超过两千行，请收窄条件或关闭明细");
        }
    }
    /** 明确统计单位与口径。
     * @param label 指标名称
     * @param unit 分母或数量单位
     * @param metric 原始指标
     */
    public record Figure(String label, String unit, Metric metric) {}
    /** 证据指针与必要业务描述。
     * @param sourceId 原始对象标识
     * @param label 业务名称
     * @param detail 观察时的事实
     */
    public record Row(UUID sourceId, String label, String detail) {}
    /** 防止漏掉报告内任一项授权依赖。 */
    public ReportSnapshot {
        orders = List.copyOf(orders);
        if (orders.size() > MAX_ROWS) throw new IllegalArgumentException("参与统计的制作单超过两千条，请缩短周期或限定类型");
    }
}
