package com.apex.auth;

import com.apex.auth.dto.AuthResponse;
import com.apex.auth.dto.LoginRequest;
import com.apex.auth.dto.RegisterRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.math.BigDecimal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthServiceTests {

    @Mock
    private UserRepository userRepository;

    private TokenService tokenService;
    private AuthService authService;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    @BeforeEach
    void setUp() {
        tokenService = new TokenService("SecretKeyForApexCoreTestingMustBeLongEnough2026", 3600, new ObjectMapper());
        authService = new AuthService(userRepository, tokenService);
    }

    @Test
    @DisplayName("Successful login with username returns token and user profile")
    void testSuccessfulLogin() {
        User user = new User("trader1", "trader1@apex.com", passwordEncoder.encode("Password123!"),
                "Sarah Chen", UserRole.TRADER, new BigDecimal("10000000"), "QUANT");
        user.setId(101L);

        when(userRepository.findByUsernameIgnoreCase("trader1")).thenReturn(Optional.of(user));

        LoginRequest req = new LoginRequest("trader1", "Password123!");
        AuthResponse res = authService.authenticate(req);

        assertNotNull(res);
        assertNotNull(res.token());
        assertEquals("trader1", res.user().username());
        assertEquals(UserRole.TRADER, res.user().role());

        TokenService.TokenClaims claims = tokenService.validateAndParseToken(res.token());
        assertNotNull(claims);
        assertEquals(101L, claims.userId());
        assertEquals("trader1", claims.username());
    }

    @Test
    @DisplayName("Login with invalid password fails")
    void testLoginInvalidPassword() {
        User user = new User("trader1", "trader1@apex.com", passwordEncoder.encode("Password123!"),
                "Sarah Chen", UserRole.TRADER, new BigDecimal("10000000"), "QUANT");
        user.setId(101L);

        when(userRepository.findByUsernameIgnoreCase("trader1")).thenReturn(Optional.of(user));

        LoginRequest req = new LoginRequest("trader1", "WrongPassword");
        assertThrows(IllegalArgumentException.class, () -> authService.authenticate(req));
    }

    @Test
    @DisplayName("Login with non-existent user fails")
    void testLoginUnknownUser() {
        when(userRepository.findByUsernameIgnoreCase("unknown")).thenReturn(Optional.empty());
        when(userRepository.findByEmailIgnoreCase("unknown")).thenReturn(Optional.empty());

        LoginRequest req = new LoginRequest("unknown", "Password123!");
        assertThrows(IllegalArgumentException.class, () -> authService.authenticate(req));
    }

    @Test
    @DisplayName("Register new user succeeds")
    void testRegisterNewUser() {
        when(userRepository.existsByUsernameIgnoreCase("newtrader")).thenReturn(false);
        when(userRepository.existsByEmailIgnoreCase("newtrader@apex.com")).thenReturn(false);

        User saved = new User("newtrader", "newtrader@apex.com", "hash", "Alex River",
                UserRole.TRADER, new BigDecimal("10000000"), "QUANT");
        saved.setId(202L);

        when(userRepository.save(any(User.class))).thenReturn(saved);

        RegisterRequest req = new RegisterRequest("newtrader", "newtrader@apex.com", "SecretPass123",
                "Alex River", UserRole.TRADER, "QUANT", new BigDecimal("10000000"));

        AuthResponse res = authService.register(req);

        assertNotNull(res);
        assertNotNull(res.token());
        assertEquals("newtrader", res.user().username());
    }

    @Test
    @DisplayName("Register with duplicate username fails")
    void testRegisterDuplicateUsername() {
        when(userRepository.existsByUsernameIgnoreCase("trader1")).thenReturn(true);

        RegisterRequest req = new RegisterRequest("trader1", "trader1@apex.com", "SecretPass123",
                "Sarah Chen", UserRole.TRADER, "QUANT", new BigDecimal("10000000"));

        assertThrows(IllegalArgumentException.class, () -> authService.register(req));
    }

    @Test
    @DisplayName("TokenService validates tampered token as null")
    void testTamperedToken() {
        User user = new User("trader1", "trader1@apex.com", "hash", "Sarah Chen",
                UserRole.TRADER, new BigDecimal("10000000"), "QUANT");
        user.setId(101L);

        String token = tokenService.generateToken(user);
        String tampered = token.substring(0, token.length() - 5) + "abcde";

        TokenService.TokenClaims claims = tokenService.validateAndParseToken(tampered);
        assertNull(claims);
    }
}
