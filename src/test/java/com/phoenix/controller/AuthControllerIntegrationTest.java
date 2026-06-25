package com.phoenix.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.phoenix.dto.LoginRequest;
import com.phoenix.dto.RegisterRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Integration tests for {@link AuthController}.
 * Full Spring context with H2 in-memory database (see test/resources/application.properties).
 * Validates: register, login, duplicate-email, validation errors, and measures latency.
 */
@SpringBootTest
@AutoConfigureMockMvc
class AuthControllerIntegrationTest {

    @MockBean
    private JavaMailSender javaMailSender;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private com.phoenix.repository.UserRepository userRepository;

    @BeforeEach
    void setUp() {
        userRepository.deleteAll();
    }

    // ── POST /api/auth/register ───────────────────────────────────────────

    @Test
    @DisplayName("register: valid payload → 201 with token")
    void register_validPayload_returns201WithToken() throws Exception {
        RegisterRequest req = new RegisterRequest("new@example.com", "password123", "New User");

        long start = System.currentTimeMillis();
        MvcResult result = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.data.token").isNotEmpty())
                .andExpect(jsonPath("$.data.email").value("new@example.com"))
                .andReturn();
        long duration = System.currentTimeMillis() - start;

        // Latency SLA: warm register should complete under 3 seconds
        assertThat(duration).as("register latency ms").isLessThan(3000);

        // X-Response-Time header should be present (set by RequestTimingFilter)
        String responseTimeHeader = result.getResponse().getHeader("X-Response-Time");
        assertThat(responseTimeHeader).isNotNull().endsWith("ms");
    }

    @Test
    @DisplayName("register: duplicate email → 409 Conflict")
    void register_duplicateEmail_returns409() throws Exception {
        RegisterRequest first = new RegisterRequest("dup@example.com", "pass123", "First");
        RegisterRequest second = new RegisterRequest("dup@example.com", "pass456", "Second");

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(first)))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(second)))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("register: missing name field → 400 Bad Request")
    void register_missingName_returns400() throws Exception {
        String payload = """
                {"email":"noname@example.com","password":"pass123"}
                """;

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("register: invalid email format → 400 Bad Request")
    void register_invalidEmail_returns400() throws Exception {
        RegisterRequest req = new RegisterRequest("not-an-email", "pass123", "Test");

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("register: password too short → 400 Bad Request")
    void register_shortPassword_returns400() throws Exception {
        RegisterRequest req = new RegisterRequest("short@example.com", "abc", "Short");

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isBadRequest());
    }

    // ── POST /api/auth/login ──────────────────────────────────────────────

    @Test
    @DisplayName("login: valid credentials → 200 with token")
    void login_validCredentials_returns200WithToken() throws Exception {
        // Register first
        RegisterRequest reg = new RegisterRequest("loginuser@example.com", "password123", "Login User");
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(reg)))
                .andExpect(status().isCreated());

        LoginRequest login = new LoginRequest("loginuser@example.com", "password123");

        long start = System.currentTimeMillis();
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(login)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.data.token").isNotEmpty());
        long duration = System.currentTimeMillis() - start;

        assertThat(duration).as("login latency ms").isLessThan(3000);
    }

    @Test
    @DisplayName("login: wrong password → 401 Unauthorized")
    void login_wrongPassword_returns401() throws Exception {
        RegisterRequest reg = new RegisterRequest("wrongpass@example.com", "correct123", "Wrong Pass");
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(reg)))
                .andExpect(status().isCreated());

        LoginRequest login = new LoginRequest("wrongpass@example.com", "wrongpassword");
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(login)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("login: unknown user → 401 Unauthorized")
    void login_unknownUser_returns401() throws Exception {
        LoginRequest login = new LoginRequest("nobody@example.com", "anypass");
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(login)))
                .andExpect(status().isUnauthorized());
    }
}
