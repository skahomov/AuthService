package edu.pd.authservice.service;

import edu.pd.authservice.audit.LoginSucceeded;
import edu.pd.authservice.entity.AppUser;
import edu.pd.authservice.repository.UserRepository;
import edu.pd.authservice.repository.OtpCodeRepository;
import edu.pd.authservice.entity.OtpCode;
import java.time.*;
import edu.pd.contract.dto.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@Service
@Transactional(readOnly = true)
public class AuthService {
    private final UserRepository users;
    private final PasswordEncoder passwords;
    private final TokenService tokens;

    private final OtpCodeRepository codes;
    private final ApplicationEventPublisher events;
    public AuthService(UserRepository users, PasswordEncoder passwords, TokenService tokens,
                       OtpCodeRepository codes, ApplicationEventPublisher events) {
        this.users = users;
        this.passwords = passwords;
        this.tokens = tokens;
        this.codes = codes;
        this.events = events;
    }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public LoginChallenge login(LoginRequest request) {
        AppUser user = users.findForUpdateByUsername(request.username()).filter(AppUser::isEnabled)
                .orElseThrow(() -> unauthorized("Неверный логин или пароль"));
        if (!passwords.matches(request.password(), user.getPasswordHash())) {
            user.recordFailedLogin();
            throw unauthorized("Неверный логин или пароль");
        }
        user.resetFailedLogins();
        OtpCode code = codes.save(new OtpCode(user, passwords.encode("111111"),
                LocalDateTime.now(Clock.systemUTC()).plusMinutes(5)));
        return new LoginChallenge(user.getId(), code.getId());
    }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public VerifiedLogin verifyOtp(UUID userId, UUID codeId, String otp) {
        OtpCode code = codes.findForUpdate(codeId).orElseThrow(() -> unauthorized("Неверный OTP-код"));
        if (!code.getUser().getId().equals(userId) || code.isUsed()
                || !LocalDateTime.now(Clock.systemUTC()).isBefore(code.getExpiresAt()))
            throw unauthorized("OTP-код недействителен или истёк");
        AppUser user = enabledUser(userId);
        code.recordAttempt();
        if (otp == null || !passwords.matches(otp, code.getCodeHash())) throw unauthorized("Неверный OTP-код");
        var result = new VerifiedLogin(new UserProfileResponse(user.getId(), user.getUsername(),
                user.getFirstName(), user.getLastName(), user.getPhone(), user.getRole().getName()), tokens.issue(user));
        code.markUsed();
        events.publishEvent(new LoginSucceeded(UUID.randomUUID(), userId, Instant.now()));
        return result;
    }

    public record LoginChallenge(UUID userId, UUID codeId) {}

    public VerifyTokenResponse verifyToken(String token) {
        try {
            var jwt = tokens.decode(token);
            String id = jwt.getClaimAsString("user_id");
            AppUser user = enabledUser(UUID.fromString(id == null ? jwt.getSubject() : id));
            return new VerifyTokenResponse(user.getId(), user.getRole().getName());
        } catch (JwtException | IllegalArgumentException exception) {
            throw unauthorized("Недействительный JWT-токен");
        }
    }

    public PermissionCheckResponse checkPermission(PermissionCheckRequest request) {
        boolean allowed = users.findById(request.userId()).filter(AppUser::isEnabled)
                .map(user -> user.getRole().getName() == UserRole.ADMIN
                        || user.getRole().getPermissions().stream().anyMatch(p -> p.getName().equals(request.permission())))
                .orElse(false);
        return new PermissionCheckResponse(allowed);
    }

    private AppUser enabledUser(UUID id) {
        return users.findById(id).filter(AppUser::isEnabled)
                .orElseThrow(() -> unauthorized("Пользователь не найден или заблокирован"));
    }

    private ResponseStatusException unauthorized(String reason) {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, reason);
    }

    public record VerifiedLogin(UserProfileResponse profile, String token) {
    }
}
