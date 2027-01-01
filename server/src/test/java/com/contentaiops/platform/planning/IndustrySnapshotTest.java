package com.contentaiops.platform.planning;

import static com.contentaiops.platform.domain.planning.IndustrySnapshot.Measure.*;
import static com.contentaiops.platform.domain.planning.IndustrySnapshot.Operation.*;
import static org.assertj.core.api.Assertions.*;

import com.contentaiops.platform.domain.asset.ContentTypeRule;
import com.contentaiops.platform.domain.planning.*;
import com.contentaiops.platform.domain.planning.IndustrySnapshot.*;
import java.time.OffsetDateTime;
import java.util.*;
import org.junit.jupiter.api.Test;

/** 独立核对同一版本复用和多组分母。 */
class IndustrySnapshotTest {
    /** 本次业务空间。 */
    private final UUID ws = UUID.randomUUID();
    /** 原始配置只允许按地区分组。 */
    private final ContentTypeRule rule = new ContentTypeRule(
            "demo.paper",
            "样卷",
            1,
            true,
            List.of(new ContentTypeRule.Field("region", ContentTypeRule.Kind.TEXT, false, List.of())),
            List.of(),
            new ContentTypeRule.Industry(
                    "demo", 4, 2, "demo.check", List.of(), List.of(), List.of("region"), List.of("region"), Map.of()));
    /** 需求修订按标识保存。 */
    private final Map<UUID, RequirementRevision> revisions = new HashMap<>();
    /** 同一版本可被多项需求复用。 */
    private final UUID version = UUID.randomUUID();
    /** 四种合法聚合。 */
    private final Policy policy = new Policy(
            Map.of("region", "地区"),
            List.of(
                    new Formula("demo.ratio", "覆盖率", RATIO, ELIGIBLE, REQUIRED, "份"),
                    new Formula("demo.gaps", "缺件", SUM, MISSING, null, "份"),
                    new Formula("demo.count", "缺件项", COUNT, MISSING_ITEMS, null, "项"),
                    new Formula("demo.unique", "入选版本", COUNT_DISTINCT, SELECTED_VERSIONS, null, "份")),
            List.of(),
            List.of());
    /** 目标数量可变，每条需求复用一份合格版本。 */
    private CoverageLine line(String region, int quantity, boolean required) {
        var now = OffsetDateTime.now();
        var r = RequirementRevision.create(
                        ws,
                        UUID.randomUUID(),
                        1,
                        "样卷",
                        rule.code(),
                        Map.of("region", region),
                        false,
                        quantity,
                        required,
                        now,
                        List.of("CONTENT_CORRECT"),
                        "样例",
                        UUID.randomUUID(),
                        now)
                .governedBy(rule);
        revisions.put(r.id(), r);
        return new CoverageLine(
                UUID.randomUUID(),
                ws,
                null,
                r.requirementId(),
                r.id(),
                "key",
                r.title(),
                r.typeCode(),
                required,
                now,
                quantity,
                1,
                0,
                quantity - 1,
                1,
                List.of(),
                List.of(version),
                List.of(UUID.randomUUID()));
    }
    /** 分组百分比为一百和二十，汇总按二除以六计算。 */
    @Test
    void aggregatesBeforeRoundingAndDeduplicates() {
        var data = IndustrySnapshot.calculate(
                "demo",
                "合成",
                4,
                2,
                policy,
                List.of(line("东", 1, true), line("西", 5, true), line("南", 100, false)),
                revisions);
        assertThat(data.groups()).hasSize(2);
        assertThat(data.groups().getFirst().metrics().getFirst().value()).isEqualByComparingTo("100");
        assertThat(data.groups().getLast().metrics().getFirst().value()).isEqualByComparingTo("20");
        assertThat(data.totals().getFirst().value()).isEqualByComparingTo("33.3");
        assertThat(data.totals().getFirst().denominator()).isEqualTo(6);
        assertThat(data.totals()).extracting(m -> m.numerator()).containsExactly(2L, 4L, 1L, 1L);
        assertThat(data.totals()).allMatch(m -> m.version() == 2);
    }
    /** 没有必需项时所有指标都不应显示为零。 */
    @Test
    void optionalIsNotAnObservedZero() {
        var data = IndustrySnapshot.calculate("demo", "合成", 4, 2, policy, List.of(line("东", 5, false)), revisions);
        assertThat(data.groups()).isEmpty();
        assertThat(data.totals())
                .allMatch(m ->
                        m.value() == null && m.numerator() == null && m.reason().equals("NO_REQUIRED"));
    }
    /** 拒绝无效单位、分母、字段或代次，格式顺序应跨进程稳定。 */
    @Test
    void rejectsUntrustedScopes() {
        var rows = List.of(line("东", 1, true));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new Formula("demo.x", "错", RATIO, READY, REQUIREMENTS, "份"));
        assertThatIllegalArgumentException().isThrownBy(() -> new Formula("demo.x", "错", SUM, MISSING, null, "项"));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> IndustrySnapshot.calculate("demo", "合成", 3, 2, policy, rows, revisions));
        var hidden = new Policy(Map.of("review_code", "内部编号"), policy.formulas(), List.of(), List.of());
        assertThatIllegalArgumentException()
                .isThrownBy(() -> IndustrySnapshot.calculate("demo", "合成", 4, 2, hidden, rows, revisions));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new Template("demo.report", "报告", List.of("demo.x"), Set.of("SCRIPT")));
        assertThat(new Template("demo.report", "报告", List.of("demo.x"), Set.of("HTML", "CSV")).exports())
                .containsExactly("CSV", "HTML");
    }
}
