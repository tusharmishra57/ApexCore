package com.apex.auth;

import com.apex.auth.dto.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(AuthController.class)
class AuthControllerTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private AuthService authService;

    @Test
    @DisplayName("POST /api/auth/login returns token and user payload on success")
    void testLoginSuccess() throws Exception {
        UserDto userDto = new UserDto(1L, "trader1", "trader1@apex.com", "Sarah Chen",
                UserRole.TRADER, new BigDecimal("10000000"), "QUANT", Instant.now(), Instant.now());
        AuthResponse response = new AuthResponse("mock.jwt.token", userDto, "Authentication successful");

        when(authService.authenticate(any(LoginRequest.class))).thenReturn(response);

        LoginRequest request = new LoginRequest("trader1", "Trader@123");

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").value("mock.jwt.token"))
                .andExpect(jsonPath("$.user.username").value("trader1"))
                .andExpect(jsonPath("$.user.role").value("TRADER"));
    }

    @Test
    @DisplayName("POST /api/auth/register returns 201 Created and user payload")
    void testRegisterSuccess() throws Exception {
        UserDto userDto = new UserDto(2L, "alex_quant", "alex@apex.com", "Alex River",
                UserRole.TRADER, new BigDecimal("10000000"), "QUANT", Instant.now(), null);
        AuthResponse response = new AuthResponse("mock.jwt.token", userDto, "Account registered successfully");

        when(authService.register(any(RegisterRequest.class))).thenReturn(response);

        RegisterRequest request = new RegisterRequest(
                "alex_quant",
                "alex@apex.com",
                "Pass@123",
                "Alex River",
                UserRole.TRADER,
                "QUANT",
                new BigDecimal("10000000")
        );

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.token").value("mock.jwt.token"))
                .andExpect(jsonPath("$.user.username").value("alex_quant"));
    }

    @Test
    @DisplayName("GET /api/auth/me returns current user profile with valid Bearer token")
    void testGetMeSuccess() throws Exception {
        UserDto userDto = new UserDto(1L, "trader1", "trader1@apex.com", "Sarah Chen",
                UserRole.TRADER, new BigDecimal("10000000"), "QUANT", Instant.now(), Instant.now());

        when(authService.getUserFromToken(eq("valid-token"))).thenReturn(Optional.of(userDto));

        mockMvc.perform(get("/api/auth/me")
                        .header("Authorization", "Bearer valid-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("trader1"))
                .andExpect(jsonPath("$.fullName").value("Sarah Chen"));
    }

    @Test
    @DisplayName("GET /api/auth/me returns 401 when Authorization header is missing")
    void testGetMeUnauthorized() throws Exception {
        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("GET /api/auth/demo-accounts returns list of demo profiles")
    void testGetDemoAccounts() throws Exception {
        when(authService.getDemoAccounts()).thenReturn(List.of(
                new DemoAccountDto("trader1", "Trader@123", "Sarah Chen", UserRole.TRADER, "QUANT", "Trader", "$10M", "Desc")
        ));

        mockMvc.perform(get("/api/auth/demo-accounts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].username").value("trader1"));
    }
}
