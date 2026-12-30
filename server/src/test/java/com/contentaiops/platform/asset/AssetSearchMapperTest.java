package com.contentaiops.platform.asset;

import static org.assertj.core.api.Assertions.assertThat;

import com.contentaiops.platform.infrastructure.mapper.AssetMapper;
import java.util.HashMap;
import java.util.UUID;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

/** 无需数据库即可验证 MyBatis 实际解析的授权范围、条件绑定和稳定排序。 */
class AssetSearchMapperTest {
    /** 使用与仓储相同的参数名构造动态 SQL，折叠空白便于比较语义。 */
    private String sql(UUID actor, String title, String publication, String sort) {
        Configuration configuration = new Configuration();
        configuration.addMapper(AssetMapper.class);
        var params = new HashMap<String, Object>();
        params.put("workspaceId", UUID.randomUUID());
        params.put("actorId", actor);
        params.put("title", title);
        params.put("publication", publication);
        params.put("sort", sort);
        params.put("limit", 13);
        params.put("offset", 12L);
        return configuration
                .getMappedStatement(AssetMapper.class.getName() + ".search")
                .getBoundSql(params)
                .getSql()
                .replaceAll("\\s+", " ")
                .trim();
    }

    /** 普通分页继续排除制作暂存资产，不强加创建人或发布状态条件。 */
    @Test
    void defaultScope() {
        assertThat(sql(null, "", null, "NEWEST"))
                .contains("a.workspace_id = ?", "wo.staging_asset_id = a.id")
                .doesNotContain("a.created_by", "strpos", "a.current_version_id")
                .endsWith("ORDER BY a.created_at DESC, a.id DESC LIMIT ? OFFSET ?");
    }

    /** 标题以参数绑定，受限主体的授权关系必须与各发布状态同时存在。 */
    @Test
    void restrictedScope() {
        UUID actor = UUID.randomUUID();
        assertThat(sql(actor, "a%_", "PENDING", "TITLE"))
                .contains(
                        "wo.staging_asset_id = a.id",
                        "a.created_by = CAST(? AS text)",
                        "af.asset_id = a.id",
                        "v.reviewer_id = ?",
                        "strpos(lower(a.title), lower(?)) > 0",
                        "a.status != 'WITHDRAWN' AND a.current_version_id IS NULL")
                .doesNotContain("a%_")
                .endsWith("ORDER BY a.title ASC, a.id ASC LIMIT ? OFFSET ?");
        assertThat(sql(actor, "", "PUBLISHED", "OLDEST"))
                .contains("a.status != 'WITHDRAWN' AND a.current_version_id IS NOT NULL")
                .endsWith("ORDER BY a.created_at ASC, a.id ASC LIMIT ? OFFSET ?");
        assertThat(sql(actor, "", "WITHDRAWN", "NEWEST"))
                .contains("a.status = 'WITHDRAWN'")
                .doesNotContain("a.current_version_id");
    }
}
