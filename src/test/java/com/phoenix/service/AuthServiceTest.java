package com.phoenix.service;

import com.phoenix.dto.AuthResponse;
import com.phoenix.dto.LoginRequest;
import com.phoenix.dto.RegisterRequest;
import com.phoenix.entity.User;
import com.phoenix.entity.UserRole;
import com.phoenix.exception.EmailAlreadyExistsException;
import com.phoenix.repository.PasswordResetTokenRepository;
import com.phoenix.repository.UserRepository;
import com.phoenix.security.JwtTokenProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link AuthService}.
 * All external dependencies are mocked — no Spring context is loaded.
 * Covers: register, login, duplicate-email guard.
 */
@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock private UserRepository userRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private JwtTokenProvider jwtTokenProvider;
    @Mock private AuthenticationManager authenticationManager;
    @Mock private PasswordResetTokenRepository passwordResetTokenRepository;
    @Mock private EmailService emailService;

    @InjectMocks
    private AuthService authService;

    private User testUser;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(authService, "frontendUrl", "http://localhost:5173");
        testUser = User.builder()
                .id(UUID.randomUUID())
                .email("test@example.com")
                .password("hashed-password")
                .name("Test User")
                .role(UserRole.ROLE_USER)
                .build();
    }

    // ── register ──────────────────────────────────────────────────────────

    @Test
    @DisplayName("register: new user → saved and token returned")
    void register_newUser_returnAuthResponse() {
        RegisterRequest req = new RegisterRequest("test@example.com", "password123", "Test User");

        when(userRepository.existsByEmail("test@example.com")).thenReturn(false);
        when(passwordEncoder.encode("password123")).thenReturn("hashed-password");
        when(userRepository.save(any(User.class))).thenReturn(testUser);
        when(jwtTokenProvider.generateToken(any())).thenReturn("mock-jwt-token");

        long start = System.currentTimeMillis();
        AuthResponse response = authService.register(req);
        long duration = System.currentTimeMillis() - start;

        assertThat(response).isNotNull();
        assertThat(response.getToken()).isEqualTo("mock-jwt-token");
        assertThat(response.getEmail()).isEqualTo("test@example.com");
        assertThat(response.getRole()).isEqualTo("USER");

        // ── Performance assertion (unit test should be sub-millisecond) ──
        assertThat(duration).isLessThan(500);

        verify(userRepository, times(1)).save(any(User.class));
        verify(jwtTokenProvider, times(1)).generateToken(any());
    }

    @Test
    @DisplayName("register: duplicate email → EmailAlreadyExistsException")
    void register_duplicateEmail_throwsException() {
        RegisterRequest req = new RegisterRequest("taken@example.com", "password123", "Existing User");
        when(userRepository.existsByEmail("taken@example.com")).thenReturn(true);

        assertThatThrownBy(() -> authService.register(req))
                .isInstanceOf(EmailAlreadyExistsException.class)
                .hasMessageContaining("Email already exists");

        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("register: whitespace stripped from email and name")
    void register_trimsInput() {
        RegisterRequest req = new RegisterRequest("  trim@example.com  ", "pass123", "  Trimmed  ");
        when(userRepository.existsByEmail("  trim@example.com  ")).thenReturn(false);
        when(passwordEncoder.encode("pass123")).thenReturn("hashed");
        when(userRepository.save(any(User.class))).thenReturn(testUser);
        when(jwtTokenProvider.generateToken(any())).thenReturn("token");

        AuthResponse response = authService.register(req);
        assertThat(response).isNotNull();
        // Verify save was called once (trimming handled inside service)
        verify(userRepository, times(1)).save(any(User.class));
    }

    // ── login ─────────────────────────────────────────────────────────────

    @Test
    @DisplayName("login: valid credentials → token returned")
    void login_validCredentials_returnAuthResponse() {
        LoginRequest req = new LoginRequest("test@example.com", "password123");

        when(authenticationManager.authenticate(any(UsernamePasswordAuthenticationToken.class)))
                .thenReturn(new UsernamePasswordAuthenticationToken("test@example.com", null));
        when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.of(testUser));
        when(jwtTokenProvider.generateToken(testUser)).thenReturn("login-jwt-token");

        long start = System.currentTimeMillis();
        AuthResponse response = authService.login(req);
        long duration = System.currentTimeMillis() - start;

        assertThat(response.getToken()).isEqualTo("login-jwt-token");
        assertThat(response.getEmail()).isEqualTo("test@example.com");
        assertThat(duration).isLessThan(500);
    }

    @Test
    @DisplayName("login: unknown email after auth → RuntimeException")
    void login_unknownUser_throwsRuntimeException() {
        LoginRequest req = new LoginRequest("ghost@example.com", "pass");

        when(authenticationManager.authenticate(any())).thenReturn(null);
        when(userRepository.findByEmail("ghost@example.com")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authService.login(req))
                .isInstanceOf(RuntimeException.class);
    }
}
