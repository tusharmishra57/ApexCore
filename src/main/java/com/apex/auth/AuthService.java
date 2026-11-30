package com.apex.auth;

import com.apex.auth.dto.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Institutional Authentication & User Management Service.
 */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final UserRepository userRepository;
    private final TokenService tokenService;
    private final PasswordEncoder passwordEncoder;

    public AuthService(UserRepository userRepository, TokenService tokenService) {
        this.userRepository = userRepository;
        this.tokenService = tokenService;
        this.passwordEncoder = new BCryptPasswordEncoder();
    }

    /**
     * Authenticates an institutional user by username or email.
     */
    @Transactional
    public AuthResponse authenticate(LoginRequest request) {
        String identifier = request.usernameOrEmail().trim();

        User user = userRepository.findByUsernameIgnoreCase(identifier)
                .or(() -> userRepository.findByEmailIgnoreCase(identifier))
                .orElseThrow(() -> new IllegalArgumentException("Invalid credentials. Account not found."));

        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            log.warn("Failed authentication attempt for user '{}'", identifier);
            throw new IllegalArgumentException("Invalid credentials. Incorrect password.");
        }

        user.setLastLoginAt(Instant.now());
        userRepository.save(user);

        String token = tokenService.generateToken(user);
        log.info("User authenticated successfully: {} (Role: {})", user.getUsername(), user.getRole());

        return new AuthResponse(token, UserDto.fromEntity(user), "Authentication successful");
    }

    /**
     * Registers a new institutional trader or operator account.
     */
    @Transactional
    public AuthResponse register(RegisterRequest request) {
        String username = request.username().trim();
        String email = request.email().trim().toLowerCase();

        if (userRepository.existsByUsernameIgnoreCase(username)) {
            throw new IllegalArgumentException("Username '" + username + "' is already registered.");
        }
        if (userRepository.existsByEmailIgnoreCase(email)) {
            throw new IllegalArgumentException("Email address '" + email + "' is already registered.");
        }

        UserRole role = request.role() != null ? request.role() : UserRole.TRADER;
        BigDecimal buyingPower = request.initialBuyingPower() != null
                ? request.initialBuyingPower()
                : (role == UserRole.RISK_OFFICER ? BigDecimal.ZERO : new BigDecimal("10000000.0000"));
        String desk = (request.desk() != null && !request.desk().isBlank())
                ? request.desk().trim().toUpperCase()
                : "EQUITIES_QUANT";

        String encodedPassword = passwordEncoder.encode(request.password());

        User user = new User(
                username,
                email,
                encodedPassword,
                request.fullName().trim(),
                role,
                buyingPower,
                desk
        );
        user.setLastLoginAt(Instant.now());

        User savedUser = userRepository.save(user);
        String token = tokenService.generateToken(savedUser);

        log.info("New institutional user registered: {} (Role: {})", savedUser.getUsername(), savedUser.getRole());
        return new AuthResponse(token, UserDto.fromEntity(savedUser), "Account registered successfully");
    }

    /**
     * Resolves the user associated with a Bearer token.
     */
    public Optional<UserDto> getUserFromToken(String token) {
        TokenService.TokenClaims claims = tokenService.validateAndParseToken(token);
        if (claims == null) {
            return Optional.empty();
        }

        return userRepository.findById(claims.userId())
                .map(UserDto::fromEntity);
    }

    /**
     * Institutional preset demo accounts for immediate access.
     */
    public List<DemoAccountDto> getDemoAccounts() {
        return List.of(
                new DemoAccountDto(
                        "trader1",
                        "Trader@123",
                        "Sarah Chen",
                        UserRole.TRADER,
                        "HIGH_FREQ_EQUITIES",
                        "Senior Quant Trader",
                        "$10,000,000.00",
                        "Execution authority for market and limit orders across all active tickers."
                ),
                new DemoAccountDto(
                        "risk_officer",
                        "Risk@123",
                        "Marcus Vance",
                        UserRole.RISK_OFFICER,
                        "RISK_OVERSIGHT",
                        "Chief Risk Officer",
                        "$0.00 (Oversight)",
                        "Authorized to trip/resume circuit breakers, trigger emergency kill switch, and audit ledger."
                ),
                new DemoAccountDto(
                        "admin",
                        "Admin@123",
                        "Elena Rostova",
                        UserRole.ADMIN,
                        "EXECUTIVE_DESK",
                        "Desk Supervisor",
                        "$25,000,000.00",
                        "Unrestricted supervisory privileges across trading, risk guardrails, and system ledger."
                )
        );
    }

    /**
     * Seeds initial demo users upon application startup if they don't exist yet.
     */
    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void seedInitialDemoUsers() {
        try {
            seedUserIfMissing(
                    "trader1",
                    "sarah.chen@apex.institutional",
                    "Trader@123",
                    "Sarah Chen",
                    UserRole.TRADER,
                    new BigDecimal("10000000.0000"),
                    "HIGH_FREQ_EQUITIES"
            );

            seedUserIfMissing(
                    "risk_officer",
                    "marcus.vance@apex.institutional",
                    "Risk@123",
                    "Marcus Vance",
                    UserRole.RISK_OFFICER,
                    BigDecimal.ZERO,
                    "RISK_OVERSIGHT"
            );

            seedUserIfMissing(
                    "admin",
                    "admin@apexcore.io",
                    "Admin@123",
                    "Elena Rostova",
                    UserRole.ADMIN,
                    new BigDecimal("25000000.0000"),
                    "EXECUTIVE_DESK"
            );
        } catch (Exception e) {
            log.warn("Notice during user seed initialization: {}", e.getMessage());
        }
    }

    private void seedUserIfMissing(String username, String email, String rawPassword, String fullName,
                                   UserRole role, BigDecimal buyingPower, String desk) {
        if (!userRepository.existsByUsernameIgnoreCase(username)) {
            User user = new User(
                    username,
                    email,
                    passwordEncoder.encode(rawPassword),
                    fullName,
                    role,
                    buyingPower,
                    desk
            );
            userRepository.save(user);
            log.info("Seeded initial institutional user: {} ({})", username, role);
        }
    }
}
