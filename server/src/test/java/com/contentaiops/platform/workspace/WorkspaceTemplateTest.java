package com.contentaiops.platform.workspace;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.contentaiops.platform.domain.workspace.CustomRole;
import com.contentaiops.platform.domain.workspace.WorkspaceFeature;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import com.contentaiops.platform.domain.workspace.WorkspaceTemplate;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** 外部贡献的模板也必须遵守系统授权与模块依赖。 */
class WorkspaceTemplateTest {
    /** 拒绝管理员、与角色不符的数据范围及系统保留名称。 */
    @Test
    void restrictsPresetsAndScopes() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new WorkspaceTemplate.Role("主管", "OWNER", "管理", CustomRole.Scope.WORKSPACE));
        assertThrows(
                IllegalArgumentException.class,
                () -> new WorkspaceTemplate.Role("主管", "OPERATOR", "管理", CustomRole.Scope.RELATED));
        assertThrows(
                IllegalArgumentException.class,
                () -> new WorkspaceTemplate.Role("管理员", "PRODUCER", "管理", CustomRole.Scope.RELATED));
        var role = new WorkspaceTemplate.Role("主管", "OPERATOR", "管理", CustomRole.Scope.WORKSPACE);
        assertFalse(role.permissions().contains(WorkspacePermission.EXPORT_DATA));
    }
    /** 拒绝重复原型、未标记的示例和缺少依赖的模块。 */
    @Test
    void validatesCatalogRows() {
        var role = new WorkspaceTemplate.Role("编导", "PRODUCER", "制作", CustomRole.Scope.RELATED);
        assertThrows(
                IllegalArgumentException.class,
                () -> new WorkspaceTemplate("MEDIA", "媒体", "用途", Set.of(), List.of(role, role), List.of(), List.of()));
        assertThrows(
                IllegalArgumentException.class,
                () -> new WorkspaceTemplate("MEDIA", "媒体", "用途", Set.of(), List.of(role), List.of(), List.of("普通标题")));
        assertThrows(
                IllegalArgumentException.class,
                () -> new WorkspaceTemplate(
                        "MEDIA",
                        "媒体",
                        "用途",
                        Set.of(WorkspaceFeature.WORK_ORDERS),
                        List.of(role),
                        List.of(),
                        List.of()));
    }
}
