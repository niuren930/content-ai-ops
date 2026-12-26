package com.contentaiops.platform.application.port.out.identity;

import com.contentaiops.platform.domain.identity.UserAccount;
import java.util.Optional;
import java.util.UUID;

/** 用户账户持久化端口。 */
public interface UserAccountRepository {
    /** 按归一化后的用户名查询账户。 */
    Optional<UserAccount> findByUsername(String username);

    /** 按用户 ID 查询账户。 */
    Optional<UserAccount> findById(UUID id);

    /** 保存新账户并返回持久化后的领域对象，用户名并发重复时抛出业务冲突。 */
    UserAccount save(UserAccount account);
}
