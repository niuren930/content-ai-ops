package com.contentaiops.platform.file;

import static org.assertj.core.api.Assertions.*;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.file.FileDownloadPolicy;
import com.contentaiops.platform.domain.file.*;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 业务归档独立于安全与上传状态，墓碑不可恢复或发布。 */
class FileLifecycleTest {
    /** 归档与恢复不能伪造安全判定或已确认登记状态。 */
    @Test
    void archiveAndRestoreKeepSafetyAndPublicationSeparate() {
        var now = OffsetDateTime.now();
        var file = ContentFile.reconstitute(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "test.txt",
                5,
                "text/plain",
                "a".repeat(64),
                "object",
                UploadStatus.IMPORTED,
                SecurityStatus.CLEAN,
                ContentProcessingStatus.NOT_STARTED,
                1,
                now);
        assertThat(file.isReadyForPublication()).isTrue();
        file.archive(now);
        assertThat(file.isReadyForPublication()).isFalse();
        assertThatThrownBy(() -> FileDownloadPolicy.ASSET.requireClean(file))
                .isInstanceOf(ApplicationExceptions.Conflict.class);
        assertThatThrownBy(() -> FileDownloadPolicy.DELIVERY.requireClean(file))
                .isInstanceOf(ApplicationExceptions.Conflict.class);
        file.restore(now);
        assertThat(file.isReadyForPublication()).isTrue();
        assertThat(file.securityStatus()).isEqualTo(SecurityStatus.CLEAN);
        assertThat(file.uploadStatus()).isEqualTo(UploadStatus.IMPORTED);
        file.purge(now);
        assertThat(file.isReadyForPublication()).isFalse();
        assertThatThrownBy(() -> file.restore(now)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> file.archive(now)).isInstanceOf(IllegalStateException.class);
    }
    /** 空间默认关闭清理，并拒绝不合理期限与负版本。 */
    @Test
    void retentionHasConservativeDefaultsAndBoundedDays() {
        assertThat(FileRetentionPolicy.defaults()).isEqualTo(new FileRetentionPolicy(30, false, 0));
        assertThatThrownBy(() -> new FileRetentionPolicy(0, true, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FileRetentionPolicy(36501, true, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FileRetentionPolicy(30, true, -1)).isInstanceOf(IllegalArgumentException.class);
    }
}
