package com.contentaiops.platform.infrastructure.mapper;

import com.contentaiops.platform.domain.command.CommandOperation;
import com.contentaiops.platform.domain.command.CommandReceipt;
import java.util.UUID;
import org.apache.ibatis.annotations.*;

/** 同一空间资格锁内持久化不可变命令回执。 */
@Mapper
public interface CommandReceiptMapper {
    /** 复合主键防止不同空间、主体或业务操作混用回执。 */
    @Select(
            "SELECT workspace_id,actor_id,operation,request_key,fingerprint,result_id,request_id,trace_id,created_at FROM command_receipt WHERE workspace_id=#{workspaceId} AND actor_id=#{actorId} AND operation=#{operation} AND request_key=#{requestKey}")
    CommandReceipt find(
            @Param("workspaceId") UUID workspaceId,
            @Param("actorId") UUID actorId,
            @Param("operation") CommandOperation operation,
            @Param("requestKey") UUID requestKey);
    /** 只在命令成功后写入，与业务事务一并回滚。 */
    @Insert(
            "INSERT INTO command_receipt(workspace_id,actor_id,operation,request_key,fingerprint,result_id,request_id,trace_id,created_at) VALUES(#{workspaceId},#{actorId},#{operation},#{requestKey},#{fingerprint},#{resultId},#{requestId},#{traceId},#{createdAt})")
    void save(CommandReceipt receipt);
}
