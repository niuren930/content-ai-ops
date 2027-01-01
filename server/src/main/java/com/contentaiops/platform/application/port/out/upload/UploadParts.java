package com.contentaiops.platform.application.port.out.upload;

import com.contentaiops.platform.domain.upload.UploadManifest;
import java.util.List;
import java.util.UUID;

/** 分片临时存储端口，仅允许已鉴权的本人会话访问。 */
public interface UploadParts {
    /** 用于恢复的最小分片信息，不加载正文。
     * @param number 从零开始的序号
     * @param sha256 冻结的分片摘要
     * @param received 是否已完成接收
     */
    record Part(int number, String sha256, boolean received) {}
    /** 读取已冻结的有序清单，未开启分片传输时为空。 */
    List<Part> list(UUID ws, UUID job);
    /** 接收时只查当前片，避免随文件增长反复装载整份清单。 */
    Part find(UUID ws, UUID job, int number);
    /** 仅在未绑定单请求接收者时允许开始或继续传输。 */
    boolean claimed(UUID ws, UUID job);
    /** 统计本空间全部分片任务的暂存预算，按声明的完整大小预留。 */
    long reserved(UUID ws);
    /** 按声明大小保存整份摘要清单。 */
    void create(UUID ws, UUID job, UploadManifest manifest);
    /** 仅补齐尚未传输的分片。 */
    int put(UUID ws, UUID job, int number, byte[] bytes);
    /** 单条二进制记录，避免持久化框架按数组查询多个标量。
     * @param content 本片原始字节，不能返回到外部接口
     */
    record Block(byte[] content) {}
    /** 一次最多读取一个分片，合并时顺序读取。 */
    Block read(UUID ws, UUID job, int number);
    /** 只有实际接收到新分片时才续期。 */
    void touch(UUID ws, UUID job);
    /** 完整清单抢占合并权，不能并发处理同一份内容。 */
    boolean claim(UUID ws, UUID job);
}
