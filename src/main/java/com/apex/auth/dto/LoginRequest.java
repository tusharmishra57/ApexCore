package com.apex.auth.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * Institutional sign-in request. Supports username or email.
 */
public record LoginRequest(
        @NotBlank(message = "Username or institutional email is required")
        String usernameOrEmail,

        @NotBlank(message = "Password is required")
        String password
) {}
