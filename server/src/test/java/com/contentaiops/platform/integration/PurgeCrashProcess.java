package com.contentaiops.platform.integration;

import com.contentaiops.platform.application.file.PurgeJournal;
import com.contentaiops.platform.application.file.TransactionalFileRemoval;
import com.contentaiops.platform.domain.file.ContentFile;
import com.contentaiops.platform.infrastructure.storage.LocalFileStorage;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 仅由集成测试启动的隔离进程，强制退出以跳过事务完成回调。 */
public final class PurgeCrashProcess {
    /** 只有到达指定断点才使用该退出码，启动异常不能算作崩溃验证通过。 */
    static final int INTERRUPTED = 78;

    /** 三个中断点均使用临时卷和本次 Testcontainers 数据库中的孤立文件。 */
    enum Phase {
        STAGED,
        BEFORE_COMMIT,
        AFTER_COMMIT
    }

    /** 使用测试生成的标识定位文件，密码经子进程环境传递，不写入命令行。 */
    public static void main(String[] args) {
        var phase = Phase.valueOf(args[0]);
        var root = Path.of(args[1]);
        var workspace = UUID.fromString(args[2]);
        var id = UUID.fromString(args[3]);
        var storage = new LocalFileStorage(root);
        var journal = new PurgeJournal(root.resolve(".pending-purge"));
        var db = new DriverManagerDataSource(
                System.getenv("TEST_JDBC_URL"), System.getenv("TEST_DB_USER"), System.getenv("TEST_DB_PASSWORD"));
        var jdbc = new JdbcTemplate(db);
        new TransactionTemplate(new DataSourceTransactionManager(db)).executeWithoutResult(status -> {
            var file = jdbc.queryForObject(
                    "SELECT * FROM file_object WHERE workspace_id=? AND id=? AND lifecycle_status='ACTIVE' FOR UPDATE",
                    (row, index) -> ContentFile.create(
                            id,
                            workspace,
                            row.getString("original_name"),
                            row.getLong("size_bytes"),
                            row.getString("mime_type"),
                            row.getString("sha256"),
                            row.getString("object_key"),
                            row.getObject("created_at", OffsetDateTime.class)),
                    workspace,
                    id);
            if (phase == Phase.STAGED) {
                try {
                    journal.stage(file, storage);
                } catch (java.io.IOException error) {
                    throw new java.io.UncheckedIOException(error);
                }
                Runtime.getRuntime().halt(INTERRUPTED);
            }
            new TransactionalFileRemoval(storage, journal).remove(file);
            if (jdbc.update(
                            "UPDATE file_object SET lifecycle_status='DELETED', deleted_at=now(),lock_version=lock_version+1 WHERE workspace_id=? AND id=?",
                            workspace,
                            id)
                    != 1) throw new IllegalStateException("测试墓碑未写入");
            if (phase == Phase.BEFORE_COMMIT) Runtime.getRuntime().halt(INTERRUPTED);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                /** 提交已完成，正常清理副本的 afterCompletion 尚未执行。 */
                @Override
                public void afterCommit() {
                    Runtime.getRuntime().halt(INTERRUPTED);
                }
            });
        });
    }
}
