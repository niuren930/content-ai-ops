package com.contentaiops.platform.infrastructure.config;

import com.contentaiops.platform.application.port.out.workspace.WorkspaceTemplateCatalog;
import com.contentaiops.platform.domain.workspace.WorkspaceTemplate;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/** 从发布包的声明式配置加载行业模板，不接受用户提供的文件或网址。 */
@Component
public class ClasspathWorkspaceTemplates implements WorkspaceTemplateCatalog {
    /** 服务运行期间固定的有序目录。 */
    private final List<WorkspaceTemplate> templates;

    /** 拒绝拼写错误与重复代码，避免预览和实际创建不一致。 */
    public ClasspathWorkspaceTemplates(ObjectMapper mapper) throws IOException {
        try (var input = new ClassPathResource("workspace-templates.json").getInputStream()) {
            WorkspaceTemplate[] rows = mapper.readerFor(WorkspaceTemplate[].class)
                    .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .readValue(input);
            templates = List.of(rows);
            if (templates.stream().map(WorkspaceTemplate::code).distinct().count() != templates.size())
                throw new IllegalArgumentException("行业模板代码不得重复");
        }
    }

    /** 仅读取经过校验的场景。 */
    @Override
    public List<WorkspaceTemplate> list() {
        return templates;
    }
}
