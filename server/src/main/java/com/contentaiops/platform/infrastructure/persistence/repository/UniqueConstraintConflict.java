package com.contentaiops.platform.infrastructure.persistence.repository;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import java.util.Arrays;
import org.postgresql.util.PSQLException;
import org.springframework.dao.DuplicateKeyException;

/** 只转换当前写入明确识别的 PostgreSQL 唯一约束，避免把主键等其他冲突误报为业务重复。 */
final class UniqueConstraintConflict {
    /** 仅提供无状态的异常转换。 */
    private UniqueConstraintConflict() {}

    /** 使用驱动提供的约束名，避免解析本地化错误文本。未知约束保留原异常交给统一处理器。 */
    static RuntimeException translate(DuplicateKeyException duplicate, String message, String... constraints) {
        if (duplicate.getMostSpecificCause() instanceof PSQLException postgres
                && postgres.getServerErrorMessage() != null
                && Arrays.asList(constraints)
                        .contains(postgres.getServerErrorMessage().getConstraint())) {
            return new ApplicationExceptions.Conflict(message);
        }
        return duplicate;
    }
}
