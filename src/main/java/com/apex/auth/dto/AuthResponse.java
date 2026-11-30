package com.apex.auth.dto;

/**
 * Authentication response containing bearer token and user profile.
 */
public record AuthResponse(
        String token,
        UserDto user,
        String message
) {}
