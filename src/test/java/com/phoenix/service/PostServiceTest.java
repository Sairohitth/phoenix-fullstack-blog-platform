package com.phoenix.service;

import com.phoenix.dto.PagedResponse;
import com.phoenix.dto.PostRequest;
import com.phoenix.dto.PostResponse;
import com.phoenix.entity.Post;
import com.phoenix.entity.PostStatus;
import com.phoenix.entity.User;
import com.phoenix.entity.UserRole;
import com.phoenix.exception.PostNotFoundException;
import com.phoenix.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link PostService}.
 * No Spring context — all repos and collaborators are mocked.
 * Focuses on: getAllPosts, getPostById (happy / sad path), createPost.
 */
@ExtendWith(MockitoExtension.class)
class PostServiceTest {

    @Mock private PostRepository postRepository;
    @Mock private UserRepository userRepository;
    @Mock private LikeRepository likeRepository;
    @Mock private ReactionRepository reactionRepository;
    @Mock private BookmarkRepository bookmarkRepository;
    @Mock private CommentRepository commentRepository;
    @Mock private PaymentRepository paymentRepository;
    @Mock private PostViewRepository postViewRepository;
    @Mock private TagRepository tagRepository;
    @Mock private FollowRepository followRepository;
    @Mock private SeriesRepository seriesRepository;
    @Mock private PostAiSummaryGenerator postAiSummaryGenerator;
    @Mock private PostVersionRepository postVersionRepository;

    @InjectMocks
    private PostService postService;

    private User author;
    private Post samplePost;

    @BeforeEach
    void setUp() {
        author = User.builder()
                .id(UUID.randomUUID())
                .email("author@example.com")
                .name("Author User")
                .role(UserRole.ROLE_USER)
                .password("hashed")
                .build();

        samplePost = Post.builder()
                .id(UUID.randomUUID())
                .title("Sample Post")
                .content("Sample content body")
                .author(author)
                .status(PostStatus.PUBLISHED)
                .isPremium(false)
                .price(0)
                .build();
    }

    // ── getAllPosts ────────────────────────────────────────────────────────

    @Test
    @DisplayName("getAllPosts: returns paged results for newest sort")
    void getAllPosts_newestSort_returnsPagedResponse() {
        Page<Post> page = new PageImpl<>(new ArrayList<>(List.of(samplePost)));
        when(postRepository.findVisible(any(LocalDateTime.class), any(Pageable.class))).thenReturn(page);

        long start = System.currentTimeMillis();
        PagedResponse<PostResponse> result = postService.getAllPosts(0, 6, "newest", null);
        long duration = System.currentTimeMillis() - start;

        assertThat(result).isNotNull();
        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getContent().get(0).getTitle()).isEqualTo("Sample Post");
        assertThat(duration).isLessThan(200);
    }

    @Test
    @DisplayName("getAllPosts: empty page returns zero results gracefully")
    void getAllPosts_emptyPage_returnsEmptyResponse() {
        Page<Post> emptyPage = new PageImpl<>(new ArrayList<>());
        when(postRepository.findVisible(any(LocalDateTime.class), any(Pageable.class))).thenReturn(emptyPage);

        PagedResponse<PostResponse> result = postService.getAllPosts(0, 6, "newest", null);

        assertThat(result.getContent()).isEmpty();
        assertThat(result.getTotalElements()).isZero();
    }

    @Test
    @DisplayName("getAllPosts: tag filter delegates to tag repository query")
    void getAllPosts_withTag_callsTagQuery() {
        Page<Post> page = new PageImpl<>(new ArrayList<>(List.of(samplePost)));
        when(postRepository.findVisibleByTag(eq("java"), any(LocalDateTime.class), any(Pageable.class)))
                .thenReturn(page);

        PagedResponse<PostResponse> result = postService.getAllPosts(0, 6, "newest", "java");

        assertThat(result.getContent()).hasSize(1);
        verify(postRepository).findVisibleByTag(eq("java"), any(LocalDateTime.class), any(Pageable.class));
    }

    // ── getPostById ───────────────────────────────────────────────────────

    @Test
    @DisplayName("getPostById: unknown ID → PostNotFoundException")
    void getPostById_notFound_throwsException() {
        UUID unknownId = UUID.randomUUID();
        when(postRepository.findById(any(UUID.class))).thenReturn(Optional.empty());

        assertThatThrownBy(() -> postService.getPostById(unknownId))
                .isInstanceOf(PostNotFoundException.class)
                .hasMessageContaining(unknownId.toString());
    }

    // ── createPost ────────────────────────────────────────────────────────

    @Test
    @DisplayName("createPost: valid request → post persisted and response returned")
    void createPost_validRequest_returnsMappedResponse() {
        PostRequest req = new PostRequest(
                "New Post", "Content here", false, 0, List.of(), false, null, null, null, 0);

        when(userRepository.findByEmail("author@example.com")).thenReturn(Optional.of(author));
        when(postRepository.save(any(Post.class))).thenReturn(samplePost);
        when(postAiSummaryGenerator.generate(anyString(), anyString(), anyInt())).thenReturn(null);

        long start = System.currentTimeMillis();
        PostResponse response = postService.createPost(req, "author@example.com");
        long duration = System.currentTimeMillis() - start;

        assertThat(response).isNotNull();
        assertThat(response.getTitle()).isEqualTo("Sample Post");
        assertThat(duration).isLessThan(200);

        verify(postRepository, atLeastOnce()).save(any(Post.class));
    }

    @Test
    @DisplayName("createPost: draft flag → status is DRAFT")
    void createPost_saveAsDraft_setsDraftStatus() {
        PostRequest req = new PostRequest(
                "Draft Post", "Content", false, 0, List.of(), true, null, null, null, 0);

        when(userRepository.findByEmail("author@example.com")).thenReturn(Optional.of(author));

        Post draftPost = Post.builder()
                .id(UUID.randomUUID())
                .title("Draft Post")
                .content("Content")
                .author(author)
                .status(PostStatus.DRAFT)
                .build();
        when(postRepository.save(any(Post.class))).thenReturn(draftPost);
        when(postAiSummaryGenerator.generate(anyString(), anyString(), anyInt())).thenReturn(null);

        PostResponse response = postService.createPost(req, "author@example.com");
        assertThat(response.getStatus()).isEqualTo("DRAFT");
    }

    // ── searchPosts ───────────────────────────────────────────────────────

    @Test
    @DisplayName("searchPosts: empty query falls back to getAllPosts")
    void searchPosts_emptyQuery_delegatesToGetAllPosts() {
        Page<Post> page = new PageImpl<>(new ArrayList<>(List.of(samplePost)));
        when(postRepository.findVisible(any(LocalDateTime.class), any(Pageable.class))).thenReturn(page);

        PagedResponse<PostResponse> result = postService.searchPosts("", 0, 6, "newest", null);
        assertThat(result.getContent()).hasSize(1);
    }

    @Test
    @DisplayName("searchPosts: non-empty query → title search query used")
    void searchPosts_withQuery_callsTitleQuery() {
        Page<Post> page = new PageImpl<>(new ArrayList<>(List.of(samplePost)));
        when(postRepository.findVisibleByTitle(eq("spring"), any(LocalDateTime.class), any(Pageable.class)))
                .thenReturn(page);

        PagedResponse<PostResponse> result = postService.searchPosts("spring", 0, 6, "newest", null);
        assertThat(result.getContent()).hasSize(1);
        verify(postRepository).findVisibleByTitle(eq("spring"), any(LocalDateTime.class), any(Pageable.class));
    }
}
