package com.contentaiops.platform.file;

import static org.assertj.core.api.Assertions.*;

import com.contentaiops.platform.domain.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;

/** 分片、语义限制和融合均为独立可复核的领域规则。 */
class SemanticTextTest {
    /** 一个补充平面字符只计一个位置。第一批末尾完整时不再生成冗余窗口。 */
    @Test
    void keepsOverlapsAndCodePointOffsetsAcrossBatches() {
        String text = "𠀀".repeat(816);
        var batch = SemanticText.split(text, 1, 817);
        assertThat(batch.ready()).isFalse();
        assertThat(batch.next()).isEqualTo(769);
        assertThat(batch.chunks()).extracting(SemanticText.Chunk::start).containsExactly(1, 193, 385, 577);
        assertThat(batch.chunks()).allSatisfy(c -> assertThat(c.text()).isEqualTo("𠀀".repeat(240)));
        var last = SemanticText.split("𠀀".repeat(48) + "终", batch.next(), 817);
        assertThat(last.chunks()).singleElement().satisfies(c -> assertThat(c.text())
                .endsWith("终"));
        assertThat(last.ready()).isTrue();
        assertThat(last.next()).isEqualTo(818);
        assertThat(SemanticText.split(text, 1, 816).ready()).isTrue();
        assertThatThrownBy(() -> SemanticText.split("缺片", 1, 5)).isInstanceOf(IllegalArgumentException.class);
    }
    /** 同一附件多个语义片段不得重复加权，平分时保持字面候选优先。 */
    @Test
    void combinesRanksOncePerFile() {
        assertThat(SemanticText.fuse(List.of("a", "b"), List.of("c", "c", "b"), 3))
                .containsExactly("b", "a", "c");
        assertThat(SemanticText.fuse(List.of("a", "b"), List.of("c", "b"), 1)).containsExactly("b");
    }
    /** 已知相似度较高的相邻型号和不同商品不能混作同一份依据。 */
    @Test
    void semanticCandidatesMustRespectExplicitSubject() {
        assertThat(KnowledgeQuestion.parse("AC-17 的空气入口多久查一次？").supportsSemantic("机组 AC-17 每月检查进风口"))
                .isTrue();
        assertThat(KnowledgeQuestion.parse("AC-17 的空气入口多久查一次？").supportsSemantic("AC-170 每季检查出风口"))
                .isFalse();
        assertThat(KnowledgeQuestion.parse("保温水壶给老顾客卖多少钱？").supportsSemantic("保温杯会员价 99 元"))
                .isFalse();
        assertThat(KnowledgeQuestion.parse("进风口").supportsSemantic("每季检查出风口")).isFalse();
    }
}
