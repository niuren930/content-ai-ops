package com.contentaiops.platform.application.port.out.file;

import com.contentaiops.platform.domain.file.DocumentText;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** 只服务于后台提取，用户检索通过带有附件授权的独立入口。 */
public interface TextIndexRepository {
    /** 待解析的原件及其乐观锁身份。
     * @param workspaceId 文件空间
     * @param fileId 原件标识
     * @param revision 存储修订号
     * @param version 文件状态版本，阻止迟到结果恢复归档或隔离内容
     * @param objectKey 本地存储键，禁止对外返回
     * @param mime 预检后确定的类型
     * @param sizeBytes 原件字节数
     * @param sha256 登记摘要
     * @param attempt 本轮尝试序号，从 1 开始
     */
    record Source(
            UUID workspaceId,
            UUID fileId,
            int revision,
            long version,
            String objectKey,
            String mime,
            long sizeBytes,
            String sha256,
            int attempt) {}
    /** 只选取已关联、扫描通过且缺少当前修订索引的受支持原件。 */
    List<Source> pending(Set<String> formats, int limit);
    /** 重新锁定文件核对当时的存储修订与状态，旧结果不得回写。 */
    int save(Source source, DocumentText result);
}
