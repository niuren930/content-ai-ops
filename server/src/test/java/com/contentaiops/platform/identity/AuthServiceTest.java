package com.contentaiops.platform.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.OffsetDateTime;
import java.util.UUID;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.identity.AuthService;
import com.contentaiops.platform.application.port.out.identity.UserAccountRepository;
import com.contentaiops.platform.domain.identity.UserAccount;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {
    @Mock
    private UserAccountRepository users;

    @Mock
    private AuditService audit;

    @Mock
    private PasswordEncoder passwordEncoder;

    @InjectMocks
    private AuthService authService;

    @Test
    void registersUserWithEncodedPassword() {
        UUID id = UUID.randomUUID();
        when(users.findByUsername("alice")).thenReturn(java.util.Optional.empty());
        when(passwordEncoder.encode("password123")).thenReturn(new BCryptPasswordEncoder().encode("password123"));
        when(users.create(org.mockito.ArgumentMatchers.eq("alice"), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.eq("Alice")))
                .thenAnswer(invocation -> new UserAccount(id, "alice", invocation.getArgument(1), "Alice", "ACTIVE", OffsetDateTime.now()));

        UserAccount user = authService.register("Alice", "password123", "Alice");

        assertEquals("alice", user.username());
        assertEquals(true, new BCryptPasswordEncoder().matches("password123", user.passwordHash()));
        verify(audit).record(null, id, "alice", "AUTH_REGISTER", "User", id, "SUCCESS");
    }
}

