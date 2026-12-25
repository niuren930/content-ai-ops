package com.contentaiops.platform.interfaces.rest.identity;

import com.contentaiops.platform.application.identity.AuthService;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.domain.identity.UserSummary;
import com.contentaiops.platform.interfaces.rest.common.ApiResponse;
import com.contentaiops.platform.interfaces.rest.common.RequestMetadataFactory;
import com.contentaiops.platform.interfaces.rest.identity.dto.LoginRequest;
import com.contentaiops.platform.interfaces.rest.identity.dto.LoginResponse;
import com.contentaiops.platform.interfaces.rest.identity.dto.RegisterRequest;
import com.contentaiops.platform.interfaces.rest.identity.dto.UserResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
/** 认证 HTTP 适配器，只负责协议转换。 */
public class AuthController {
    private final AuthService authService;
    private final CurrentUser currentUser;

    public AuthController(AuthService authService, CurrentUser currentUser) {
        this.authService = authService;
        this.currentUser = currentUser;
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<UserResponse> register(@Valid @RequestBody RegisterRequest request) {
        return ApiResponse.success(UserResponse.from(authService.register(
                request.username(), request.password(), request.displayName(), RequestMetadataFactory.current())));
    }

    @PostMapping("/login")
    public ApiResponse<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        AuthService.LoginResult result =
                authService.login(request.username(), request.password(), RequestMetadataFactory.current());
        return ApiResponse.success(new LoginResponse(result.token(), UserResponse.from(result.user())));
    }

    @PostMapping("/logout")
    public ApiResponse<Void> logout() {
        authService.logout(currentUser.requireId(), RequestMetadataFactory.current());
        return ApiResponse.success(null);
    }

    @GetMapping("/me")
    public ApiResponse<UserResponse> me() {
        UserSummary user = authService.current(currentUser.requireId()).toSummary();
        return ApiResponse.success(UserResponse.from(user));
    }
}
