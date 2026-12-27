package com.contentaiops.platform.application.port.out.command;

import com.contentaiops.platform.domain.command.CommandOperation;
import com.contentaiops.platform.domain.command.CommandReceipt;
import java.util.Optional;
import java.util.UUID;

/** 通用幂等回执端口，读取和写入均限定当前空间、主体与操作。 */
public interface CommandReceiptRepository {
    /** 调用方持有空间资格锁，同键的并发请求只能串行读取。 */
    Optional<CommandReceipt> find(UUID workspaceId, UUID actorId, CommandOperation operation, UUID requestKey);
    /** 成功后在业务事务内追加回执，业务失败或回滚时不得保留。 */
    void save(CommandReceipt receipt);
}
