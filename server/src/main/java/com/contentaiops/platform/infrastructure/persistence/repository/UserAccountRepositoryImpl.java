package com.contentaiops.platform.infrastructure.persistence.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.contentaiops.platform.application.port.out.identity.UserAccountRepository;
import com.contentaiops.platform.domain.identity.UserAccount;
import com.contentaiops.platform.domain.identity.UserStatus;
import com.contentaiops.platform.infrastructure.mapper.UserAccountMapper;
import com.contentaiops.platform.infrastructure.persistence.entity.UserAccountEntity;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

/** 用户账户持久化适配器。 */
@Repository
public class UserAccountRepositoryImpl implements UserAccountRepository {
    private final UserAccountMapper mapper;

    public UserAccountRepositoryImpl(UserAccountMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public Optional<UserAccount> findByUsername(String username) {
        return Optional.ofNullable(mapper.selectOne(
                        new LambdaQueryWrapper<UserAccountEntity>().eq(UserAccountEntity::getUsername, username)))
                .map(this::toDomain);
    }

    @Override
    public Optional<UserAccount> findById(UUID id) {
        return Optional.ofNullable(mapper.selectById(id)).map(this::toDomain);
    }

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
        mapper.insert(entity);
        return toDomain(entity);
    }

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
