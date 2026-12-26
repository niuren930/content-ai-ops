package com.contentaiops.platform.infrastructure.persistence.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.application.port.out.identity.UserAccountRepository;
import com.contentaiops.platform.domain.identity.UserAccount;
import com.contentaiops.platform.domain.identity.UserStatus;
import com.contentaiops.platform.infrastructure.mapper.UserAccountMapper;
import com.contentaiops.platform.infrastructure.persistence.entity.UserAccountEntity;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;

/** 用户账户持久化适配器。 */
@Repository
public class UserAccountRepositoryImpl implements UserAccountRepository {
    private final UserAccountMapper mapper;

    /** 创建用户账户持久化适配器并注入 Mapper。 */
    public UserAccountRepositoryImpl(UserAccountMapper mapper) {
        this.mapper = mapper;
    }

    /** 按归一化后的用户名查询账户。 */
    @Override
    public Optional<UserAccount> findByUsername(String username) {
        return Optional.ofNullable(mapper.selectOne(
                        new LambdaQueryWrapper<UserAccountEntity>().eq(UserAccountEntity::getUsername, username)))
                .map(this::toDomain);
    }

    /** 按用户 ID 查询账户。 */
    @Override
    public Optional<UserAccount> findById(UUID id) {
        return Optional.ofNullable(mapper.selectById(id)).map(this::toDomain);
    }

    /** 新增用户账户并返回持久化结果。 */
    @Override
    public UserAccount save(UserAccount account) {
        UserAccountEntity entity = new UserAccountEntity();
        entity.setId(account.id());
        entity.setUsername(account.username());
        entity.setPasswordHash(account.passwordHash());
        entity.setDisplayName(account.displayName());
        entity.setStatus(account.status().name());
        entity.setCreatedAt(account.createdAt());
        entity.setUpdatedAt(account.createdAt());
        try {
            mapper.insert(entity);
        } catch (DuplicateKeyException duplicate) {
            throw UniqueConstraintConflict.translate(
                    duplicate, ErrorMessages.USERNAME_ALREADY_EXISTS, "user_account_username_key");
        }
        return toDomain(entity);
    }

    /** 将用户账户实体还原为领域对象。 */
    private UserAccount toDomain(UserAccountEntity entity) {
        return new UserAccount(
                entity.getId(),
                entity.getUsername(),
                entity.getPasswordHash(),
                entity.getDisplayName(),
                UserStatus.valueOf(entity.getStatus()),
                entity.getCreatedAt());
    }
}
