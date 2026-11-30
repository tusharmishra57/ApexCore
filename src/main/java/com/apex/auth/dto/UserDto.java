package com.apex.auth.dto;

import com.apex.auth.User;
import com.apex.auth.UserRole;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Public profile DTO for authenticated user. Does not expose password hashes.
 */
public record UserDto(
        Long id,
        String username,
        String email,
        String fullName,
        UserRole role,
        BigDecimal buyingPower,
        String desk,
        Instant createdAt,
        Instant lastLoginAt
) {
    public static UserDto fromEntity(User user) {
        if (user == null) {
            return null;
        }
        return new UserDto(
                user.getId(),
                user.getUsername(),
                user.getEmail(),
                user.getFullName(),
                user.getRole(),
                user.getBuyingPower(),
                user.getDesk(),
                user.getCreatedAt(),
                user.getLastLoginAt()
        );
    }
}
