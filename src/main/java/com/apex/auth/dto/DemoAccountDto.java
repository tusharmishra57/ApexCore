package com.apex.auth.dto;

import com.apex.auth.UserRole;

/**
 * Institutional demo preset metadata for testing and quick-login.
 */
public record DemoAccountDto(
        String username,
        String password,
        String fullName,
        UserRole role,
        String desk,
        String title,
        String buyingPowerFormatted,
        String description
) {}
