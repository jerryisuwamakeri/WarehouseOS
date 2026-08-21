package com.warehouse.grain.security.service;

import com.warehouse.grain.common.exception.BusinessRuleException;
import com.warehouse.grain.security.domain.Role;
import com.warehouse.grain.security.domain.User;
import com.warehouse.grain.security.domain.UserRepository;
import com.warehouse.grain.security.web.AuthDtos.ChangePasswordRequest;
import com.warehouse.grain.security.web.AuthDtos.LoginRequest;
import com.warehouse.grain.security.web.AuthDtos.RefreshRequest;
import com.warehouse.grain.security.web.AuthDtos.TokenResponse;
import com.warehouse.grain.security.web.AuthDtos.UserProfile;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class AuthService {

    private final AuthenticationManager authenticationManager;
    private final AppUserDetailsService userDetailsService;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    @Transactional(readOnly = true)
    public TokenResponse login(LoginRequest request) {
        Authentication authentication;
        try {
            authentication = authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(request.username(), request.password()));
        } catch (AuthenticationException ex) {
            // Deliberately uniform: never reveal whether the username exists.
            log.info("Failed login attempt for username '{}'", request.username());
            throw new BadCredentialsException("Invalid username or password");
        }

        AppUserPrincipal principal = (AppUserPrincipal) authentication.getPrincipal();
        return issueTokens(principal);
    }

    @Transactional(readOnly = true)
    public TokenResponse refresh(RefreshRequest request) {
        String username = jwtService.resolveRefreshSubject(request.refreshToken())
                .orElseThrow(() -> new BadCredentialsException("Refresh token is invalid or expired"));

        AppUserPrincipal principal = (AppUserPrincipal) userDetailsService.loadUserByUsername(username);
        if (!principal.isEnabled()) {
            throw new DisabledException("Account is disabled");
        }
        return issueTokens(principal);
    }

    @Transactional(readOnly = true)
    public UserProfile profileOf(AppUserPrincipal principal) {
        return toProfile(principal);
    }

    @Transactional
    public void changePassword(String username, ChangePasswordRequest request) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new BadCredentialsException("Unknown user"));

        if (!passwordEncoder.matches(request.currentPassword(), user.getPasswordHash())) {
            throw new BadCredentialsException("Current password is incorrect");
        }
        if (passwordEncoder.matches(request.newPassword(), user.getPasswordHash())) {
            throw new BusinessRuleException("New password must differ from the current password");
        }

        user.setPasswordHash(passwordEncoder.encode(request.newPassword()));
        userRepository.save(user);
        log.info("Password changed for user '{}'", username);
    }

    private TokenResponse issueTokens(AppUserPrincipal principal) {
        return new TokenResponse(
                jwtService.issueAccessToken(principal),
                jwtService.issueRefreshToken(principal),
                "Bearer",
                jwtService.accessTokenTtl().toSeconds(),
                toProfile(principal));
    }

    private UserProfile toProfile(AppUserPrincipal principal) {
        return new UserProfile(
                principal.getUserId(),
                principal.getUsername(),
                principal.getFullName(),
                principal.getRoles().stream().map(Role::name).collect(Collectors.toSet()));
    }
}
