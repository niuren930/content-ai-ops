package com.contentaiops.platform.application.port.out.identity;

import com.contentaiops.platform.domain.identity.UserAccount;
import java.util.Optional;
import java.util.UUID;

/** 用户账户持久化端口。 */
public interface UserAccountRepository {
    Optional<UserAccount> findByUsername(String username);

    Optional<UserAccount> findById(UUID id);

    UserAccount save(UserAccount account);
}
