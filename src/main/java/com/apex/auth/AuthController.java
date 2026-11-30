package com.apex.auth;

import com.apex.auth.dto.*;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * REST API for Institutional User Authentication and Session Management.
 *
 * <h3>Endpoints</h3>
 * <pre>
 *   POST   /api/auth/login           Authenticate via username/email & password
 *   POST   /api/auth/register        Register new trader or operator account
 *   GET    /api/auth/me              Retrieve active user profile via Bearer token
 *   GET    /api/auth/demo-accounts   List institutional demo accounts for quick testing
 *   POST   /api/auth/logout          Invalidate client session
 * </pre>
 */
@RestController
@RequestMapping("/api/auth")
@CrossOrigin(origins = "*")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    /**
     * Authenticate an institutional trader or operator.
     */
    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest request) {
        AuthResponse response = authService.authenticate(request);
        return ResponseEntity.ok(response);
    }

    /**
     * Register a new trader account.
     */
    @PostMapping("/register")
    public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest request) {
        AuthResponse response = authService.register(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    /**
     * Retrieve the currently authenticated user's profile from the Authorization header.
     */
    @GetMapping("/me")
    public ResponseEntity<?> getCurrentUser(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader) {
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "Missing or invalid Authorization header"));
        }

        String token = authHeader.substring(7).trim();
        return authService.getUserFromToken(token)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body((UserDto) null));
    }

    /**
     * Return pre-configured institutional demo accounts for 1-click testing.
     */
    @GetMapping("/demo-accounts")
    public ResponseEntity<List<DemoAccountDto>> getDemoAccounts() {
        return ResponseEntity.ok(authService.getDemoAccounts());
    }

    /**
     * Client session logout.
     */
    @PostMapping("/logout")
    public ResponseEntity<Map<String, String>> logout() {
        return ResponseEntity.ok(Map.of("message", "Logged out successfully"));
    }
}
