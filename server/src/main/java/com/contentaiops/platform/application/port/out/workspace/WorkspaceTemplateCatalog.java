package com.contentaiops.platform.application.port.out.workspace;

import com.contentaiops.platform.domain.workspace.WorkspaceTemplate;
import java.util.List;

/** 受信任的只读模板源，预览和创建使用同一快照。 */
public interface WorkspaceTemplateCatalog {
    /** 按推荐顺序列出场景。 */
    List<WorkspaceTemplate> list();
}
