package com.contentaiops.platform.identity;

import java.util.UUID;
import com.contentaiops.platform.common.api.ApiResponse;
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
/** 提供注册、登录、登出和当前用户接口。 */
public class AuthController {
    private final AuthService authService;
    private final CurrentUser currentUser;

    /** 创建认证控制器。 */
    public AuthController(AuthService authService, CurrentUser currentUser) {
        this.authService = authService;
        this.currentUser = currentUser;
    }

    /** 注册账户并返回公开用户信息，不返回密码摘要。 */
    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<UserResponse> register(@Valid @RequestBody RegisterRequest request) {
        return ApiResponse.success(UserResponse.from(
                authService.register(request.username(), request.password(), request.displayName())));
    }

    /** 校验用户名和密码，返回 Sa-Token 会话令牌。 */
    @PostMapping("/login")
    public ApiResponse<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        AuthService.LoginResult result = authService.login(request.username(), request.password());
        return ApiResponse.success(new LoginResponse(result.token(), UserResponse.from(result.user())));
    }

    /** 退出当前登录会话并记录审计事件。 */
    @PostMapping("/logout")
    public ApiResponse<Void> logout() {
        authService.logout(currentUser.requireId());
        return ApiResponse.success(null);
    }

    /** 返回当前登录用户的公开信息。 */
    @GetMapping("/me")
    public ApiResponse<UserResponse> me() {
        return ApiResponse.success(UserResponse.from(authService.current(currentUser.requireId())));
    }

    /** 注册请求参数。 */
    public record RegisterRequest(@NotBlank @Size(min = 3, max = 160) String username,
            @NotBlank @Size(min = 8, max = 128) String password,
            @NotBlank @Size(min = 1, max = 160) String displayName) {
    }

    /** 登录请求参数。 */
    public record LoginRequest(@NotBlank String username, @NotBlank String password) {
    }

    /** 登录响应，包含会话令牌和用户信息。 */
    public record LoginResponse(String token, UserResponse user) {
    }

    /** 可安全返回给前端的用户信息。 */
    public record UserResponse(UUID id, String username, String displayName, String status) {
        /** 从内部用户对象构造公开响应，避免泄露密码摘要。 */
        static UserResponse from(UserAccount user) {
            return new UserResponse(user.id(), user.username(), user.displayName(), user.status());
        }
    }
}

