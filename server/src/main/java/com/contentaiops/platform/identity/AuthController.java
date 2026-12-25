package com.contentaiops.platform.identity;

import java.util.UUID;
import com.contentaiops.platform.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    private final AuthService authService;
    private final CurrentUser currentUser;

    public AuthController(AuthService authService, CurrentUser currentUser) {
        this.authService = authService;
        this.currentUser = currentUser;
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public UserResponse register(@Valid @RequestBody RegisterRequest request) {
        return UserResponse.from(authService.register(request.username(), request.password(), request.displayName()));
    }

    @PostMapping("/login")
    public LoginResponse login(@Valid @RequestBody LoginRequest request) {
        AuthService.LoginResult result = authService.login(request.username(), request.password());
        return new LoginResponse(result.token(), UserResponse.from(result.user()));
    }

    @PostMapping("/logout")
    public void logout() {
        authService.logout(currentUser.requireId());
    }

    @GetMapping("/me")
    public UserResponse me() {
        return UserResponse.from(authService.current(currentUser.requireId()));
    }

    public record RegisterRequest(@NotBlank @Size(min = 3, max = 160) String username,
            @NotBlank @Size(min = 8, max = 128) String password,
            @NotBlank @Size(min = 1, max = 160) String displayName) {
    }

    public record LoginRequest(@NotBlank String username, @NotBlank String password) {
    }

    public record LoginResponse(String token, UserResponse user) {
    }

    public record UserResponse(UUID id, String username, String displayName, String status) {
        static UserResponse from(UserAccount user) {
            return new UserResponse(user.id(), user.username(), user.displayName(), user.status());
        }
    }
}

