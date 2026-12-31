package com.contentaiops.platform.application.distribution;

import com.contentaiops.platform.domain.distribution.Release;
import com.contentaiops.platform.domain.distribution.ReleaseItem;
import com.contentaiops.platform.domain.distribution.ReleaseRevision;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 内容使用者可见的开放清单，不包含内部证据和渠道回执。
 * @param release 开放清单
 * @param revision 当前修订
 * @param items 可见内容项
 * @param myClaims 内容项到本人领取记录的映射
 */
public record AvailableReleaseView(
        Release release, ReleaseRevision revision, List<ReleaseItem> items, Map<UUID, UUID> myClaims) {}
