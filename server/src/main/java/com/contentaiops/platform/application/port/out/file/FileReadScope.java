package com.contentaiops.platform.application.port.out.file;

import java.util.Objects;
import java.util.UUID;

/**
 * 生命周期元数据的当前读取范围；广泛读取仍须遵守制作单暂存隔离。
 * @param actorId 当前操作人，不能以空身份绕过暂存文件检查
 * @param broadRead 是否可以跨普通资产归属读取元数据
 * @param operator 是否具有管理制作单暂存资产的运营范围
 */
public record FileReadScope(UUID actorId, boolean broadRead, boolean operator) {
    /** 当前身份始终明确，广泛读取能力不能代替操作人。 */
    public FileReadScope {
        Objects.requireNonNull(actorId, "actorId");
    }
}
