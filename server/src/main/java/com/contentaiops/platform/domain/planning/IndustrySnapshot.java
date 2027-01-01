package com.contentaiops.platform.domain.planning;

import com.contentaiops.platform.domain.insights.Metric;
import java.util.*;
import java.util.stream.Collectors;

/** 按原绑定分别统计必需需求，不跨模块、代次或行为合并，不持有候选内容。
 * @param module 模块键
 * @param name 模块名称
 * @param epoch 需求绑定代次
 * @param behavior 行为版本
 * @param policy 随批次冻结的口径与模板
 * @param totals 全部必需行的独立汇总
 * @param groups 按获准条件组合的明细与证据
 */
public record IndustrySnapshot(
        String module, String name, long epoch, int behavior, Policy policy, List<Metric> totals, List<Group> groups) {
    /** 持久化和首次计算均使用不可变列表。 */
    public IndustrySnapshot {
        totals = List.copyOf(totals);
        groups = List.copyOf(groups);
    }

    /** 一个模块同一行为只使用一组维度，指标明细可以直接核对。
     * @param dimensions 参与分组的需求条件编码及中文名称
     * @param formulas 保留稳定键、算法和单位
     * @param templates 在当前行为可用的报告模板
     * @param tools 受控的批次证据查询工具
     */
    public record Policy(
            Map<String, String> dimensions, List<Formula> formulas, List<Template> templates, List<Tool> tools) {
        /** 使用固定排序，确保 JSON 往返后明细顺序一致。 */
        public Policy {
            dimensions = Collections.unmodifiableMap(new TreeMap<>(dimensions));
            formulas = List.copyOf(formulas);
            templates = List.copyOf(templates);
            tools = List.copyOf(tools);
            var keys = formulas.stream().map(Formula::key).collect(Collectors.toSet());
            if (dimensions.size() > 4
                    || formulas.isEmpty()
                    || formulas.size() > 12
                    || keys.size() != formulas.size()
                    || templates.stream().anyMatch(t -> !keys.containsAll(t.metrics())))
                throw new IllegalArgumentException("行业指标或报告引用不完整");
        }
    }
    /** 一次只读查询的边界，输出限于原计划的需求修订标识。
     * @param key 工具键
     * @param description 用户可见的用途
     * @param timeoutMs 宿主等待上限，毫秒
     * @param maxRows 最大证据条数
     */
    public record Tool(String key, String description, int timeoutMs, int maxRows) {
        /** 不允许无限等待或越过单次上限。 */
        public Tool {
            if (description == null
                    || description.isBlank()
                    || description.length() > 120
                    || description.chars().anyMatch(Character::isISOControl)
                    || timeoutMs < 1
                    || timeoutMs > 3000
                    || maxRows < 1
                    || maxRows > 10) throw new IllegalArgumentException("行业工具的说明或预算无效");
        }
    }
    /** 模板仅引用已注册指标，不接受脚本和自定义内容。
     * @param key 模板键
     * @param title 业务名称
     * @param metrics 按展示顺序选用的指标键
     * @param exports 可导出的文件格式
     */
    public record Template(String key, String title, List<String> metrics, Set<String> exports) {
        /** 缺少内容或重复指标不能生成可复核的报告。 */
        public Template {
            metrics = List.copyOf(metrics);
            // JSON 数组需跨 JVM 稳定重放，不能依赖不可变集合的随机遍历顺序。
            exports = Collections.unmodifiableSortedSet(new TreeSet<>(exports));
            if (metrics.isEmpty()
                    || Set.copyOf(metrics).size() != metrics.size()
                    || !Set.of("HTML", "CSV", "MARKDOWN").containsAll(exports))
                throw new IllegalArgumentException("行业报告的指标或导出格式无效");
        }
    }
    /** 允许统计的覆盖事实，均来自已去重并完成分配的结果。 */
    public enum Measure {
        /** 需求行数。 */
        REQUIREMENTS,
        /** 存在内容缺件的需求行数。 */
        MISSING_ITEMS,
        /** 已完全满足的需求行数。 */
        COVERED_ITEMS,
        /** 已有渠道回执的完整需求行数。 */
        READY_ITEMS,
        /** 入选版本标识，跨需求去重。 */
        SELECTED_VERSIONS,
        /** 目标份数。 */
        REQUIRED,
        /** 合格份数。 */
        ELIGIBLE,
        /** 已就绪份数。 */
        READY,
        /** 缺件份数。 */
        MISSING,
        /** 合格但尚未上架的份数。 */
        PENDING;

        /** 份数按需求汇总，版本去重单独计算。 */
        private long value(CoverageLine line) {
            return switch (this) {
                case REQUIREMENTS -> 1;
                case MISSING_ITEMS -> line.missingQuantity() > 0 ? 1 : 0;
                case COVERED_ITEMS -> line.missingQuantity() == 0 ? 1 : 0;
                case READY_ITEMS -> line.readyQuantity() == line.requiredQuantity() ? 1 : 0;
                case REQUIRED -> line.requiredQuantity();
                case ELIGIBLE -> line.eligibleQuantity();
                case READY -> line.readyQuantity();
                case MISSING -> line.missingQuantity();
                case PENDING -> line.pendingListingQuantity();
                case SELECTED_VERSIONS -> throw new IllegalArgumentException("版本数必须按标识去重");
            };
        }
    }
    /** 宿主支持的有限聚合方法。 */
    public enum Operation {
        /** 按符合条件的需求计数。 */
        COUNT,
        /** 按版本标识去重。 */
        COUNT_DISTINCT,
        /** 按份数汇总。 */
        SUM,
        /** 先汇总再计算百分比。 */
        RATIO
    }
    /** 只接受可验证分母和单位的口径。
     * @param key 指标键
     * @param label 业务名称
     * @param operation 聚合方法
     * @param numerator 分子或计数依据
     * @param denominator 比率分母，纯计数留空
     * @param unit 分母或计数的展示单位
     */
    public record Formula(
            String key, String label, Operation operation, Measure numerator, Measure denominator, String unit) {
        /** 分子、分母须来自同一类事实，不允许按多行百分比求均值。 */
        public Formula {
            boolean items = Set.of(
                            Measure.REQUIREMENTS, Measure.MISSING_ITEMS, Measure.COVERED_ITEMS, Measure.READY_ITEMS)
                    .contains(numerator);
            boolean versions = numerator == Measure.SELECTED_VERSIONS;
            boolean valid =
                    switch (operation) {
                        case COUNT -> items && denominator == null;
                        case COUNT_DISTINCT -> versions && denominator == null;
                        case SUM -> !items && !versions && denominator == null;
                        case RATIO -> !versions
                                && (items ? denominator == Measure.REQUIREMENTS : denominator == Measure.REQUIRED)
                                && numerator != denominator;
                    };
            if (!valid || !(items ? "项" : "份").equals(unit)) throw new IllegalArgumentException("行业统计的聚合、分母或单位不匹配");
        }
        /** 没有必需行时即使是计数也明确标记无样本。 */
        private Metric calculate(int version, List<CoverageLine> lines) {
            boolean ratio = operation == Operation.RATIO;
            if (lines.isEmpty())
                return new Metric(key, version, ratio ? "PERCENT" : "COUNT", null, null, null, "NO_REQUIRED");
            long n = operation == Operation.COUNT_DISTINCT
                    ? lines.stream()
                            .flatMap(l -> l.selectedVersionIds().stream())
                            .distinct()
                            .count()
                    : lines.stream().mapToLong(numerator::value).sum();
            Metric m = ratio
                    ? Metric.percent(
                            key, n, lines.stream().mapToLong(denominator::value).sum())
                    : Metric.count(key, n);
            return new Metric(key, version, m.unit(), m.numerator(), m.denominator(), m.value(), m.reason());
        }
    }
    /** 明细只含授权过的维度和本批证据标识。
     * @param values 需求条件原值，缺少可选维度时不填该键
     * @param metrics 当前分组各项指标
     * @param revisionIds 实际贡献的需求修订
     */
    public record Group(Map<String, String> values, List<Metric> metrics, List<UUID> revisionIds) {
        /** 冻结本组全部贡献，防止重放时按当前需求补值。 */
        public Group {
            values = Map.copyOf(values);
            metrics = List.copyOf(metrics);
            revisionIds = List.copyOf(revisionIds);
        }
    }
    /** 同一组证据只聚合一次，输入须已按绑定分区。 */
    public static IndustrySnapshot calculate(
            String module,
            String name,
            long epoch,
            int version,
            Policy policy,
            List<CoverageLine> lines,
            Map<UUID, RequirementRevision> revisions) {
        var required = lines.stream().filter(CoverageLine::required).toList();
        var grouped = new LinkedHashMap<Map<String, String>, List<CoverageLine>>();
        for (var line : required) {
            var revision = revisions.get(line.requirementRevisionId());
            if (revision == null
                    || !line.workspaceId().equals(revision.workspaceId())
                    || !line.requirementId().equals(revision.requirementId()))
                throw new IllegalArgumentException("缺少行业需求原修订");
            var values = new TreeMap<String, String>();
            var rule = revision.typeRule();
            for (var key : policy.dimensions().keySet()) {
                if (rule == null
                        || rule.industry() == null
                        || !rule.industry().module().equals(module)
                        || rule.industry().epoch() != epoch
                        || rule.industry().behavior() != version
                        || !rule.industry().searchable().contains(key)
                        || !rule.industry().exportable().contains(key))
                    throw new IllegalArgumentException("原修订未允许该指标维度");
                if (revision.matchFields().containsKey(key))
                    values.put(key, revision.matchFields().get(key));
            }
            grouped.computeIfAbsent(values, ignored -> new ArrayList<>()).add(line);
        }
        var groups = new ArrayList<Group>();
        grouped.forEach((values, rows) -> groups.add(new Group(
                values,
                aggregate(policy, version, rows),
                rows.stream().map(CoverageLine::requirementRevisionId).toList())));
        return new IndustrySnapshot(module, name, epoch, version, policy, aggregate(policy, version, required), groups);
    }
    /** 汇总和分组各自读取原始贡献，不能把分组去重数或比率相加。 */
    private static List<Metric> aggregate(Policy policy, int version, List<CoverageLine> rows) {
        return policy.formulas().stream().map(f -> f.calculate(version, rows)).toList();
    }
}
