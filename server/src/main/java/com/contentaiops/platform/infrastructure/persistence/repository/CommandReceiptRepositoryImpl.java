package com.contentaiops.platform.infrastructure.persistence.repository;

import com.contentaiops.platform.application.port.out.command.CommandReceiptRepository;
import com.contentaiops.platform.domain.command.CommandOperation;
import com.contentaiops.platform.domain.command.CommandReceipt;
import com.contentaiops.platform.infrastructure.mapper.CommandReceiptMapper;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

/** 命令回执的空间隔离持久化适配器。 */
@Repository
public class CommandReceiptRepositoryImpl implements CommandReceiptRepository {
    private final CommandReceiptMapper mapper;
    /** 注入回执映射器。 */
    public CommandReceiptRepositoryImpl(CommandReceiptMapper mapper) {
        this.mapper = mapper;
    }
    /** 查询当前主体的单项成功回执。 */
    public Optional<CommandReceipt> find(UUID workspaceId, UUID actorId, CommandOperation operation, UUID requestKey) {
        return Optional.ofNullable(mapper.find(workspaceId, actorId, operation, requestKey));
    }
    /** 保存不可变结果身份，不缓存正文和会话凭据。 */
    public void save(CommandReceipt receipt) {
        mapper.save(receipt);
    }
}
