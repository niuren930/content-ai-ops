package com.contentaiops.platform.domain.file;

import java.util.*;

/** 正式版的向量片段与字面引文使用相同字符单位，避免截断非基本平面汉字。 */
public final class SemanticText {
    /** 引文上限为 240 个码点。 */
    public static final int LENGTH = 240;
    /** 相邻片段重叠 48 个码点，保留段落边界附近的短语。 */
    private static final int STRIDE = 192;
    /** 单次只交付四段，控制本机模型的内存和等待时间。 */
    public static final int BATCH = 4;
    /** 只读入构造当前批次所需的字符。 */
    public static final int WINDOW = (BATCH - 1) * STRIDE + LENGTH;
    /** 仅提供无状态规则。 */
    private SemanticText() {}
    /** 待编码的连续片段。
     * @param start 从一开始的正文码点偏移
     * @param text 受保护的纯文本
     */
    public record Chunk(int start, String text) {}
    /** 允许在批次间恢复，最后一段已到末尾时不再创建重复短片段。
     * @param chunks 按起点升序的非空片段
     * @param next 下一批起点，完成时为长度加一
     * @param ready 本批已包含末尾
     */
    public record Batch(List<Chunk> chunks, int next, boolean ready) {}
    /** 输入只允许是从指定位置开始的完整窗口，不能在正文缺失时提前标记完成。 */
    public static Batch split(String window, int start, int total) {
        int[] points = window.codePoints().toArray();
        if (start < 1
                || start > total
                || total > DocumentText.MAX_CHARACTERS
                || points.length != Math.min(WINDOW, total - start + 1)) throw new IllegalArgumentException("正文窗口不完整");
        var chunks = new ArrayList<Chunk>();
        for (int offset = 0; chunks.size() < BATCH; offset += STRIDE) {
            int length = Math.min(LENGTH, points.length - offset);
            chunks.add(new Chunk(start + offset, new String(points, offset, length)));
            if (start + offset + length > total) return new Batch(List.copyOf(chunks), total + 1, true);
        }
        return new Batch(List.copyOf(chunks), start + BATCH * STRIDE, false);
    }
    /** 校验模型输出并归一化，索引和查询通过单位向量内积计算余弦相似度。 */
    public static float[] normalize(float[] input, int dimensions) {
        if (dimensions < 1 || dimensions > 4096 || input.length != dimensions)
            throw new IllegalArgumentException("向量维度不匹配");
        double norm = 0;
        for (float value : input) norm += (double) value * value;
        if (!Double.isFinite(norm) || norm == 0) throw new IllegalArgumentException("向量无效");
        double length = Math.sqrt(norm);
        var result = new float[input.length];
        for (int i = 0; i < input.length; i++) result[i] = (float) (input[i] / length);
        return result;
    }
    /** 两路排名按倒数排名融合，同一来源只出现一次，绝不通过相似度扩大授权。 */
    public static <T> List<T> fuse(List<T> literal, List<T> semantic, int limit) {
        var scores = new LinkedHashMap<T, Double>();
        // 采用常用的 RRF 平滑常数，避免单路首项挤掉两路共同召回的来源。
        final int smoothing = 60;
        for (var ranking : List.of(literal, semantic)) {
            int rank = 0;
            for (T item : new LinkedHashSet<>(ranking)) scores.merge(item, 1.0 / (smoothing + ++rank), Double::sum);
        }
        return scores.entrySet().stream()
                .sorted(Map.Entry.<T, Double>comparingByValue().reversed())
                .limit(limit)
                .map(Map.Entry::getKey)
                .toList();
    }
}
