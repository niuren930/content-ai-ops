package com.contentaiops.platform.domain.asset;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;

/**
 * 空间内一份不可变类型规则，编码由空间内配置唯一确定，业务字段仍用兼容旧版的短文本保存。
 * @param code 类型稳定编码
 * @param name 业务显示名称
 * @param revision 同编码的配置版本，从 1 开始
 * @param enabled 是否允许按此规则新登记内容和创建需求
 * @param fields 结构化字段定义
 * @param checks 附加审核项，不能删除平台的基础审核项
 * @param industry 已确认的行业约束，普通类型和历史规则留空
 */
public record ContentTypeRule(
        String code,
        String name,
        int revision,
        boolean enabled,
        List<Field> fields,
        List<Check> checks,
        Industry industry) {
    /** 兼容既有工作空间手工配置。 */
    public ContentTypeRule(
            String code, String name, int revision, boolean enabled, List<Field> fields, List<Check> checks) {
        this(code, name, revision, enabled, fields, checks, null);
    }
    /** 行业类型独立于管理员可编辑的普通字段。
     * @param module 模块键
     * @param epoch 本次绑定代次
     * @param behavior 已确认行为版本
     * @param qualityRule 质量规则键
     * @param submitRequired 送审前必填的附加字段
     * @param publishRequired 入库前必填的附加字段
     * @param searchable 允许关键字查询的字段
     * @param exportable 允许业务明细导出的字段
     * @param labels 随修订保留的字段名称，键仍用于 CSV 与接口
     */
    public record Industry(
            String module,
            long epoch,
            int behavior,
            String qualityRule,
            List<String> submitRequired,
            List<String> publishRequired,
            List<String> searchable,
            List<String> exportable,
            Map<String, String> labels) {
        /** 防止外部集合改写历史约束。 */
        public Industry {
            submitRequired = List.copyOf(submitRequired);
            publishRequired = List.copyOf(publishRequired);
            searchable = List.copyOf(searchable);
            exportable = List.copyOf(exportable);
            labels = labels == null ? Map.of() : Map.copyOf(labels);
        }
    }
    /** 单独记录行业核对结论，不允许自动代替人工签字。 */
    public static final String INDUSTRY_CHECK = "INDUSTRY_REVIEW";
    /** 业务界面显示中文名称，同时保留接口编码便于定位。 */
    private String displayField(String code) {
        if (industry == null || !industry.labels().containsKey(code)) return code;
        return industry.labels().get(code) + "（" + code + "）";
    }
    /** 进入后续阶段时沿用创建时的必填规则，入库也要复核送审条件。 */
    public void requireStage(Map<String, String> fields, boolean publishing) {
        if (industry == null) return;
        for (String field : industry.submitRequired())
            if (!fields.containsKey(field))
                throw new AssetStateException("送审前须填写行业字段「" + displayField(field) + "」，请补全后登记新稿");
        if (publishing)
            for (String field : industry.publishRequired())
                if (!fields.containsKey(field))
                    throw new AssetStateException("入库前须填写行业字段「" + displayField(field) + "」，请补全后登记新稿");
    }
    /** 制作人可补充业务事实，不能覆盖派单时已确定的匹配条件。 */
    public Map<String, String> deliveryFields(Map<String, String> locked, Map<String, String> supplied) {
        var values = new LinkedHashMap<>(locked);
        for (var entry : BusinessFields.freeze(supplied).entrySet()) {
            var old = values.putIfAbsent(entry.getKey(), entry.getValue());
            if (old != null && !old.equals(entry.getValue()))
                throw new IllegalArgumentException("不能更改制作单冻结的字段「" + entry.getKey() + "」");
        }
        return normalize(values);
    }
    /** 允许追加的检查项为基础三项和反馈转需求保留位置。 */
    private static final int MAX_CHECKS = 7;
    /** 限制单个选择字段和多选值的规模。 */
    private static final int MAX_OPTIONS = 30;
    /** 审核项代码或说明不得冒用既有检查项目。 */
    private static final Set<String> BUILT_INS =
            Set.of("CONTENT_CORRECT", "FORMAT_READABLE", "PURPOSE_MATCH", "FEEDBACK_ADDRESSED");

    /** 按字段名和项目编码去重，保留配置顺序。 */
    public ContentTypeRule {
        if (code == null || !code.matches("[a-zA-Z0-9._-]{1,64}") || revision < 1)
            throw new IllegalArgumentException("资料类型编码或修订号不正确");
        name = label(name);
        if (fields == null
                || checks == null
                || fields.stream().anyMatch(Objects::isNull)
                || checks.stream().anyMatch(Objects::isNull)) throw new IllegalArgumentException("请提供完整的字段与审核项列表");
        fields = List.copyOf(fields);
        checks = List.copyOf(checks);
        if (fields.size() > BusinessFields.MAX_FIELDS
                || fields.stream().map(Field::name).distinct().count() != fields.size())
            throw new IllegalArgumentException("字段最多 20 个，名称不得重复");
        if (checks.size() > MAX_CHECKS
                || checks.stream().map(Check::code).distinct().count() != checks.size()
                || checks.stream().map(Check::label).distinct().count() != checks.size())
            throw new IllegalArgumentException("附加审核项最多 7 个，编码和名称不得重复");
    }

    /** 可通过 JSON、CSV 和网页互通的字段类型。 */
    public enum Kind {
        /** 单行文本或业务标识，保留前导零。 */
        TEXT,
        /** 十进制数，不使用浮点数比较。 */
        NUMBER,
        /** 无时区的日历日期。 */
        DATE,
        /** 以 true 或 false 保存。 */
        BOOLEAN,
        /** 从已定义选项中选一项。 */
        SINGLE,
        /** 英文分号分隔的多项，按选项文本排序以便精确比较。 */
        MULTI
    }

    /**
     * 业务字段约束，不参与权限判断。
     * @param name 字段名
     * @param kind 值的规范化规则
     * @param required 新登记版本与制作需求是否必须填写
     * @param options 单选或多选使用的候选文本
     */
    public record Field(String name, Kind kind, boolean required, List<String> options) {
        /** 拒绝无法可靠还原的多选分隔符和重复选项。 */
        public Field {
            name = label(name);
            if (kind == null) throw new IllegalArgumentException("请选择字段类型");
            options = options == null
                    ? List.of()
                    : options.stream().map(ContentTypeRule::label).toList();
            boolean choice = kind == Kind.SINGLE || kind == Kind.MULTI;
            if (choice == options.isEmpty()
                    || options.size() > MAX_OPTIONS
                    || Set.copyOf(options).size() != options.size()
                    || options.stream().anyMatch(item -> item.contains(";") || item.contains("；")))
                throw new IllegalArgumentException(name + " 的选择项须为 1 至 30 个不同的值且不能含分号，其他字段无需选项");
        }

        /** 输入已完成短文本校验，多选按集合比较，日期拒绝不存在的日历日。 */
        private String normalize(String value) {
            return switch (kind) {
                case TEXT -> value;
                case NUMBER -> {
                    if (!value.matches("-?[0-9]+(\\.[0-9]+)?")) throw new IllegalArgumentException(name + " 需要十进制数字");
                    yield new BigDecimal(value).stripTrailingZeros().toPlainString();
                }
                case DATE -> {
                    try {
                        if (!value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")
                                || LocalDate.parse(value).getYear() < 1)
                            throw new IllegalArgumentException(name + " 需要 YYYY-MM-DD 日期");
                    } catch (DateTimeParseException invalid) {
                        throw new IllegalArgumentException(name + " 日期无效");
                    }
                    yield value;
                }
                case BOOLEAN -> {
                    if (!Set.of("true", "false").contains(value))
                        throw new IllegalArgumentException(name + " 只能为 true 或 false");
                    yield value;
                }
                case SINGLE, MULTI -> {
                    var values = Arrays.stream(value.split("[;；]", -1))
                            .map(String::strip)
                            .toList();
                    if (kind == Kind.SINGLE && values.size() != 1
                            || !options.containsAll(values)
                            || Set.copyOf(values).size() != values.size())
                        throw new IllegalArgumentException(name + " 包含无效或重复的选项");
                    yield String.join(";", new TreeSet<>(values));
                }
            };
        }
    }

    /**
     * 每种内容在平台验收项之外的必检项。
     * @param code 稳定编码，绑定验收证据
     * @param label 供审核人阅读的检查要求
     */
    public record Check(String code, String label) {
        /** 与版本及制作单的验收项编码限制一致。 */
        public Check {
            if (code == null || !code.matches("[A-Z0-9_]{1,40}") || BUILT_INS.contains(code))
                throw new IllegalArgumentException("附加审核编码须为 1 至 40 位大写字母、数字或下划线，不能使用内置编码");
            label = ContentTypeRule.label(label);
        }
    }

    /** 配置中只允许简短可读名称。 */
    private static String label(String input) {
        String result = input == null ? "" : input.strip();
        if (result.isBlank()
                || result.codePointCount(0, result.length()) > 64
                || result.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("名称和选项须为 1 至 64 字的单行文本");
        return result;
    }

    /** 已注册类型按白名单校验，防止字段拼写错误导致漏匹配；未注册类型保留既有自由录入。 */
    public Map<String, String> normalize(Map<String, String> input) {
        if (!enabled) throw new IllegalArgumentException("该资料类型已停用，请选择其他类型");
        var values = BusinessFields.freeze(input);
        var normalized = new LinkedHashMap<String, String>();
        for (var field : fields) {
            String value = values.get(field.name());
            if (value == null && field.required())
                throw new IllegalArgumentException("请填写必填字段「" + displayField(field.name()) + "」");
            if (value != null) normalized.put(field.name(), field.normalize(value));
        }
        if (normalized.size() != values.size()) {
            if (industry != null)
                throw new IllegalArgumentException("行业字段未定义 · businessFields."
                        + values.keySet().stream()
                                .filter(k -> !normalized.containsKey(k))
                                .sorted()
                                .findFirst()
                                .orElseThrow());
            throw new IllegalArgumentException("包含该类型未定义的字段，请核对业务字段名");
        }
        return BusinessFields.freeze(normalized);
    }

    /** 新增或改变必检项后，不能把未按同一要求审核的历史版本当作已符合新要求。 */
    public boolean acceptsReview(ContentTypeRule reviewed) {
        // 仅凭相同文字的手工审核项不能充当已绑定行业检查的依据。
        if (industry != null
                && (reviewed == null
                        || reviewed.industry() == null
                        || !industry.module().equals(reviewed.industry().module())
                        || !industry.qualityRule().equals(reviewed.industry().qualityRule()))) return false;
        return checks.isEmpty()
                || reviewed != null
                        && reviewed.code().equals(code)
                        && reviewed.checks().containsAll(checks);
    }

    /** 合并用户明确提交的验收项与强制项，超出上限不能截断。 */
    public List<String> requiredChecks(List<String> items) {
        Set<String> merged = new LinkedHashSet<>(items);
        if (items.size() != merged.size()) throw new IllegalArgumentException("验收项不得重复");
        checks.forEach(item -> merged.add(item.code()));
        if (merged.size() > 10) throw new IllegalArgumentException("合并类型审核项后不得超过 10 项");
        return List.copyOf(merged);
    }
}
