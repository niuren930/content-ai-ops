package com.contentaiops.platform.asset;

import static org.junit.jupiter.api.Assertions.*;

import com.contentaiops.platform.domain.asset.*;
import com.contentaiops.platform.domain.asset.ContentTypeRule.*;
import java.util.*;
import org.junit.jupiter.api.Test;

/** 资料类型只约束其空间内的新登记，校验字段归一化和审核项冻结。 */
class ContentTypeRuleTest {
    /** 固定领域样例，不依赖当前时钟和数据库。 */
    private ContentTypeRule rule() {
        return new ContentTypeRule(
                "listing",
                "新品",
                1,
                true,
                List.of(
                        new Field("SKU", Kind.TEXT, true, List.of()), new Field("价格", Kind.NUMBER, false, List.of()),
                        new Field("上架日", Kind.DATE, false, List.of()), new Field("预售", Kind.BOOLEAN, false, List.of()),
                        new Field("颜色", Kind.SINGLE, false, List.of("红", "黑")),
                                new Field("渠道", Kind.MULTI, false, List.of("B", "A"))),
                List.of(new Check("PRICE", "价格正确")));
    }

    /** 业务编码按原样保留，真正的数字与多选按规范值比较。 */
    @Test
    void canonicalizesTypedValues() {
        var data = new HashMap<>(
                Map.of("SKU", " 001 ", "价格", "001.2300", "上架日", "2028-02-29", "预售", "false", "颜色", "红", "渠道", "B；A"));
        var saved = rule().normalize(data);
        assertEquals(
                Map.of("SKU", "001", "价格", "1.23", "上架日", "2028-02-29", "预售", "false", "颜色", "红", "渠道", "A;B"), saved);
        data.clear();
        assertEquals("001", saved.get("SKU"));
        assertThrows(UnsupportedOperationException.class, () -> saved.put("SKU", "x"));
    }

    /** 校验多余字段、必填、日期和选项，防止半合法数据进入匹配计算。 */
    @Test
    void rejectsInvalidValuesAndDefinitions() {
        var rule = rule();
        assertThrows(IllegalArgumentException.class, () -> rule.normalize(Map.of()));
        for (var pair : Map.of("价格", "1e5", "上架日", "2027-02-29", "预售", "maybe", "颜色", "白", "渠道", "A;A", "未登记", "x")
                .entrySet()) {
            assertThrows(
                    IllegalArgumentException.class,
                    () -> rule.normalize(Map.of("SKU", "001", pair.getKey(), pair.getValue())));
        }
        assertThrows(IllegalArgumentException.class, () -> new Field("选项", Kind.MULTI, false, List.of("A", " A")));
        assertThrows(IllegalArgumentException.class, () -> new Check("CONTENT_CORRECT", "冒用内置项"));
        assertThrows(
                IllegalArgumentException.class,
                () -> new ContentTypeRule(
                        "bad",
                        "重复",
                        1,
                        true,
                        List.of(rule.fields().getFirst(), rule.fields().getFirst()),
                        List.of()));
        var disabled = new ContentTypeRule(rule.code(), rule.name(), 2, false, rule.fields(), rule.checks());
        assertThrows(IllegalArgumentException.class, () -> disabled.normalize(Map.of("SKU", "001")));
    }

    /** 指定较短检查列表、伪造客户端快照都不能覆盖真实必检项。 */
    @Test
    void keepsOriginalReviewEvidenceAndRequiresNewChecks() {
        var original = rule();
        var later =
                new ContentTypeRule("listing", "新版", 2, true, original.fields(), List.of(new Check("PRICE", "双人核价")));
        var version = new VersionContent(
                "图",
                "listing",
                Set.of(),
                List.of(UUID.randomUUID()),
                AssetVersionTest.license(),
                List.of("EXTRA"),
                Map.of("SKU", "001"),
                later);
        var saved = version.governedBy(original);
        assertEquals(original, saved.typeRule());
        assertEquals(
                List.of("CONTENT_CORRECT", "FORMAT_READABLE", "PURPOSE_MATCH", "EXTRA", "PRICE"),
                saved.acceptanceItems());
        assertFalse(later.acceptsReview(saved.typeRule()));
        assertFalse(later.acceptsReview(null));
        assertTrue(original.acceptsReview(saved.typeRule()));
        assertNull(version.governedBy(null).typeRule());
    }
}
