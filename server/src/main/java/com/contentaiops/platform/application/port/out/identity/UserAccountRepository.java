package com.contentaiops.platform.application.port.out.identity;

import java.util.Optional;
import java.util.UUID;

import com.contentaiops.platform.domain.identity.UserAccount;

/** 用户账户持久化端口。 */
public interface UserAccountRepository {
    Optional<UserAccount> findByUsername(String username);

    Optional<UserAccount> findById(UUID id);

    UserAccount create(String username, String passwordHash, String displayName);
}
