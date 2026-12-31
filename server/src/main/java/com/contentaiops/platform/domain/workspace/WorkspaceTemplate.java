package com.contentaiops.platform.domain.workspace;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 可移植的空间起点，不包含任何成员、凭据或跨空间对象引用。
 * @param code 稳定场景代码
 * @param name 展示名
 * @param summary 典型用途
 * @param features 推荐功能组合
 * @param roles 供管理员选择复制的业务角色
 * @param audiences 仅供分组参考，不自动加入
 * @param folders 可选的两级团队目录建议
 * @param samples 选用时创建的草稿标题
 */
public record WorkspaceTemplate(
        String code,
        String name,
        String summary,
        Set<WorkspaceFeature> features,
        List<Role> roles,
        List<String> audiences,
        List<String> samples,
        List<Folder> folders) {
    /**
     * 行业推荐目录，旧版模板可省略。
     * @param name 顶层名称
     * @param children 直属子目录名称
     */
    public record Folder(String name, List<String> children) {
        /** 同级目录忽略大小写去重。 */
        public Folder {
            name = directoryName(name);
            children = children.stream().map(WorkspaceTemplate::directoryName).toList();
            unique(children);
        }
    }

    /** 按目录创建规则校验模板，避免非法配置导致空间初始化失败。 */
    private static String directoryName(String raw) {
        String name = raw.strip();
        if (name.isBlank()
                || name.length() > 64
                || name.chars().anyMatch(Character::isISOControl)
                || Set.of("全部内容", "我创建的", "未归类").contains(name)) throw new IllegalArgumentException("无效的模板目录名称");
        return name;
    }

    /** 限制单层规模并核对名称。 */
    private static void unique(List<String> names) {
        if (names.size() > 20
                || names.stream()
                                .map(n -> n.toLowerCase(Locale.ROOT))
                                .distinct()
                                .count()
                        != names.size()) throw new IllegalArgumentException("同级团队目录不能重复或超过20项");
    }

    /** 兼容无目录的原有模板。 */
    public WorkspaceTemplate(
            String code,
            String name,
            String summary,
            Set<WorkspaceFeature> features,
            List<Role> roles,
            List<String> audiences,
            List<String> samples) {
        this(code, name, summary, features, roles, audiences, samples, List.of());
    }
    /** 加载配置时即校验，避免用户创建时才发现模板不可用。 */
    public WorkspaceTemplate {
        folders = folders == null ? List.of() : List.copyOf(folders);
        unique(folders.stream().map(Folder::name).toList());
        features = Set.copyOf(features);
        roles = List.copyOf(roles);
        audiences = List.copyOf(audiences);
        samples = List.copyOf(samples);
        if (!code.matches("[A-Z][A-Z0-9_]{0,47}")
                || name.isBlank()
                || summary.isBlank()
                || !WorkspaceFeature.valid(features)
                || roles.stream().map(Role::preset).distinct().count() != roles.size()
                || roles.stream()
                                .map(r -> r.name().toLowerCase(Locale.ROOT))
                                .distinct()
                                .count()
                        != roles.size()
                || samples.size() > 5
                || samples.stream().anyMatch(s -> !s.startsWith("[示例] ") || s.length() > 120)
                || samples.stream().distinct().count() != samples.size()
                || audiences.stream().anyMatch(String::isBlank)) throw new IllegalArgumentException("行业模板配置无效：" + code);
    }

    /**
     * 根据已有业务角色推导权限，不允许模板下发管理或导出授权。
     * @param name 复制后的业务角色名
     * @param preset 内置业务角色原型
     * @param description 成员职责
     * @param scope 角色数据范围
     */
    public record Role(String name, String preset, String description, CustomRole.Scope scope) {
        /** 预检业务角色的名称保留字和范围约束。 */
        public Role {
            name = name.strip();
            if (!Set.of("OPERATOR", "PRODUCER", "REVIEWER", "PUBLISHER", "CONSUMER")
                            .contains(preset)
                    || description.isBlank()) throw new IllegalArgumentException("仅支持有职责说明的内置业务角色原型");
            CustomRole.validateDefinition(name, description, scope, permissions(preset));
        }

        /** 复用内置权限矩阵，保留模块关闭时的角色定义。 */
        public Set<WorkspacePermission> permissions() {
            return permissions(preset);
        }

        /** 仅复制业务授权，显式排除治理权限。 */
        private static Set<WorkspacePermission> permissions(String preset) {
            WorkspaceRole base = WorkspaceRole.parse(preset).orElseThrow();
            return Arrays.stream(WorkspacePermission.values())
                    .filter(base::allows)
                    .filter(p -> p != WorkspacePermission.EXPORT_DATA
                            && p != WorkspacePermission.WORKSPACE_VIEW_AUDIT
                            && p != WorkspacePermission.WORKSPACE_MANAGE_MEMBERS)
                    .collect(Collectors.toUnmodifiableSet());
        }
    }
}
