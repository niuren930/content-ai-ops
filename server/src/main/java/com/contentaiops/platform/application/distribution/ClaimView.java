package com.contentaiops.platform.application.distribution;

import com.contentaiops.platform.domain.distribution.Claim;
import com.contentaiops.platform.domain.distribution.ClaimAccessEvent;
import com.contentaiops.platform.domain.distribution.Release;
import com.contentaiops.platform.domain.distribution.ReleaseItem;
import com.contentaiops.platform.domain.distribution.ReleaseRevision;
import com.contentaiops.platform.domain.file.ContentFile;
import java.util.List;

/** 受控领取详情及当前下载可用性。 */
public record ClaimView(
        Claim claim,
        Release release,
        ReleaseRevision revision,
        ReleaseItem item,
        List<ContentFile> files,
        List<ClaimAccessEvent> events,
        boolean downloadable,
        String blockedReason) {}
