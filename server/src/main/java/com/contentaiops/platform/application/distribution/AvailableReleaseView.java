package com.contentaiops.platform.application.distribution;

import com.contentaiops.platform.domain.distribution.Release;
import com.contentaiops.platform.domain.distribution.ReleaseItem;
import com.contentaiops.platform.domain.distribution.ReleaseRevision;
import java.util.List;

/** 内容使用者可见的开放清单，不包含内部证据和渠道回执。 */
public record AvailableReleaseView(Release release, ReleaseRevision revision, List<ReleaseItem> items) {}
