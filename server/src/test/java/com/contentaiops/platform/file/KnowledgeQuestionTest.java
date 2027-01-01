package com.contentaiops.platform.file;

import static org.assertj.core.api.Assertions.*;

import com.contentaiops.platform.domain.file.KnowledgeQuestion;
import org.junit.jupiter.api.Test;

/** 引文检索必须能解释所用关键词，禁止将空问题与通配符扩张为全库查询。 */
class KnowledgeQuestionTest {
    /** 已命中主题时仍需对齐具体属性与型号，避免误报同系列的其他产品。 */
    @Test
    void checksExplicitAttributesAndModelNumbers() {
        var query = KnowledgeQuestion.parse("ABC-01 设备的滤网是什么颜色？");
        assertThat(query.supports("ABC-01 设备的滤网每月更换")).isFalse();
        assertThat(query.supports("ABC-010 设备滤网颜色为白色")).isFalse();
        assertThat(query.supports("ABC-01-B 设备滤网颜色为白色")).isFalse();
        assertThat(query.supports("abc-01 设备滤网颜色为白色")).isTrue();
        assertThat(KnowledgeQuestion.parse("保温杯会员价是多少？").supports("保温杯单价 129 元"))
                .isFalse();
        assertThat(KnowledgeQuestion.parse("型号ABC的滤网").supports("型号ABD的滤网")).isFalse();
    }
    /** 中文长问题使用相邻双字，明确型号保留大小写无关的精确标点。 */
    @Test
    void keepsCjkTermsAndLiteralModelNumbers() {
        var query = KnowledgeQuestion.parse("设备更换滤网前需要做哪些准备？");
        assertThat(query.terms()).contains("更换", "滤网").hasSizeLessThanOrEqualTo(8);
        assertThat(query.minimumMatches()).isEqualTo(2);
        assertThat(KnowledgeQuestion.parse("How to use ABC-01_A%?").terms()).contains("abc-01_a%");
        assertThat(KnowledgeQuestion.parse("%_!").terms()).isEmpty();
        assertThat(KnowledgeQuestion.parse("会员价").terms()).containsExactly("会员价", "会员", "员价");
        assertThatThrownBy(() -> KnowledgeQuestion.parse("   ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> KnowledgeQuestion.parse("x".repeat(129))).isInstanceOf(IllegalArgumentException.class);
    }
}
