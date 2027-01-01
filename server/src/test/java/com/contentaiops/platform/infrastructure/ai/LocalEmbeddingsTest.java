package com.contentaiops.platform.infrastructure.ai;

import static org.assertj.core.api.Assertions.*;

import com.contentaiops.platform.domain.file.SemanticText;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 仅检查本机协议，不在单元测试启动真实模型。 */
class LocalEmbeddingsTest {
    /** 固定的两维模型用于检查乱序和非数值。 */
    private final LocalEmbeddings model =
            new LocalEmbeddings(true, "http://127.0.0.1:8801/v1/embeddings", "test", 2, 0.55, 2, 5);
    /** 响应编号恢复输入顺序，错代次、维度、零向量、重复以及字符串数字都拒绝。 */
    @Test
    void verifiesExactResponseAndNormalizes() throws Exception {
        var body =
                "{\"model\":\"test\",\"data\":[{\"index\":1,\"embedding\":[0,2]},{\"index\":0,\"embedding\":[3,4]}]}";
        var vectors = model.parse(body.getBytes(StandardCharsets.UTF_8), 2);
        assertThat(vectors.get(0)).containsExactly(0.6f, 0.8f);
        assertThat(vectors.get(1)).containsExactly(0f, 1f);
        for (String invalid : List.of(
                body + "{}",
                body.replace("test", "other"),
                body.replace(":1,", ":0,"),
                body.replace("[3,4]", "[4]"),
                body.replace("[3,4]", "[\"3\",4]"),
                body.replace("[3,4]", "[0,0]"),
                body.replace("[3,4]", "[1e100,4]")))
            assertThatThrownBy(() -> model.parse(invalid.getBytes(StandardCharsets.UTF_8), 2))
                    .isInstanceOfAny(IOException.class, IllegalArgumentException.class);
        assertThatThrownBy(() -> SemanticText.normalize(new float[] {Float.NaN}, 1))
                .isInstanceOf(IllegalArgumentException.class);
    }
    /** 本机固定地址不允许附带凭据和任意路径，关闭时不能请求模型。 */
    @Test
    void validatesDeploymentBoundary() {
        for (var url : List.of(
                "https://outside.example/v1/embeddings",
                "http://127.0.0.1:1234/v1/embeddings?key=test",
                "http://localhost:0/v1/embeddings"))
            assertThatThrownBy(() -> new LocalEmbeddings(true, url, "test", 2, 0.55, 3, 10))
                    .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LocalEmbeddings(false, "", "", 2, 0.55, 3, 10).question("问题"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> model.encode(List.of("x".repeat(241)))).isInstanceOf(IllegalArgumentException.class);
    }
}
