package com.contentaiops.platform.application.identity;

import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.application.port.out.identity.SessionPort;
import com.contentaiops.platform.application.port.out.identity.UserAccountRepository;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.identity.UserAccount;
import com.contentaiops.platform.domain.identity.UserSummary;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 实现注册、登录、登出和当前用户查询。 */
@Service
public class AuthService {
    private static final int BCRYPT_MAX_PASSWORD_BYTES = 72;

    private final UserAccountRepository users;
    private final PasswordEncoder passwordEncoder;
    private final SessionPort sessions;
    private final AuditService audit;
    private final Clock clock;

    /** 创建认证服务并注入仓储、密码编码器、会话端口、审计服务和时钟。 */
    public AuthService(
            UserAccountRepository users,
            PasswordEncoder passwordEncoder,
            SessionPort sessions,
            AuditService audit,
            Clock clock) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.sessions = sessions;
        this.audit = audit;
        this.clock = clock;
    }

    /** 创建新账户，用户名归一化并以 BCrypt 保存密码摘要。 */
    @Transactional
    public UserSummary register(String username, String password, String displayName, RequestMetadata request) {
        requireSupportedPassword(password);
        String normalized = username.trim().toLowerCase(Locale.ROOT);
        if (users.findByUsername(normalized).isPresent()) {
            throw new ApplicationExceptions.Conflict(ErrorMessages.USERNAME_ALREADY_EXISTS);
        }
        UserAccount user;
        try {
            user = users.save(UserAccount.create(
                    normalized, passwordEncoder.encode(password), displayName.trim(), OffsetDateTime.now(clock)));
        } catch (DataIntegrityViolationException exception) {
            throw new ApplicationExceptions.Conflict(ErrorMessages.USERNAME_ALREADY_EXISTS);
        }
        audit.recordSuccess(
                AuditContext.subject(null, user.id(), user.username(), request),
                AuditAction.AUTH_REGISTER,
                "User",
                user.id());
        return user.toSummary();
    }

    /** 校验凭据、建立会话并返回登录结果。 */
    public LoginResult login(String username, String password, RequestMetadata request) {
        requireSupportedPassword(password);
        UserAccount user = users.findByUsername(username.trim().toLowerCase(Locale.ROOT))
                .orElseThrow(() -> new ApplicationExceptions.BadRequest(ErrorMessages.INVALID_CREDENTIALS));
        if (!user.isActive() || !passwordEncoder.matches(password, user.passwordHash())) {
            audit.recordDenied(
                    AuditContext.subject(null, user.id(), user.username(), request),
                    AuditAction.AUTH_LOGIN,
                    "User",
                    user.id());
            throw new ApplicationExceptions.BadRequest(ErrorMessages.INVALID_CREDENTIALS);
        }
        String token = sessions.login(user.id());
        audit.recordSuccess(
                AuditContext.subject(null, user.id(), user.username(), request),
                AuditAction.AUTH_LOGIN,
                "User",
                user.id());
        return new LoginResult(token, user.toSummary());
    }

    /** 记录登出事件并销毁当前会话。 */
    public void logout(UUID userId, RequestMetadata request) {
        UserAccount user = current(userId);
        audit.recordSuccess(
                AuditContext.subject(null, user.id(), user.username(), request),
                AuditAction.AUTH_LOGOUT,
                "User",
                user.id());
        sessions.logout();
    }

    /** 根据用户 ID 返回账户，不存在时抛出统一资源错误。 */
    public UserAccount current(UUID userId) {
        return users.findById(userId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound(ErrorMessages.USER_NOT_FOUND));
    }

    /** 在编码或校验密码前检查 BCrypt 的 72 字节上限，避免底层算法抛出不友好的异常。 */
    private void requireSupportedPassword(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_PASSWORD_BYTES) {
            throw new ApplicationExceptions.BadRequest(ErrorMessages.PASSWORD_TOO_LONG);
        }
    }

    /** 登录结果，包含会话令牌和脱敏用户信息。 */
    public record LoginResult(String token, UserSummary user) {}
}
