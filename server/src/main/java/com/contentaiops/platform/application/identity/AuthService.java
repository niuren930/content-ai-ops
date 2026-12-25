package com.contentaiops.platform.application.identity;

import java.util.Locale;
import java.util.UUID;
import cn.dev33.satoken.stp.StpUtil;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.port.out.identity.UserAccountRepository;
import com.contentaiops.platform.common.ApiExceptions;
import com.contentaiops.platform.domain.identity.UserAccount;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
/** 实现注册、登录、登出和当前用户查询。 */
public class AuthService {
    private final UserAccountRepository users;
    private final PasswordEncoder passwordEncoder;
    private final AuditService audit;

    /** 创建认证服务并注入用户仓储、密码编码器和审计服务。 */
    public AuthService(UserAccountRepository users, PasswordEncoder passwordEncoder, AuditService audit) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.audit = audit;
    }

    /** 创建新账户，用户名归一化并以 BCrypt 保存密码摘要。 */
    @Transactional
    public UserAccount register(String username, String password, String displayName) {
        String normalized = username.trim().toLowerCase(Locale.ROOT);
        if (users.findByUsername(normalized).isPresent()) {
            throw new ApiExceptions.Conflict("Username already exists");
        }
        UserAccount user;
        try {
            user = users.create(normalized, passwordEncoder.encode(password), displayName.trim());
        } catch (DataIntegrityViolationException exception) {
            throw new ApiExceptions.Conflict("Username already exists");
        }
        audit.record(null, user.id(), user.username(), "AUTH_REGISTER", "User", user.id(), "SUCCESS");
        return user;
    }

    /** 校验凭据、建立 Sa-Token 会话并返回登录结果。 */
    public LoginResult login(String username, String password) {
        UserAccount user = users.findByUsername(username.trim().toLowerCase(Locale.ROOT))
                .orElseThrow(() -> new ApiExceptions.BadRequest("Invalid username or password"));
        if (!"ACTIVE".equals(user.status()) || !passwordEncoder.matches(password, user.passwordHash())) {
            audit.record(null, user.id(), user.username(), "AUTH_LOGIN", "User", user.id(), "DENIED");
            throw new ApiExceptions.BadRequest("Invalid username or password");
        }
        StpUtil.login(user.id().toString());
        audit.record(null, user.id(), user.username(), "AUTH_LOGIN", "User", user.id(), "SUCCESS");
        return new LoginResult(StpUtil.getTokenInfo().getTokenValue(), user);
    }

    /** 记录登出事件并销毁当前 Sa-Token 会话。 */
    public void logout(UUID userId) {
        UserAccount user = current(userId);
        audit.record(null, user.id(), user.username(), "AUTH_LOGOUT", "User", user.id(), "SUCCESS");
        StpUtil.logout();
    }

    /** 根据用户 ID 返回账户，不存在时抛出统一资源错误。 */
    public UserAccount current(UUID userId) {
        return users.findById(userId).orElseThrow(() -> new ApiExceptions.NotFound("User not found"));
    }

    /** 登录结果，包含会话令牌和脱敏用户信息。 */
    public record LoginResult(String token, UserAccount user) {
    }
}

