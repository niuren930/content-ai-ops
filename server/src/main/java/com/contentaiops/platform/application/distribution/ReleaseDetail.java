package com.contentaiops.platform.application.distribution;

import com.contentaiops.platform.domain.distribution.ChannelReceipt;
import com.contentaiops.platform.domain.distribution.ExternalCopyDisposition;
import com.contentaiops.platform.domain.distribution.Release;
import com.contentaiops.platform.domain.distribution.ReleaseItem;
import com.contentaiops.platform.domain.distribution.ReleaseRevision;
import java.util.List;

/** 发布清单详情与开放前阻断原因。 */
public record ReleaseDetail(
        Release release,
        ReleaseRevision revision,
        List<ReleaseItem> items,
        List<ChannelReceipt> receipts,
        List<ExternalCopyDisposition> dispositions,
        List<String> openBlockers) {}
