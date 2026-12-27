package com.contentaiops.platform.application.command;

import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.port.out.command.CommandReceiptRepository;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.domain.command.CommandOperation;
import com.contentaiops.platform.domain.command.CommandReceipt;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 复用业务事务记录成功身份；调用方先锁空间并重新授权，重放后仍按当前范围加载对象。 */
@Service
public class CommandIdempotencyService {
    private final CommandReceiptRepository receipts;
    private final WorkspaceRepository workspaces;
    private final ObjectMapper json;
    private final Clock clock;
    /** 注入空间回执、并发锁、规范化编码和时钟。 */
    public CommandIdempotencyService(
            CommandReceiptRepository receipts, WorkspaceRepository workspaces, ObjectMapper json, Clock clock) {
        this.receipts = receipts;
        this.workspaces = workspaces;
        this.json = json.copy().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
        this.clock = clock;
    }
    /** 参数同键异值返回冲突；首次成功的结果身份永久保留，失败不消耗键，不缓存授权和响应。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID execute(
            UUID workspaceId,
            UUID actorId,
            CommandOperation operation,
            UUID requestKey,
            Object parameters,
            RequestMetadata request,
            Supplier<UUID> command) {
        if (requestKey == null) throw new ApplicationExceptions.BadRequest("命令幂等键不能为空");
        workspaces.lockQualification(workspaceId);
        String digest = fingerprint(parameters);
        var existing =
                receipts.find(workspaceId, actorId, operation, requestKey).orElse(null);
        if (existing != null) {
            if (!existing.matches(digest)) throw new ApplicationExceptions.Conflict("相同幂等键的请求参数不一致，请核对原命令");
            return existing.resultId();
        }
        UUID result = command.get();
        receipts.save(new CommandReceipt(
                workspaceId,
                actorId,
                operation,
                requestKey,
                digest,
                result,
                request.requestId(),
                request.traceId(),
                OffsetDateTime.now(clock)));
        return result;
    }
    /** 按嵌套映射键排序生成摘要，字段顺序变化不产生第二个命令，不持久化原始参数。 */
    private String fingerprint(Object parameters) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(parameters)));
        } catch (JsonProcessingException | NoSuchAlgorithmException error) {
            throw new IllegalStateException("无法计算命令参数摘要", error);
        }
    }
}
