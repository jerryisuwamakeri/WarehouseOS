package com.warehouse.grain.security.web;

import com.warehouse.grain.security.service.AppUserPrincipal;
import com.warehouse.grain.security.service.AuthService;
import com.warehouse.grain.security.web.AuthDtos.ChangePasswordRequest;
import com.warehouse.grain.security.web.AuthDtos.LoginRequest;
import com.warehouse.grain.security.web.AuthDtos.RefreshRequest;
import com.warehouse.grain.security.web.AuthDtos.TokenResponse;
import com.warehouse.grain.security.web.AuthDtos.UserProfile;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.GetMapping;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
@Tag(name = "Authentication", description = "Login, token refresh, and account self-service")
public class AuthController {

    private final AuthService authService;

    @PostMapping("/login")
    @Operation(summary = "Exchange credentials for an access and refresh token pair",
            security = @SecurityRequirement(name = ""))
    public TokenResponse login(@Valid @RequestBody LoginRequest request) {
        return authService.login(request);
    }

    @PostMapping("/refresh")
    @Operation(summary = "Exchange a refresh token for a new token pair",
            security = @SecurityRequirement(name = ""))
    public TokenResponse refresh(@Valid @RequestBody RefreshRequest request) {
        return authService.refresh(request);
    }

    @GetMapping("/me")
    @Operation(summary = "Return the profile of the authenticated user")
    public UserProfile me(@AuthenticationPrincipal AppUserPrincipal principal) {
        return authService.profileOf(principal);
    }

    @PostMapping("/change-password")
    @Operation(summary = "Change the password of the authenticated user")
    public ResponseEntity<Void> changePassword(@AuthenticationPrincipal AppUserPrincipal principal,
                                               @Valid @RequestBody ChangePasswordRequest request) {
        authService.changePassword(principal.getUsername(), request);
        return ResponseEntity.noContent().build();
    }
}
