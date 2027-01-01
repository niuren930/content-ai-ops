package com.contentaiops.platform.application.file;

/** 音视频片段使用闭区间，单次最多交付 1 MiB，后续请求重新核对权限。
 * @param start 首字节位置，从零开始
 * @param end 最后一个字节位置，含本字节
 * @param total 原件总字节数
 */
public record PlaybackRange(long start, long end, long total) {
    /** 固定单次缓冲上限，不按原件总大小申请内存。 */
    public static final int MAX_BYTES = 1024 * 1024;

    /** 限制读取长度，保护存储端口不接收无效区间。 */
    public PlaybackRange {
        if (start < 0 || start > end || end >= total || end - start >= MAX_BYTES)
            throw new IllegalArgumentException("媒体片段无效");
    }

    /** 仅在完成附件鉴权后才提供文件总长度，用于客户端修正请求范围。
     */
    public static final class Unsatisfied extends RuntimeException {
        /** 原件长度，不包含路径或存储键。 */
        private final long total;
        /** 表示该原件无法满足所选范围。 */
        public Unsatisfied(long total) {
            super("请求的媒体字节范围无效");
            this.total = total;
        }
        /** 返回已授权原件总长度。 */
        public long total() {
            return total;
        }
    }

    /** 支持指定首尾、从起点至末尾、最后若干字节。未指定起点时第二个参数为尾部长度。 */
    public static PlaybackRange resolve(Long first, Long last, long total) {
        if (total <= 0 || (first == null && (last == null || last <= 0))) throw new Unsatisfied(total);
        long start = first == null ? Math.max(0, total - last) : first;
        long end = first == null || last == null ? total - 1 : Math.min(total - 1, last);
        if (start < 0 || start > end) throw new Unsatisfied(total);
        return new PlaybackRange(start, start + Math.min(end - start, MAX_BYTES - 1L), total);
    }

    /** 已受单段上限约束的实际读取长度，单位为字节。 */
    public int length() {
        return (int) (end - start + 1);
    }
}
