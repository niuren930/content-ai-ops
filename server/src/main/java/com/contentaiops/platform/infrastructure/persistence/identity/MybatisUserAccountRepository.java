package com.contentaiops.platform.infrastructure.persistence.identity;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.contentaiops.platform.application.port.out.identity.UserAccountRepository;
import com.contentaiops.platform.domain.identity.UserAccount;
import com.contentaiops.platform.infrastructure.persistence.entity.UserAccountEntity;
import com.contentaiops.platform.infrastructure.persistence.mapper.UserAccountMapper;

/** MyBatis-Plus 用户账户持久化适配器。 */
@Repository
public class MybatisUserAccountRepository implements UserAccountRepository {
    private final UserAccountMapper mapper;

    public MybatisUserAccountRepository(UserAccountMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public Optional<UserAccount> findByUsername(String username) {
        UserAccountEntity entity = mapper.selectOne(new LambdaQueryWrapper<UserAccountEntity>()
                .eq(UserAccountEntity::getUsername, username));
        return Optional.ofNullable(entity).map(this::toDomain);
    }

    @Override
    public Optional<UserAccount> findById(UUID id) {
        return Optional.ofNullable(mapper.selectById(id)).map(this::toDomain);
    }

    @Override
    public UserAccount create(String username, String passwordHash, String displayName) {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        UserAccountEntity entity = new UserAccountEntity();
        entity.setId(UUID.randomUUID());
        entity.setUsername(username);
        entity.setPasswordHash(passwordHash);
        entity.setDisplayName(displayName);
        entity.setStatus("ACTIVE");
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);
        mapper.insert(entity);
        return toDomain(entity);
    }

    private UserAccount toDomain(UserAccountEntity entity) {
        return new UserAccount(entity.getId(), entity.getUsername(), entity.getPasswordHash(), entity.getDisplayName(),
                entity.getStatus(), entity.getCreatedAt());
    }
}
