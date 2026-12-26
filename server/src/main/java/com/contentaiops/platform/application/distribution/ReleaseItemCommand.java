package com.contentaiops.platform.application.distribution;

import java.util.UUID;

/** 发布清单修订中要锁定的资产和版本对。 */
public record ReleaseItemCommand(UUID assetId, UUID versionId) {}
