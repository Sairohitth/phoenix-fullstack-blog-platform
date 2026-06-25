package com.phoenix.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.phoenix.dto.LoginRequest;
import com.phoenix.dto.PostRequest;
import com.phoenix.dto.RegisterRequest;
import com.phoenix.repository.PostRepository;
import com.phoenix.repository.UserRepository;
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

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Integration tests for {@link PostController}.
 * Full Spring context + H2 in-memory DB.
 * Covers: create, read, paginated list, search, delete, authentication guards.
 * Each test records wall-clock latency to validate performance SLAs.
 */
@SpringBootTest
@AutoConfigureMockMvc
class PostControllerIntegrationTest {

    @MockBean
    private JavaMailSender javaMailSender;

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private PostRepository postRepository;
    @Autowired private UserRepository userRepository;

    private String authToken;
    private static final String USER_EMAIL = "postuser@example.com";
    private static final String USER_PASS  = "password123";

    @BeforeEach
    void setUp() throws Exception {
        postRepository.deleteAll();
        userRepository.deleteAll();
        authToken = registerAndLogin(USER_EMAIL, USER_PASS, "Post User");
    }

    // ── GET /api/posts ────────────────────────────────────────────────────

    @Test
    @DisplayName("GET /api/posts: empty DB → 200 with empty content list")
    void getPosts_emptyDB_returns200EmptyList() throws Exception {
        long start = System.currentTimeMillis();
        mockMvc.perform(get("/api/posts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.data.content").isArray());
        long duration = System.currentTimeMillis() - start;
        assertThat(duration).as("GET /api/posts latency ms").isLessThan(2000);
    }

    @Test
    @DisplayName("GET /api/posts: returns published posts with pagination metadata")
    void getPosts_withPosts_returnsPaginatedResults() throws Exception {
        createPost("Post One", "Content 1");
        createPost("Post Two", "Content 2");
        createPost("Post Three", "Content 3");

        long start = System.currentTimeMillis();
        MvcResult result = mockMvc.perform(get("/api/posts")
                        .param("page", "0")
                        .param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content").isArray())
                .andExpect(jsonPath("$.data.totalElements").value(3))
                .andExpect(jsonPath("$.data.totalPages").value(2))
                .andReturn();
        long duration = System.currentTimeMillis() - start;

        assertThat(duration).as("paginated GET /api/posts latency ms").isLessThan(2000);

        // Validate X-Response-Time header from RequestTimingFilter
        String rtHeader = result.getResponse().getHeader("X-Response-Time");
        assertThat(rtHeader).isNotNull().endsWith("ms");
    }

    // ── POST /api/posts ───────────────────────────────────────────────────

    @Test
    @DisplayName("POST /api/posts: authenticated user → 201 with created post")
    void createPost_authenticated_returns201() throws Exception {
        PostRequest req = new PostRequest("My Test Post", "Body content here", false, 0,
                List.of("java", "spring"), false, null, null, null, 0);

        long start = System.currentTimeMillis();
        mockMvc.perform(post("/api/posts")
                        .header("Authorization", "Bearer " + authToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.title").value("My Test Post"))
                .andExpect(jsonPath("$.data.status").value("PUBLISHED"));
        long duration = System.currentTimeMillis() - start;

        assertThat(duration).as("POST /api/posts latency ms").isLessThan(3000);
    }

    @Test
    @DisplayName("POST /api/posts: unauthenticated → 401 Forbidden")
    void createPost_unauthenticated_returns401() throws Exception {
        PostRequest req = new PostRequest("Unauth Post", "Body", false, 0,
                List.of(), false, null, null, null, 0);

        mockMvc.perform(post("/api/posts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("POST /api/posts: missing title → 400 Bad Request")
    void createPost_missingTitle_returns400() throws Exception {
        String payload = """
                {"content":"Body with no title"}
                """;

        mockMvc.perform(post("/api/posts")
                        .header("Authorization", "Bearer " + authToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest());
    }

    // ── GET /api/posts/{id} ───────────────────────────────────────────────

    @Test
    @DisplayName("GET /api/posts/{id}: existing post → 200 with post data")
    void getPostById_existing_returns200() throws Exception {
        String postId = createPost("Fetched Post", "Fetched content");

        long start = System.currentTimeMillis();
        mockMvc.perform(get("/api/posts/{id}", postId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("Fetched Post"));
        long duration = System.currentTimeMillis() - start;

        assertThat(duration).as("GET /api/posts/:id latency ms").isLessThan(1500);
    }

    @Test
    @DisplayName("GET /api/posts/{id}: unknown UUID → 404 Not Found")
    void getPostById_unknown_returns404() throws Exception {
        mockMvc.perform(get("/api/posts/{id}", "00000000-0000-0000-0000-000000000000"))
                .andExpect(status().isNotFound());
    }

    // ── GET /api/posts?search= ────────────────────────────────────────────

    @Test
    @DisplayName("GET /api/posts?search=: filters by title substring")
    void searchPosts_byTitle_returnsMatching() throws Exception {
        createPost("Spring Boot Tutorial", "content a");
        createPost("React Hooks Guide", "content b");
        createPost("Advanced Spring Security", "content c");

        mockMvc.perform(get("/api/posts")
                        .param("search", "Spring"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(2));
    }

    // ── DELETE /api/posts/{id} ────────────────────────────────────────────

    @Test
    @DisplayName("DELETE /api/posts/{id}: owner deletes own post → 200")
    void deletePost_owner_returns200() throws Exception {
        String postId = createPost("Post To Delete", "Content");

        mockMvc.perform(delete("/api/posts/{id}", postId)
                        .header("Authorization", "Bearer " + authToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Post deleted successfully"));

        mockMvc.perform(get("/api/posts/{id}", postId))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("DELETE /api/posts/{id}: other user → 403 Forbidden")
    void deletePost_nonOwner_returns403() throws Exception {
        String postId = createPost("Protected Post", "Content");

        // Register a second user
        String otherToken = registerAndLogin("other@example.com", "pass123", "Other User");

        mockMvc.perform(delete("/api/posts/{id}", postId)
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isForbidden());
    }

    // ── Helper methods ────────────────────────────────────────────────────

    /** Registers + logs in a user and returns the JWT token. */
    private String registerAndLogin(String email, String password, String name) throws Exception {
        RegisterRequest reg = new RegisterRequest(email, password, name);
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(reg)));

        LoginRequest login = new LoginRequest(email, password);
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(login)))
                .andReturn();

        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        return body.path("data").path("token").asText();
    }

    /** Creates a published post and returns its UUID string. */
    private String createPost(String title, String content) throws Exception {
        PostRequest req = new PostRequest(title, content, false, 0,
                List.of(), false, null, null, null, 0);

        MvcResult result = mockMvc.perform(post("/api/posts")
                        .header("Authorization", "Bearer " + authToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        return body.path("data").path("id").asText();
    }
}
