package com.contentaiops.platform.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.application.identity.AuthService;
import com.contentaiops.platform.application.port.out.identity.SessionPort;
import com.contentaiops.platform.application.port.out.identity.UserAccountRepository;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.identity.UserAccount;
import com.contentaiops.platform.domain.identity.UserStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private static final RequestMetadata REQUEST = new RequestMetadata("request-1", "trace-1");

    @Mock
    private UserAccountRepository users;

    @Mock
    private AuditService audit;

    @Mock
    private SessionPort sessions;

    @Mock
    private PasswordEncoder passwordEncoder;

    @InjectMocks
    private AuthService authService;

    @Test
    void registersUserWithEncodedPasswordAndReturnsSummaryWithoutHash() {
        when(users.findByUsername("alice")).thenReturn(Optional.empty());
        when(passwordEncoder.encode("password123")).thenReturn("encoded-hash");
        when(users.save(any(UserAccount.class))).thenAnswer(invocation -> {
            UserAccount account = invocation.getArgument(0);
            return new UserAccount(
                    UUID.randomUUID(),
                    account.username(),
                    account.passwordHash(),
                    account.displayName(),
                    account.status(),
                    account.createdAt());
        });
        AuthService service = new AuthService(users, passwordEncoder, sessions, audit, CLOCK);

        var summary = service.register("Alice", "password123", "Alice", REQUEST);

        assertEquals("alice", summary.username());
        assertEquals(UserStatus.ACTIVE, summary.status());
        assertFalse(summary.toString().contains("encoded-hash"));
        verify(audit)
                .recordSuccess(
                        AuditContext.subject(null, summary.id(), "alice", REQUEST),
                        AuditAction.AUTH_REGISTER,
                        "User",
                        summary.id());
    }

    @Test
    void rejectsLoginWhenPasswordDoesNotMatch() {
        UUID userId = UUID.randomUUID();
        UserAccount account = new UserAccount(
                userId, "alice", "stored-hash", "Alice", UserStatus.ACTIVE, java.time.OffsetDateTime.now(CLOCK));
        when(users.findByUsername("alice")).thenReturn(Optional.of(account));
        when(passwordEncoder.matches("wrong", "stored-hash")).thenReturn(false);
        AuthService service = new AuthService(users, passwordEncoder, sessions, audit, CLOCK);

        ApplicationExceptions.BadRequest exception =
                assertThrows(ApplicationExceptions.BadRequest.class, () -> service.login("alice", "wrong", REQUEST));
        assertEquals(ErrorMessages.INVALID_CREDENTIALS, exception.getMessage());
        verify(sessions, never()).login(any());
        verify(audit)
                .recordDenied(
                        AuditContext.subject(null, userId, "alice", REQUEST), AuditAction.AUTH_LOGIN, "User", userId);
    }

    @Test
    void rejectsLoginWhenAccountIsDisabled() {
        UUID userId = UUID.randomUUID();
        UserAccount account = new UserAccount(
                userId, "alice", "stored-hash", "Alice", UserStatus.DISABLED, java.time.OffsetDateTime.now(CLOCK));
        when(users.findByUsername("alice")).thenReturn(Optional.of(account));
        AuthService service = new AuthService(users, passwordEncoder, sessions, audit, CLOCK);

        assertThrows(ApplicationExceptions.BadRequest.class, () -> service.login("alice", "password123", REQUEST));
        verify(sessions, never()).login(any());
    }

    @Test
    void loginCreatesSessionAndReturnsToken() {
        UUID userId = UUID.randomUUID();
        UserAccount account = new UserAccount(
                userId, "alice", "stored-hash", "Alice", UserStatus.ACTIVE, java.time.OffsetDateTime.now(CLOCK));
        when(users.findByUsername("alice")).thenReturn(Optional.of(account));
        when(passwordEncoder.matches("password123", "stored-hash")).thenReturn(true);
        when(sessions.login(userId)).thenReturn("token-123");
        AuthService service = new AuthService(users, passwordEncoder, sessions, audit, CLOCK);

        AuthService.LoginResult result = service.login("alice", "password123", REQUEST);

        assertEquals("token-123", result.token());
        assertEquals("alice", result.user().username());
        verify(audit)
                .recordSuccess(
                        AuditContext.subject(null, userId, "alice", REQUEST), AuditAction.AUTH_LOGIN, "User", userId);
    }

    @Test
    void rejectsPasswordsLongerThanBcryptLimit() {
        AuthService service = new AuthService(users, passwordEncoder, sessions, audit, CLOCK);
        String tooLong = "x".repeat(73);

        ApplicationExceptions.BadRequest registerException = assertThrows(
                ApplicationExceptions.BadRequest.class, () -> service.register("alice", tooLong, "Alice", REQUEST));
        ApplicationExceptions.BadRequest loginException =
                assertThrows(ApplicationExceptions.BadRequest.class, () -> service.login("alice", tooLong, REQUEST));
        assertEquals(ErrorMessages.PASSWORD_TOO_LONG, registerException.getMessage());
        assertEquals(ErrorMessages.PASSWORD_TOO_LONG, loginException.getMessage());
        verify(passwordEncoder, never()).encode(any());
        verify(passwordEncoder, never()).matches(any(), any());
    }

    @Test
    void accountToStringNeverContainsPasswordHash() {
        UserAccount account = new UserAccount(
                UUID.randomUUID(),
                "alice",
                "sensitive-hash",
                "Alice",
                UserStatus.ACTIVE,
                java.time.OffsetDateTime.now(CLOCK));

        assertFalse(account.toString().contains("sensitive-hash"));
    }
}
