package com.contentaiops.platform.identity;

import java.util.UUID;
import cn.dev33.satoken.stp.StpUtil;
import com.contentaiops.platform.audit.AuditService;
import com.contentaiops.platform.common.ApiExceptions;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {
    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final AuditService audit;

    public AuthService(UserRepository users, PasswordEncoder passwordEncoder, AuditService audit) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.audit = audit;
    }

    @Transactional
    public UserAccount register(String username, String password, String displayName) {
        String normalized = username.trim().toLowerCase();
        if (users.findByUsername(normalized).isPresent()) {
            throw new ApiExceptions.Conflict("Username already exists");
        }
        UserAccount user = users.create(normalized, passwordEncoder.encode(password), displayName.trim());
        audit.record(null, user.id(), user.username(), "AUTH_REGISTER", "User", user.id(), "SUCCESS");
        return user;
    }

    public LoginResult login(String username, String password) {
        UserAccount user = users.findByUsername(username.trim().toLowerCase())
                .orElseThrow(() -> new ApiExceptions.BadRequest("Invalid username or password"));
        if (!"ACTIVE".equals(user.status()) || !passwordEncoder.matches(password, user.passwordHash())) {
            audit.record(null, user.id(), user.username(), "AUTH_LOGIN", "User", user.id(), "DENIED");
            throw new ApiExceptions.BadRequest("Invalid username or password");
        }
        StpUtil.login(user.id().toString());
        audit.record(null, user.id(), user.username(), "AUTH_LOGIN", "User", user.id(), "SUCCESS");
        return new LoginResult(StpUtil.getTokenInfo().getTokenValue(), user);
    }

    public void logout(UUID userId) {
        UserAccount user = current(userId);
        audit.record(null, user.id(), user.username(), "AUTH_LOGOUT", "User", user.id(), "SUCCESS");
        StpUtil.logout();
    }

    public UserAccount current(UUID userId) {
        return users.findById(userId).orElseThrow(() -> new ApiExceptions.NotFound("User not found"));
    }

    public record LoginResult(String token, UserAccount user) {
    }
}

