package com.contentaiops.platform.domain.upload;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;

/** 分片身份由任务声明大小和有序摘要共同确定，不允许混入其他文件。
 * @param sizeBytes 准备阶段冻结的字节数
 * @param hashes 每个分片的 SHA-256，按原文件顺序排列
 */
public record UploadManifest(long sizeBytes, List<String> hashes) {
    /** 固定大小便于浏览器按位置切片，最后一片按余量计算。 */
    public static final int PART_BYTES = 4 * 1024 * 1024;
    /** 限制清单体积和单次事务的参数数量。 */
    public static final int MAX_PARTS = 4096;
    /** 声明的摘要只允许固定长度小写十六进制。 */
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    /** 先校验上界再计算片数，避免加法溢出。 */
    public UploadManifest {
        if (sizeBytes <= 0
                || sizeBytes > (long) PART_BYTES * MAX_PARTS
                || hashes == null
                || hashes.size() != Math.ceilDiv(sizeBytes, PART_BYTES)
                || hashes.stream()
                        .anyMatch(
                                value -> value == null || !SHA256.matcher(value).matches()))
            throw new IllegalArgumentException("分片清单与声明大小不一致或摘要格式错误");
        hashes = List.copyOf(hashes);
    }
    /** 最后一个分片恰满时仍按完整分片处理。 */
    public int length(int number) {
        if (number < 0 || number >= hashes.size()) throw new IllegalArgumentException("分片编号超出清单范围");
        return (int) Math.min(PART_BYTES, sizeBytes - (long) number * PART_BYTES);
    }
    /** 只有实际字节与清单同时匹配才能保存或交给预检。 */
    public void verify(int number, byte[] bytes) {
        verifyBytes(length(number), hashes.get(number), bytes);
    }
    /** 仅以冻结的大小、编号和当前片摘要校验，避免接收时重建完整清单。 */
    public static void verifyPart(long size, int number, String expected, byte[] bytes) {
        if (number < 0 || number >= MAX_PARTS) throw new IllegalArgumentException("分片编号超出清单范围");
        verifyBytes(Math.min(PART_BYTES, size - (long) number * PART_BYTES), expected, bytes);
    }
    /** 合并、接收使用相同的实际内容校验。 */
    private static void verifyBytes(long length, String expected, byte[] bytes) {
        if (bytes == null || bytes.length != length) throw new IllegalArgumentException("分片长度不匹配");
        try {
            String digest = HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            if (!digest.equals(expected)) throw new UploadJobStateException("分片内容与原文件不符，请重新选择原文件");
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }
    /** 已登记的计划只能原样恢复，连未传部分也必须来自首次选择的文件。 */
    public void requireSame(List<String> supplied) {
        if (!hashes.equals(supplied)) throw new UploadJobStateException("所选文件与原任务不一致，请选择原文件或新建上传");
    }
}
