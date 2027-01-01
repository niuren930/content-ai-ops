package com.contentaiops.platform.infrastructure.mapper;

import com.contentaiops.platform.application.port.out.inbox.InboxRepository;
import com.contentaiops.platform.domain.inbox.InboxNotice;
import java.util.List;
import org.apache.ibatis.annotations.*;

/** 同一套实时投影供提醒分页、未读数和已读写入复用。 */
@Mapper
public interface InboxMapper extends InboxRepository {
    /** 只返回当前授权范围内的提醒，数据库先过滤再分页。 */
    @Override
    @SelectProvider(type = InboxSql.class, method = "list")
    List<InboxNotice> list(
            @Param("scope") Scope scope,
            @Param("filter") Filter filter,
            @Param("offset") long offset,
            @Param("limit") int limit);
    /** 顶栏计数不读取文件或审核正文。 */
    @Override
    @SelectProvider(type = InboxSql.class, method = "unread")
    long unread(@Param("scope") Scope scope);
    /** 已失效的提醒不接受回执，同一阶段重复操作无副作用。 */
    @Override
    @InsertProvider(type = InboxSql.class, method = "markRead")
    int markRead(@Param("scope") Scope scope, @Param("keys") List<String> keys);
}
