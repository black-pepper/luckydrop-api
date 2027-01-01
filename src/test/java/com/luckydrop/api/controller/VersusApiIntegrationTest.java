package com.luckydrop.api.controller;

import com.luckydrop.api.common.exception.DrawEventException;
import com.luckydrop.api.common.exception.ErrorCode;
import com.luckydrop.api.domain.content.entity.Content;
import com.luckydrop.api.domain.content.entity.ContentType;
import com.luckydrop.api.domain.content.repository.ContentRepository;
import com.luckydrop.api.domain.invitationcode.entity.InvitationCode;
import com.luckydrop.api.domain.invitationcode.repository.InvitationCodeRepository;
import com.luckydrop.api.domain.versus.entity.VersusAdmission;
import com.luckydrop.api.domain.versus.entity.VersusRules.Action;
import com.luckydrop.api.domain.versus.repository.VersusRepository;
import com.luckydrop.api.security.SecurityProperties;
import com.luckydrop.api.service.VersusEventService;
import com.luckydrop.api.service.VersusLifecycleJob;
import com.luckydrop.api.service.VersusQueryService;
import com.luckydrop.api.service.VersusQueryService.Viewer;
import jakarta.servlet.AsyncContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestReporter;
import org.mockito.Mockito;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest(properties = {
        "SUPABASE_ISSUER_URI=http://127.0.0.1:1/auth/v1",
        "SUPABASE_SERVICE_ROLE_KEY=test-only"
})
@ActiveProfiles({"develop", "test"})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class VersusApiIntegrationTest {
    private static final String MANAGE = "/api/manage/contents";
    private static final String PUBLIC = "/api/contents";
    private static final String HEADER = ParticipantVersusController.INVITATION_HEADER;
    private static final String PG_URL = System.getenv("LUCKYDROP_VERSUS_TEST_POSTGRES_URL");
    private static final Instant START = Instant.parse("2026-07-01T00:00:00Z");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        if (PG_URL != null) {
            if (!PG_URL.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/luckydrop_versus_test")) {
                throw new IllegalArgumentException("Use a disposable loopback luckydrop_versus_test database");
            }
            registry.add("spring.datasource.url", () -> PG_URL);
            registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
            registry.add("spring.datasource.username", () -> "computer");
            registry.add("spring.datasource.password", () -> "");
            registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
            registry.add("spring.jpa.properties.hibernate.dialect", () -> "org.hibernate.dialect.PostgreSQLDialect");
        }
    }

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private JdbcTemplate jdbc;
    @MockitoSpyBean private ContentRepository contentRepository;
    @Autowired private InvitationCodeRepository invitationRepository;
    @Autowired private PlatformTransactionManager transactions;
    @Autowired private VersusLifecycleJob job;
    @Autowired private VersusEventService eventService;
    @Autowired private SecurityProperties security;
    @MockitoSpyBean(name = "versusEventExecutor") private ThreadPoolTaskExecutor eventExecutor;
    @MockitoBean private JwtDecoder decoder;
    @MockitoSpyBean private Clock clock;
    @MockitoSpyBean private VersusQueryService queries;
    @MockitoSpyBean private VersusRepository versusRepository;

    private final AtomicReference<Instant> now = new AtomicReference<>(START);
    private final List<AsyncContext> streams = new ArrayList<>();
    private String token;

    @BeforeEach
    void identity() {
        doAnswer(call -> now.get()).when(clock).instant();
        token = identityToken();
    }

    @AfterEach
    void disconnect() {
        streams.forEach(AsyncContext::complete);
    }

    @Test
    void sharedIpCanVerifyAndPlayAcrossCodesAndTabs() throws Exception {
        String game = balance();
        var guests = new ArrayList<Invitation>();
        action(game, Action.OPEN_LOBBY, 1, null, 200);
        for (int i = 0; i < 6; i++) {
            var guest = invite(game, "Guest");
            guests.add(guest);
            verify(game, guest.code());
            subscribe(game, guest.code(), 200);
            subscribe(game, guest.code(), 200);
        }
        String match = action(game, Action.START, 2, null, 200).path("currentMatchCode").asString();
        for (int i = 0; i < 12; i++) {
            for (var guest : guests) {
                vote(game, guest.code(), match, "A", i, UUID.randomUUID().toString(), 200);
                chat(game, guest.code(), match, UUID.randomUUID().toString(), 200);
            }
            now.set(now.get().plusSeconds(3));
        }
        for (var guest : guests) {
            subscribe(game, guest.code(), 200);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {25, 50})
    void sameIpCanLoadDetailVerifyReadStateEnterAndReconnect(int participants) throws Exception {
        String game = balance();
        String publicPath = PUBLIC + "/" + game;
        String playPath = playerPath(game);
        String ip = "192.0.2.88";
        var guests = new ArrayList<Invitation>();
        action(game, Action.OPEN_LOBBY, 1, null, 200);
        for (int i = 0; i < participants; i++) {
            guests.add(invite(game, "Guest " + i));
        }

        try (var executor = Executors.newFixedThreadPool(10)) {
            var initialDetails = new ArrayList<Future<JsonNode>>();
            for (int i = 0; i < participants; i++) {
                initialDetails.add(executor.submit(() -> data(address(get(publicPath), ip), 200)));
            }
            for (var result : initialDetails) {
                assertThat(result.get(10, TimeUnit.SECONDS).path("type").asString()).isEqualTo("VERSUS");
            }
        }

        for (int i = 0; i < participants; i++) {
            var guest = guests.get(i);
            var verified = data(address(verifyRequest(i % 2 == 0 ? publicPath : playPath, guest.code()), ip), 200);
            assertThat(verified.path("detail").path("nickname").asString()).isEqualTo("Guest " + i);
            data(address(player(get(playPath + "/state"), guest.code()), ip), 200);
        }
        assertThat(countFor(game, "versus_admissions")).isZero();

        for (var guest : guests) {
            for (int connection = 0; connection < 2; connection++) {
                var stream = execute(address(player(get(playPath + "/events").accept(MediaType.TEXT_EVENT_STREAM),
                        guest.code()), ip));
                assertThat(stream.getResponse().getStatus()).isEqualTo(200);
                assertThat(stream.getResponse().getContentAsString()).contains("event:snapshot");
                stream.getRequest().getAsyncContext().complete();
            }
            data(address(get(publicPath), ip), 200);
            data(address(verifyRequest(playPath, guest.code()), ip), 200);
        }
        assertThat(countFor(game, "versus_admissions")).isEqualTo(participants);
    }

    @Test
    void versusDetailAndBothVerificationPathsHaveIndependentContentBudgets() throws Exception {
        String game = balance();
        String publicPath = PUBLIC + "/" + game;
        String playPath = playerPath(game);
        var guests = new ArrayList<Invitation>();
        for (int i = 0; i < 12; i++) {
            guests.add(invite(game, "Guest"));
        }
        var limits = security.getDrawRateLimit();
        var oldWindow = limits.getWindow();
        try {
            limits.setWindow(Duration.ofDays(1));
            String ip = "192.0.2.71";
            Mockito.clearInvocations(contentRepository);
            for (int i = 0; i < 120; i++) {
                data(address(get(publicPath), ip), 200);
            }
            assert429(execute(address(get(publicPath), ip)), "RATE_LIMIT_EXCEEDED");
            Mockito.verify(contentRepository, times(120)).findByCodeWithUser(game);

            for (int i = 0; i < 120; i++) {
                String verifyPath = i % 2 == 0 ? publicPath : playPath;
                data(address(verifyRequest(verifyPath, guests.get(i / 10).code()), ip), 200);
            }
            String unused = freshCode();
            assert429(execute(address(verifyRequest(publicPath, unused), ip)), "RATE_LIMIT_EXCEEDED");
            assert429(execute(address(verifyRequest(playPath, unused), ip)), "RATE_LIMIT_EXCEEDED");
            Mockito.verify(contentRepository, times(240)).findByCodeWithUser(game);
            Mockito.verify(contentRepository, times(0)).findActiveTypeByCode(game);
        } finally {
            limits.setWindow(oldWindow);
        }
    }

    @Test
    void concurrentOldAndNewVerificationShareNormalizedInvitationBudgetBeforeDatabaseAccess() throws Exception {
        String game = balance();
        String publicPath = PUBLIC + "/" + game;
        String playPath = playerPath(game);
        String code = invite(game, "Guest").code();
        var limits = security.getDrawRateLimit();
        var oldWindow = limits.getWindow();
        try (var executor = Executors.newFixedThreadPool(16)) {
            limits.setWindow(Duration.ofDays(1));
            String ip = "192.0.2.72";
            // The first legacy request resolves the type under the cold lookup budget.
            Mockito.clearInvocations(contentRepository);
            data(address(verifyRequest(publicPath, code), ip), 200);
            Mockito.verify(contentRepository).findActiveTypeByCode(game);
            Mockito.clearInvocations(contentRepository, versusRepository);
            var start = new CountDownLatch(1);
            var results = new ArrayList<Future<MvcResult>>();
            for (int i = 0; i < 16; i++) {
                String path = i % 2 == 0 ? publicPath : playPath;
                results.add(executor.submit(() -> {
                    await(start);
                    return execute(address(verifyRequest(path, " " + code.toLowerCase(java.util.Locale.ROOT) + " "), ip));
                }));
            }
            start.countDown();
            int successes = 0;
            for (var response : results) {
                var result = response.get(10, TimeUnit.SECONDS);
                if (result.getResponse().getStatus() == 200) {
                    successes++;
                } else {
                    assert429(result, "RATE_LIMIT_EXCEEDED");
                }
            }
            assertThat(successes).isEqualTo(9);
            assert429(execute(address(verifyRequest(playPath, code), ip)), "RATE_LIMIT_EXCEEDED");
            assert429(execute(address(verifyRequest(publicPath, code), ip)), "RATE_LIMIT_EXCEEDED");
            Mockito.verify(contentRepository, times(0)).findActiveTypeByCode(game);
            Mockito.verify(contentRepository, times(9)).findByCodeWithUser(game);
            Mockito.verify(versusRepository, times(9)).dueGame(Mockito.eq(game), any(), any(), any());
            data(address(verifyRequest(playPath, invite(game, "Another").code()), ip), 200);
        } finally {
            limits.setWindow(oldWindow);
        }
    }

    @Test
    void missingCodesShareBoundedPreLookupBudgetAcrossDetailAndCommonVerify() throws Exception {
        var limits = security.getDrawRateLimit();
        var oldWindow = limits.getWindow();
        int oldContentLimit = limits.getUnclassifiedIpContentPerMinute();
        int oldIpLimit = limits.getUnclassifiedIpPerMinute();
        try {
            limits.setWindow(Duration.ofDays(1));
            limits.setUnclassifiedIpContentPerMinute(2);
            limits.setUnclassifiedIpPerMinute(4);
            String ip = "192.0.2.73";
            String missing = "unknown-detail";
            String path = PUBLIC + "/" + missing;
            data(address(get(path), ip), 404);
            data(address(verifyRequest(path, freshCode()), ip), 404);
            assert429(execute(address(get(path), ip)), "RATE_LIMIT_EXCEEDED");
            assert429(execute(address(verifyRequest(path, freshCode()), ip)), "RATE_LIMIT_EXCEEDED");
            Mockito.verify(contentRepository).findByCodeWithUser(missing);
            Mockito.verify(contentRepository).findActiveTypeByCode(missing);

            data(address(get(PUBLIC + "/other-detail"), ip), 404);
            data(address(verifyRequest(PUBLIC + "/other-verify", freshCode()), ip), 404);
            String overLimit = "unknown-over-limit";
            assert429(execute(address(get(PUBLIC + "/" + overLimit), ip)), "RATE_LIMIT_EXCEEDED");
            assert429(execute(address(verifyRequest(PUBLIC + "/" + overLimit, freshCode()), ip)), "RATE_LIMIT_EXCEEDED");
            Mockito.verify(contentRepository, times(0)).findByCodeWithUser(overLimit);
            Mockito.verify(contentRepository, times(0)).findActiveTypeByCode(overLimit);
        } finally {
            limits.setWindow(oldWindow);
            limits.setUnclassifiedIpContentPerMinute(oldContentLimit);
            limits.setUnclassifiedIpPerMinute(oldIpLimit);
        }
    }

    @Test
    void nonVersusDetailsAndVerificationStillShareGeneralContentBudget() throws Exception {
        var limits = security.getDrawRateLimit();
        var oldWindow = limits.getWindow();
        try {
            limits.setWindow(Duration.ofDays(1));
            for (String type : List.of("DRAW", "MESSAGE", "QUIZ")) {
                String code = data(owner(post(MANAGE), Map.of("type", type.equals("QUIZ") ? "DRAW" : type,
                        "title", "Legacy")), 200).path("code").asString();
                var guest = invite(code, "Guest");
                if (type.equals("QUIZ")) {
                    jdbc.update("update contents set type = 'QUIZ' where code = ?", code);
                }
                String path = PUBLIC + "/" + code;
                String ip = "192.0.2.74";
                var wrongType = execute(address(verifyRequest(playerPath(code), guest.code()), ip));
                assertThat(wrongType.getResponse().getStatus()).isEqualTo(400);
                assertThat(body(wrongType).path("errorCode").asString()).isEqualTo("CONTENT_TYPE_INVALID");

                var verification = execute(address(verifyRequest(path, guest.code()), ip));
                assertThat(verification.getResponse().getStatus()).isEqualTo(type.equals("QUIZ") ? 400 : 200);
                if (type.equals("QUIZ")) {
                    assertThat(body(verification).path("errorCode").asString()).isEqualTo("CONTENT_TYPE_INVALID");
                } else {
                    assertThat(body(verification).path("data").path("type").asString()).isEqualTo(type);
                }
                Mockito.clearInvocations(contentRepository);
                for (int i = 0; i < 29; i++) {
                    data(address(get(path), ip), 200);
                }
                assert429(execute(address(get(path), ip)), "RATE_LIMIT_EXCEEDED");
                assert429(execute(address(verifyRequest(path, freshCode()), ip)), "RATE_LIMIT_EXCEEDED");
                Mockito.verify(contentRepository, times(29)).findByCodeWithUser(code);
            }
        } finally {
            limits.setWindow(oldWindow);
        }
    }

    @Test
    void dedicatedVerificationPreservesSuccessAndErrorContractsWithoutAdmission() throws Exception {
        String game = balance();
        String publicPath = PUBLIC + "/" + game;
        String playPath = playerPath(game);
        var guest = invite(game, "Guest");
        var first = execute(verifyRequest(playPath, " " + guest.code().toLowerCase(java.util.Locale.ROOT) + " "));
        assertThat(first.getResponse().getStatus()).isEqualTo(200);
        assertThat(first.getResponse().getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(body(first)).isEqualTo(mapper.readTree("""
                {"success":true,"data":{"type":"VERSUS","detail":{
                    "mode":"BALANCE","status":"READY","lobbyOpen":false,"nickname":"Guest"}}}
                """));
        assertThat(body(first).path("data")).isEqualTo(data(verifyRequest(publicPath, guest.code()), 200));
        assertThat(countFor(game, "versus_admissions")).isZero();
        subscribe(game, guest.code(), 409);

        String otherGame = balance();
        assertVerificationError(verifyRequest(playerPath(otherGame), guest.code()), 404, "CODE_NOT_FOUND");
        assertVerificationError(verifyRequest(playerPath("missing-game"), guest.code()), 404, "CONTENT_NOT_FOUND");
        var invalid = assertVerificationError(verifyRequest(playPath, "INVALID CODE"), 400, "VALIDATION_FAILED");
        assertThat(invalid.path("fieldErrors").path("invitationCode").asString()).isEqualTo(InvitationCode.CODE_FORMAT);
        updateInvitation(game, guest, "Guest", false);
        assertVerificationError(verifyRequest(playPath, guest.code()), 400, "CODE_INACTIVE");
        updateInvitation(game, guest, "Guest", true);
        jdbc.update("update invitation_codes set expires_at = ? where id = ?", OffsetDateTime.now(clock), guest.id());
        assertVerificationError(verifyRequest(playPath, guest.code()), 400, "CODE_EXPIRED");
        data(owner(delete(MANAGE + "/" + game + "/invitation-codes/" + guest.id())), 200);
        assertVerificationError(verifyRequest(playPath, guest.code()), 404, "CODE_NOT_FOUND");
        data(owner(delete(MANAGE + "/" + game)), 200);
        assertVerificationError(verifyRequest(playPath, guest.code()), 404, "CONTENT_NOT_FOUND");
        assertVerificationError(verifyRequest(publicPath, guest.code()), 404, "CONTENT_NOT_FOUND");
    }

    private JsonNode assertVerificationError(MockHttpServletRequestBuilder request, int status, String errorCode)
            throws Exception {
        var result = execute(request);
        assertThat(result.getResponse().getStatus()).isEqualTo(status);
        assertThat(result.getResponse().getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(result.getResponse().getHeader("Retry-After")).isNull();
        var error = body(result);
        assertThat(error.path("success").asBoolean()).isFalse();
        assertThat(error.path("errorCode").asString()).isEqualTo(errorCode);
        assertThat(error.has("data")).isFalse();
        return error;
    }

    @Test
    void limitsVerificationColdRequestsAndConfirmedPlaySeparatelyFromChatCadence() throws Exception {
        String game = balance();
        var guest = invite(game, "Guest");
        var rate = security.getVersusRateLimit();
        int cold = rate.getUnconfirmedIpContentPerMinute();
        int coldIp = rate.getUnconfirmedIpPerMinute();
        int content = rate.getIpContentPerMinute();
        int perCode = rate.getIpContentInvitationPerMinute();
        int total = rate.getIpPerMinute();
        try {
            // The legacy /verify limit is independent from all header-based play buckets.
            for (int i = 0; i < 10; i++) {
                verify(game, guest.code());
            }
            assert429(execute(json(post(PUBLIC + "/" + game + "/verify"),
                    Map.of("invitationCode", guest.code()))), "RATE_LIMIT_EXCEEDED");

            String match = start(game, guest);
            rate.setUnconfirmedIpContentPerMinute(1);
            String coldGame = balance();
            var coldGuest = invite(coldGame, "Cold guest");
            String coldState = playerPath(coldGame) + "/state";
            data(verifyRequest(playerPath(coldGame), coldGuest.code()), 200);
            data(player(get(coldState), freshCode()), 404);
            assert429(execute(player(get(coldState), coldGuest.code())), "RATE_LIMIT_EXCEEDED");

            var accepted = vote(game, guest.code(), match, "A", 0, UUID.randomUUID().toString(), 200);
            assertThat(accepted.path("voteVersion").asLong()).isEqualTo(1);
            chat(game, guest.code(), match, UUID.randomUUID().toString(), 200);
            var cadence = execute(player(json(post(playerPath(game) + "/matches/" + match + "/chats"),
                    Map.of("requestId", UUID.randomUUID(), "body", "Later")), guest.code()));
            assert429(cadence, "VERSUS_CHAT_RATE_LIMIT");
            assertThat(cadence.getResponse().getHeader("Retry-After")).isEqualTo("3");
            assertThat(body(cadence).path("fieldErrors").path("retryAt").asString()).isEqualTo("2026-07-01T00:00:03Z");

            rate.setIpContentInvitationPerMinute(1);
            var limitedGuest = invite(game, "Limited");
            data(player(get(playerPath(game) + "/state"), limitedGuest.code()), 200);
            var limitedStream = execute(player(get(playerPath(game) + "/events").accept(MediaType.TEXT_EVENT_STREAM),
                    limitedGuest.code()));
            assert429(limitedStream, "RATE_LIMIT_EXCEEDED");

            rate.setUnconfirmedIpContentPerMinute(cold);
            rate.setIpContentInvitationPerMinute(perCode);
            var whenOtherGame = balance();
            var other = invite(whenOtherGame, "Other");
            String otherState = playerPath(whenOtherGame) + "/state";
            String gameState = playerPath(game) + "/state";
            rate.setUnconfirmedIpPerMinute(1);
            data(address(player(get(coldState), freshCode()), "192.0.2.50"), 404);
            assert429(execute(address(player(get(otherState), freshCode()), "192.0.2.50")), "RATE_LIMIT_EXCEEDED");
            rate.setUnconfirmedIpPerMinute(coldIp);

            rate.setIpContentPerMinute(1);
            data(address(player(get(gameState), guest.code()), "192.0.2.51"), 200);
            assert429(execute(address(player(get(gameState), limitedGuest.code()), "192.0.2.51")), "RATE_LIMIT_EXCEEDED");
            data(address(player(get(otherState), other.code()), "192.0.2.51"), 200);
            rate.setIpContentPerMinute(content);

            rate.setIpPerMinute(1);
            data(address(player(get(gameState), guest.code()), "192.0.2.52"), 200);
            assert429(execute(address(player(get(otherState), other.code()), "192.0.2.52")), "RATE_LIMIT_EXCEEDED");
        } finally {
            rate.setUnconfirmedIpContentPerMinute(cold);
            rate.setUnconfirmedIpPerMinute(coldIp);
            rate.setIpContentPerMinute(content);
            rate.setIpContentInvitationPerMinute(perCode);
            rate.setIpPerMinute(total);
        }
    }

    private MockHttpServletRequestBuilder address(MockHttpServletRequestBuilder request, String ip) {
        return request.with(servlet -> {
            servlet.setRemoteAddr(ip);
            return servlet;
        });
    }

    private void assert429(MvcResult result, String code) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(429);
        assertThat(body(result).path("errorCode").asString()).isEqualTo(code);
        assertThat(Integer.parseInt(result.getResponse().getHeader("Retry-After"))).isPositive();
        assertThat(result.getResponse().getHeader("Cache-Control")).isEqualTo("no-store");
        if (code.equals("RATE_LIMIT_EXCEEDED")) {
            assertThat(body(result)).isEqualTo(mapper.readTree("""
                    {"success":false,"message":"요청이 너무 많습니다. 잠시 후 다시 시도해주세요.","errorCode":"RATE_LIMIT_EXCEEDED"}
                    """));
        }
    }

    @Test
    void hostCanModerateOpenChatsWithoutSeeingSidesAndReceivesCommittedUpdates() throws Exception {
        String game = balance();
        var guest = invite(game, "Guest");
        String match = start(game, guest);
        var hostStream = execute(owner(get(managerPath(game) + "/events").accept(MediaType.TEXT_EVENT_STREAM)));
        var mainStream = execute(owner(get(managerPath(game) + "/main/events").accept(MediaType.TEXT_EVENT_STREAM)));
        streams.add(hostStream.getRequest().getAsyncContext());
        streams.add(mainStream.getRequest().getAsyncContext());
        assertThat(lastEvent(hostStream).path("moderationChats").isEmpty()).isTrue();
        var playerStream = subscribe(game, guest.code(), 200);
        assertThat(lastEvent(playerStream).propertyNames()).doesNotContain("moderationChats");
        var otherOwner = identityToken();
        data(get(managerPath(game) + "/state").header("Authorization", "Bearer " + otherOwner), 404);
        vote(game, guest.code(), match, "A", 0, UUID.randomUUID().toString(), 200);
        String chat = chat(game, guest.code(), match, UUID.randomUUID().toString(), 200).path("chatCode").asString();
        waitFor(() -> lastEvent(hostStream).path("moderationChats").size() == 1);
        waitFor(() -> lastEvent(mainStream).path("aRecentChats").size() == 1);
        var hostState = data(owner(get(managerPath(game) + "/state")), 200);
        assertThat(hostState.propertyNames()).doesNotContain("aLive", "bLive", "aRecentChats", "bRecentChats");
        var moderation = hostState.path("moderationChats").get(0);
        assertThat(moderation.propertyNames()).containsExactlyInAnyOrder("chatCode", "nickname", "body", "createdAt");
        assertThat(lastEvent(hostStream).path("moderationChats").get(0).propertyNames())
                .containsExactlyInAnyOrder("chatCode", "nickname", "body", "createdAt");
        assertThat(lastEvent(mainStream).propertyNames()).doesNotContain("moderationChats");
        assertThat(data(player(get(playerPath(game) + "/state"), guest.code()), 200).propertyNames())
                .doesNotContain("moderationChats");
        data(owner(get(managerPath(game) + "/matches/" + match + "/chats").param("side", "A")), 404);
        var hide = patch(managerPath(game) + "/chats/" + chat);
        data(json(hide.header("Authorization", "Bearer " + otherOwner), Map.of("hidden", true)), 404);
        data(owner(patch(managerPath(game) + "/chats/" + chat), Map.of("hidden", true)), 200);
        waitFor(() -> lastEvent(hostStream).path("moderationChats").isEmpty());
        waitFor(() -> lastEvent(mainStream).path("aRecentChats").isEmpty());
    }

    private JsonNode lastEvent(MvcResult stream) throws Exception {
        var json = stream.getResponse().getContentAsString().lines()
                .filter(line -> line.startsWith("data:")).reduce((old, latest) -> latest)
                .map(line -> line.substring(5)).orElse("{}");
        return mapper.readTree(json);
    }

    @Test
    void canceledConnectionsDoNotCountAfterReopenEvenWithDelayedCleanup() throws Exception {
        String game = balance();
        var guest = invite(game, "Guest");
        action(game, Action.OPEN_LOBBY, 1, null, 200);
        var old = subscribe(game, guest.code(), 200);
        var delayed = new ConcurrentLinkedQueue<Runnable>();
        doAnswer(invocation -> {
            delayed.add(invocation.getArgument(0));
            return null;
        }).when(eventExecutor).execute(any(Runnable.class));

        action(game, Action.CANCEL_LOBBY, 2, null, 200);
        action(game, Action.OPEN_LOBBY, 3, null, 200);
        assertThat(asyncCompleted(old)).isFalse();
        var rejected = execute(owner(post(managerPath(game) + "/actions"),
                Map.of("action", "START", "expectedControlVersion", 4)));
        assertThat(rejected.getResponse().getStatus()).isEqualTo(409);
        assertThat(body(rejected).path("errorCode").asString()).isEqualTo("VERSUS_PARTICIPANT_REQUIRED");
        var fresh = subscribe(game, guest.code(), 200);
        for (Runnable refresh; (refresh = delayed.poll()) != null;) {
            refresh.run();
        }
        assertThat(asyncCompleted(old)).isTrue();
        old.getRequest().getAsyncContext().complete();
        streams.remove(old.getRequest().getAsyncContext());
        assertThat(asyncCompleted(fresh)).isFalse();
        action(game, Action.START, 4, null, 200);
    }

    @Test
    void failedFirstSnapshotNeverAdmitsAndFailedReconnectPreservesSuccessfulAdmission() throws Exception {
        String game = balance();
        var guest = invite(game, "Guest");
        action(game, Action.OPEN_LOBBY, 1, null, 200);
        var fail = new AtomicBoolean(true);
        doAnswer(invocation -> {
            if (fail.get()) {
                throw new DrawEventException(ErrorCode.RETRYABLE_ERROR);
            }
            return invocation.callRealMethod();
        }).when(queries).initialParticipantSnapshot(any(Viewer.class));

        subscribe(game, guest.code(), 503);
        assertThat(countFor(game, "versus_admissions")).isZero();
        action(game, Action.START, 2, null, 409);
        fail.set(false);
        var stream = subscribe(game, guest.code(), 200);
        assertThat(countFor(game, "versus_admissions")).isEqualTo(1);
        fail.set(true);
        subscribe(game, guest.code(), 503);
        assertThat(countFor(game, "versus_admissions")).isEqualTo(1);
        action(game, Action.START, 2, null, 200);
        action(game, Action.PAUSE, 3, null, 200);
        var context = stream.getRequest().getAsyncContext();
        streams.remove(context);
        context.complete();
        assertThat(countFor(game, "versus_admissions")).isEqualTo(1);
        fail.set(false);
        subscribe(game, guest.code(), 200);
        action(game, Action.RESUME, 4, null, 200);
    }

    @Test
    void failedAdmissionCommitLeavesNoRowOrActiveParticipant() throws Exception {
        String game = balance();
        var guest = invite(game, "Guest");
        action(game, Action.OPEN_LOBBY, 1, null, 200);
        var first = new AtomicBoolean(true);
        doAnswer(invocation -> {
            Object result = invocation.callRealMethod();
            if (first.getAndSet(false)) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void beforeCommit(boolean readOnly) {
                        throw new DrawEventException(ErrorCode.RETRYABLE_ERROR);
                    }
                });
            }
            return result;
        }).when(versusRepository).insert(any(VersusAdmission.class));

        subscribe(game, guest.code(), 503);
        assertThat(countFor(game, "versus_admissions")).isZero();
        action(game, Action.START, 2, null, 409);
        subscribe(game, guest.code(), 200);
        assertThat(countFor(game, "versus_admissions")).isEqualTo(1);
        action(game, Action.START, 2, null, 200);
    }

    @Test
    void concurrentTabsCanIndependentlyConfirmAndFailureOnlyClosesItsOwnConnection() throws Exception {
        String game = balance();
        var guest = invite(game, "Guest");
        action(game, Action.OPEN_LOBBY, 1, null, 200);
        var read = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var first = new AtomicBoolean(true);
        doAnswer(invocation -> {
            if (first.getAndSet(false)) {
                invocation.callRealMethod();
                read.countDown();
                await(release);
                throw new DrawEventException(ErrorCode.RETRYABLE_ERROR);
            }
            return invocation.callRealMethod();
        }).when(queries).initialParticipantSnapshot(any(Viewer.class));
        try (var worker = Executors.newVirtualThreadPerTaskExecutor()) {
            var failed = worker.submit(() -> subscribe(game, guest.code(), 503));
            try {
                await(read);
                assertThat(countFor(game, "versus_admissions")).isZero();
                action(game, Action.START, 2, null, 409);
                subscribe(game, guest.code(), 200);
            } finally {
                release.countDown();
            }
            failed.get(5, TimeUnit.SECONDS);
        }
        assertThat(countFor(game, "versus_admissions")).isEqualTo(1);
        action(game, Action.START, 2, null, 200);
    }

    @Test
    void approvalBeforeCancelCannotActivateAnOldPendingSocketAfterSameCodeReenters() throws Exception {
        String game = balance();
        var guest = invite(game, "Guest");
        action(game, Action.OPEN_LOBBY, 1, null, 200);
        var blocked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var first = new AtomicBoolean(true);
        doAnswer(invocation -> {
            Viewer viewer = invocation.getArgument(0);
            Object snapshot = invocation.callRealMethod();
            if (viewer.contentCode().equals(game) && first.getAndSet(false)) {
                blocked.countDown();
                await(release);
            }
            return snapshot;
        }).when(queries).initialParticipantSnapshot(any(Viewer.class));
        try (var worker = Executors.newVirtualThreadPerTaskExecutor()) {
            var late = worker.submit(() -> subscribe(game, guest.code(), 409));
            try {
                await(blocked);
                assertThat(countFor(game, "versus_admissions")).isZero();
                action(game, Action.CANCEL_LOBBY, 2, null, 200);
                action(game, Action.OPEN_LOBBY, 3, null, 200);
                action(game, Action.START, 4, null, 409);
                subscribe(game, guest.code(), 200);
            } finally {
                release.countDown();
            }
            late.get(5, TimeUnit.SECONDS);
        }
        action(game, Action.START, 4, null, 200);
    }

    @Test
    void legacyCreationAndVerificationContractsRemainIntact() throws Exception {
        for (String type : List.of("DRAW", "MESSAGE")) {
            String contentCode = data(owner(post(MANAGE), Map.of("type", type, "title", "Legacy")), 200)
                    .path("code").asString();
            var invitation = invite(contentCode, "Guest");
            var verify = verify(contentCode, invitation.code());
            assertThat(verify.path("type").asString()).isEqualTo(type);
            assertThat(verify.path("detail").isObject()).isTrue();
        }
        data(owner(post(MANAGE), Map.of("type", "QUIZ", "title", "Legacy")), 400);
        var quiz = contentRepository.saveAndFlush(new Content(UUID.randomUUID().toString(), ContentType.QUIZ,
                null, "Existing quiz", null));
        String code = freshCode();
        invitationRepository.saveAndFlush(new InvitationCode(code, "Guest", quiz, 1, null));
        var result = execute(json(post(PUBLIC + "/" + quiz.getCode() + "/verify"), Map.of("invitationCode", code)));
        assertThat(result.getResponse().getStatus()).isEqualTo(400);
        assertThat(body(result).path("errorCode").asString()).isEqualTo("CONTENT_TYPE_INVALID");
    }

    @Test
    void createsBalanceWithoutQuestionsAndRequiresConfigurationBeforePlay() throws Exception {
        String game = newBalance(Map.of("mode", "BALANCE"));
        String manager = managerPath(game);
        var empty = data(owner(get(manager + "/config")), 200);
        assertThat(empty.path("mode").asString()).isEqualTo("BALANCE");
        assertThat(empty.path("controlVersion").asLong()).isZero();
        assertThat(empty.path("questions").isArray()).isTrue();
        assertThat(empty.path("questions").size()).isZero();
        assertThat(countFor(game, "versus_matches")).isZero();
        assertThat(countFor(game, "versus_options")).isZero();

        for (Action action : List.of(Action.OPEN_LOBBY, Action.START)) {
            var denied = execute(owner(post(manager + "/actions"),
                    Map.of("action", action.name(), "expectedControlVersion", 0)));
            assertThat(denied.getResponse().getStatus()).isEqualTo(409);
            assertThat(body(denied).path("errorCode").asString()).isEqualTo("VERSUS_CONFLICT");
        }
        var state = data(owner(get(manager + "/state")), 200);
        assertThat(state.path("status").asString()).isEqualTo("READY");
        assertThat(state.path("lobbyOpen").asBoolean()).isFalse();
        assertThat(state.path("controlVersion").asLong()).isZero();

        data(owner(put(manager + "/config"), Map.of("mode", "BALANCE", "expectedControlVersion", 0,
                "questions", List.of())), 400);
        var saved = data(owner(put(manager + "/config"), Map.of("mode", "BALANCE", "expectedControlVersion", 0,
                "questions", List.of(Map.of("question", "Which?", "a", "Left", "b", "Right")))), 200);
        assertThat(saved.path("controlVersion").asLong()).isEqualTo(1);
        assertThat(saved.path("questions").get(0).path("question").asString()).isEqualTo("Which?");
        String match = start(game, invite(game, "Guest"));
        assertThat(match).isNotBlank();
        assertThat(data(owner(get(manager + "/state")), 200).path("status").asString()).isEqualTo("IN_PROGRESS");
    }

    @Test
    void ignoresLegacyQuestionsAtBalanceCreation() throws Exception {
        String game = newBalance(Map.of("mode", "BALANCE", "questions",
                List.of(Map.of("question", "Ignored", "a", "Left", "b", "Right"))));
        var config = data(owner(get(managerPath(game) + "/config")), 200);
        assertThat(config.path("questions").isArray()).isTrue();
        assertThat(config.path("questions").size()).isZero();
        assertThat(countFor(game, "versus_matches")).isZero();
        assertThat(countFor(game, "versus_options")).isZero();
        assertThat(countFor(game, "versus_match_options")).isZero();
    }

    @Test
    void createsWorldCupWithoutCandidatesAndRequiresConfigurationBeforePlay() throws Exception {
        String game = newWorldCup(Map.of("mode", "WORLD_CUP"));
        var manager = managerPath(game);
        var empty = data(owner(get(manager + "/config")), 200);
        assertThat(empty.path("mode").asString()).isEqualTo("WORLD_CUP");
        assertThat(empty.path("candidates").isArray()).isTrue();
        assertThat(empty.path("candidates").size()).isZero();
        assertThat(empty.path("controlVersion").asLong()).isZero();

        for (var candidates : List.of(List.<String>of(), List.of("Only one"), List.of("First", " "))) {
            var denied = execute(owner(put(manager + "/config"), Map.of("mode", "WORLD_CUP",
                    "expectedControlVersion", 0, "candidates", candidates)));
            assertThat(denied.getResponse().getStatus()).isEqualTo(400);
            assertThat(body(denied).path("errorCode").asString()).isEqualTo("VALIDATION_FAILED");
        }
        for (Action action : List.of(Action.OPEN_LOBBY, Action.START)) {
            var denied = execute(owner(post(manager + "/actions"),
                    Map.of("action", action.name(), "expectedControlVersion", 0)));
            assertThat(denied.getResponse().getStatus()).isEqualTo(409);
            assertThat(body(denied).path("errorCode").asString()).isEqualTo("VERSUS_CONFLICT");
        }
        var state = data(owner(get(manager + "/state")), 200);
        assertThat(state.path("status").asString()).isEqualTo("READY");
        assertThat(state.path("lobbyOpen").asBoolean()).isFalse();
        assertThat(state.path("controlVersion").asLong()).isZero();
        assertThat(countFor(game, "versus_options")).isZero();
        assertThat(countFor(game, "versus_matches")).isZero();
    }

    @Test
    void ignoresLegacyCandidatesAtWorldCupCreation() throws Exception {
        String game = newWorldCup(Map.of("mode", "WORLD_CUP", "candidates", List.of("One", "Two")));
        var config = data(owner(get(managerPath(game) + "/config")), 200);
        assertThat(config.path("candidates").isArray()).isTrue();
        assertThat(config.path("candidates").size()).isZero();
        assertThat(countFor(game, "versus_options")).isZero();
    }

    @Test
    void requiresCompleteConfigurationAndLocksTheDraftAtLobbyOpen() throws Exception {
        data(owner(post(MANAGE), Map.of("type", "VERSUS", "title", "Missing config")), 400);
        var content = newBalance(Map.of("mode", "BALANCE"));
        var game = managerPath(content);
        var replacement = Map.of("expectedControlVersion", 0, "mode", "BALANCE",
                "questions", List.of(Map.of("question", "  New question  ", "a", "  Left ", "b", " Right  ")));
        assertThat(data(owner(put(game + "/config"), replacement), 200).path("questions").get(0)
                .path("question").asString()).isEqualTo("New question");
        data(owner(put(game + "/config"), Map.of("expectedControlVersion", 1, "mode", "WORLD_CUP",
                "candidates", List.of("One", "Two"))), 400);
        data(owner(put(game + "/config"), Map.of("expectedControlVersion", 1, "mode", "BALANCE",
                "questions", List.of(Map.of("question", "Partial", "a", "Left", "b", "Right"),
                        Map.of("question", "Invalid", "a", "Left", "b", " Left ")))), 400);
        var retained = data(owner(get(game + "/config")), 200);
        assertThat(retained.path("controlVersion").asLong()).isEqualTo(1);
        assertThat(retained.path("questions").size()).isEqualTo(1);
        assertThat(retained.path("questions").get(0).path("question").asString()).isEqualTo("New question");
        assertThat(countFor(content, "versus_matches")).isEqualTo(1);
        assertThat(countFor(content, "versus_options")).isEqualTo(2);
        action(content, Action.OPEN_LOBBY, 1, null, 200);
        data(owner(put(MANAGE + "/" + content), Map.of("title", "Locked title")), 409);
        action(content, Action.CANCEL_LOBBY, 2, null, 200);
        data(owner(put(MANAGE + "/" + content), Map.of("title", "Editable title")), 200);
    }

    @Test
    void requiresInvitationNamesInSingleBatchAndUpdateRequests() throws Exception {
        for (String type : List.of("DRAW", "MESSAGE", "VERSUS")) {
            String game = type.equals("VERSUS") ? balance()
                    : data(owner(post(MANAGE), Map.of("type", type, "title", "Legacy")), 200).path("code").asString();
            var validInvite = invite(game, "Guest");
            String invites = MANAGE + "/" + game + "/invitation-codes";
            for (int input = 0; input < 4; input++) {
                var request = mapper.createObjectNode().put("code", freshCode()).put("allowedDrawCount", 1);
                switch (input) {
                    case 1 -> request.putNull("name");
                    case 2 -> request.put("name", "");
                    case 3 -> request.put("name", " \t ");
                    default -> { }
                }
                var batch = mapper.createObjectNode();
                batch.putArray("invitationCodes").add(request);
                var update = request.deepCopy().put("active", true);
                update.remove("code");
                var operations = List.of(owner(post(invites), request), owner(post(invites + "/batch"), batch),
                        owner(put(invites + "/" + validInvite.id()), update));
                for (var operation : operations) {
                    var result = execute(operation);
                    assertThat(result.getResponse().getStatus()).isEqualTo(400);
                    assertThat(body(result).path("fieldErrors").propertyNames()).anyMatch(field -> field.endsWith("name"));
                }
            }
        }
    }

    @Test
    void refusesToOpenWhenAnAssignmentIsMissing() throws Exception {
        String game = balance();
        var guest = invite(game, "Guest");
        jdbc.update("delete from versus_match_options where ordinal=1 and content_id=(select id from contents where code=?)", game);
        action(game, Action.OPEN_LOBBY, 1, null, 200);
        subscribe(game, guest.code(), 200);
        action(game, Action.START, 2, null, 409);
        var state = data(owner(get(managerPath(game) + "/state")), 200);
        assertThat(state.path("schedule").get(0).path("phase").asString()).isEqualTo("PENDING");
        assertThat(state.path("controlVersion").asLong()).isEqualTo(2);
    }

    @Test
    void chatCursorStaysWithTheOriginalAssignmentAfterAVoteChanges() throws Exception {
        String game = balance();
        var guest = invite(game, "Guest");
        String match = start(game, guest);
        vote(game, guest.code(), match, "A", 0, UUID.randomUUID().toString(), 200);
        for (int i = 0; i < 31; i++) {
            chat(game, guest.code(), match, UUID.randomUUID().toString(), 200);
            now.set(now.get().plusSeconds(3));
        }
        vote(game, guest.code(), match, "B", 1, UUID.randomUUID().toString(), 200);
        action(game, Action.CLOSE, 3, match, 200);
        action(game, Action.COMPLETE, 4, null, 200);
        String path = playerPath(game) + "/matches/" + match + "/chats";
        var first = data(player(get(path).param("side", "A"), guest.code()), 200);
        assertThat(first.path("items").size()).isEqualTo(20);
        String cursor = first.path("nextCursor").asString();
        assertThat(data(player(get(path).param("side", "A").param("cursor", cursor), guest.code()), 200)
                .path("items").size()).isEqualTo(11);
        assertThat(data(player(get(path).param("side", "B"), guest.code()), 200).path("items").size()).isZero();
        data(player(get(path).param("side", "B").param("cursor", cursor), guest.code()), 404);
    }

    @Test
    void participantStreamsSharePublicQueriesAndKeepVoteMetadataPrivate(TestReporter reporter) throws Exception {
        String game = newBalance(Map.of("mode", "BALANCE"));
        data(owner(put(managerPath(game) + "/config"), Map.of("mode", "BALANCE", "expectedControlVersion", 0,
                "questions", List.of(Map.of("question", "First?", "a", "Left", "b", "Right"),
                        Map.of("question", "Second?", "a", "Up", "b", "Down")))), 200);
        var author = invite(game, "Author");
        var reader = invite(game, "Reader");
        var outsider = invite(game, "Outsider");
        action(game, Action.OPEN_LOBBY, 1, null, 200);
        var originalAuthorStream = subscribe(game, author.code(), 200);
        var started = action(game, Action.START, 2, null, 200);
        String match = started.path("currentMatchCode").asString();
        participantFrame(originalAuthorStream, started.path("revision").asLong());
        var authorStream = subscribe(game, author.code(), 200);
        var readerStream = subscribe(game, reader.code(), 200);
        var secondTab = subscribe(game, reader.code(), 200);
        String statePath = playerPath(game) + "/state";
        String chatPath = playerPath(game) + "/matches/" + match + "/chats";
        var empty = data(player(get(statePath), reader.code()), 200);
        assertThat(empty.path("liveTally").path("noResponses").asBoolean()).isTrue();
        assertThat(empty.path("liveTally").path("aRatio").isNull()).isTrue();

        long contentId = contentRepository.findByCodeWithUser(game).orElseThrow().getId();
        long matchId = jdbc.queryForObject("select current_match_id from versus_games where content_id = ?", Long.class, contentId);
        Mockito.clearInvocations(versusRepository);
        String voteRequest = UUID.randomUUID().toString();
        var accepted = vote(game, author.code(), match, "A", 0, voteRequest, 200);
        long votedRevision = accepted.path("revision").asLong();
        var publicVote = participantFrame(readerStream, votedRevision);
        assertThat(participantFrame(secondTab, votedRevision)).isEqualTo(publicVote);
        var privateVote = participantFrame(authorStream, votedRevision);
        assertThat(participantFrame(originalAuthorStream, votedRevision)).isEqualTo(privateVote);
        assertThat(privateVote.path("lastRequestId").asString()).isEqualTo(voteRequest);
        assertThat(privateVote.path("side").asString()).isEqualTo("A");
        assertThat(publicVote.path("lastRequestId").isNull()).isTrue();
        assertThat(publicVote.path("side").isNull()).isTrue();
        assertThat(publicVote.path("voteVersion").asLong()).isZero();
        assertThat(publicVote.path("aLive").path("nicknames").get(0).asString()).isEqualTo("Author");
        assertThat(publicVote.path("liveTally").path("aRatio").asDouble()).isEqualTo(1.0);
        assertThat(publicVote.toString()).doesNotContain(voteRequest, author.code(), reader.code(), "invitationId", "controlVersion");
        Mockito.verify(versusRepository, times(1)).liveNicknames(matchId);
        Mockito.verify(versusRepository, times(1)).visibleChatCount(matchId);
        Mockito.verify(versusRepository, times(1)).participantChats(matchId, null, null, 20);
        Mockito.verify(versusRepository, times(2)).vote(matchId, reader.id());
        Mockito.verify(versusRepository, times(3)).vote(matchId, author.id()); // One command read and two SSE reads.
        reporter.publishEntry("refresh", "4 SSE subscriptions, 2 invitation codes, "
                + "1 liveNicknames + 1 visibleChatCount + 1 participantChats repository call");

        Mockito.clearInvocations(versusRepository);
        var posted = chat(game, author.code(), match, UUID.randomUUID().toString(), 200);
        String originalChat = posted.path("chatCode").asString();
        long chatRevision = posted.path("revision").asLong();
        var chatState = participantFrame(readerStream, chatRevision);
        participantFrame(authorStream, chatRevision);
        participantFrame(originalAuthorStream, chatRevision);
        participantFrame(secondTab, chatRevision);
        Mockito.verify(versusRepository, times(1)).liveNicknames(matchId);
        Mockito.verify(versusRepository, times(1)).visibleChatCount(matchId);
        Mockito.verify(versusRepository, times(1)).participantChats(matchId, null, null, 20);
        Mockito.verify(versusRepository, times(1)).authors(List.of(author.id()));
        reporter.publishEntry("refreshWithChat", "Same subscriptions, plus 1 shared authors lookup with one visible chat");
        reporter.publishEntry("sseSnapshot", participantFrame(subscribe(game, reader.code(), 200), chatRevision).toString());
        reporter.publishEntry("sseState", chatState.toString());
        reporter.publishEntry("rest", body(execute(player(get(statePath), reader.code()))).toString());
        reporter.publishEntry("history", body(execute(player(get(chatPath), reader.code()))).toString());

        long changed = vote(game, author.code(), match, "B", 1, UUID.randomUUID().toString(), 200).path("revision").asLong();
        var changedState = participantFrame(readerStream, changed);
        assertThat(changedState.path("aLive").path("count").asLong()).isZero();
        assertThat(changedState.path("bLive").path("count").asLong()).isOne();
        var item = changedState.path("chatWindow").path("items").get(0);
        assertThat(item.path("chatCode").asString()).isEqualTo(originalChat);
        assertThat(item.path("side").asString()).isEqualTo("A");
        long cancelled = vote(game, author.code(), match, null, 2, UUID.randomUUID().toString(), 200).path("revision").asLong();
        assertThat(participantFrame(readerStream, cancelled).path("liveTally").path("noResponses").asBoolean()).isTrue();
        vote(game, author.code(), match, "B", 3, UUID.randomUUID().toString(), 200);

        long closed = action(game, Action.CLOSE, 3, match, 200).path("revision").asLong();
        var finalState = participantFrame(readerStream, closed);
        assertThat(finalState.propertyNames()).doesNotContain("aLive", "bLive", "liveTally");
        assertThat(finalState.path("side").isNull()).isTrue();
        assertThat(finalState.path("lastRequestId").isNull()).isTrue();
        assertThat(finalState.path("voteVersion").asLong()).isZero();
        assertThat(finalState.path("finalTally").path("bCount").asLong()).isOne();
        assertThat(finalState.path("chatWindow").path("totalCount").asLong()).isOne();
        reporter.publishEntry("closedState", finalState.toString());

        long paused = action(game, Action.PAUSE, 4, match, 200).path("revision").asLong();
        assertThat(participantFrame(readerStream, paused).path("chatWindow").path("totalCount").asLong()).isOne();
        data(player(get(chatPath), outsider.code()), 409);
        data(player(get(chatPath), reader.code()), 200);
        action(game, Action.RESUME, 5, match, 200);
        var next = action(game, Action.NEXT, 6, match, 200);
        var nextState = participantFrame(readerStream, next.path("revision").asLong());
        assertThat(nextState.path("currentMatchCode").asString()).isNotEqualTo(match);
        assertThat(nextState.path("chatWindow").path("items").isEmpty()).isTrue();
        data(player(get(chatPath), reader.code()), 404);
    }

    @Test
    void participantChatCursorRecoversMissedMessagesAndInvalidatesOlderPages(TestReporter reporter) throws Exception {
        String game = balance();
        var first = invite(game, "First");
        var second = invite(game, "Second");
        var reader = invite(game, "Reader");
        String match = start(game, first);
        subscribe(game, second.code(), 200);
        var original = subscribe(game, reader.code(), 200);
        String readerState = playerPath(game) + "/state";
        String path = playerPath(game) + "/matches/" + match + "/chats";
        vote(game, first.code(), match, "A", 0, UUID.randomUUID().toString(), 200);
        vote(game, second.code(), match, "B", 0, UUID.randomUUID().toString(), 200);
        var oldest = chat(game, first.code(), match, UUID.randomUUID().toString(), 200);
        participantFrame(original, oldest.path("revision").asLong());
        streams.remove(original.getRequest().getAsyncContext());
        original.getRequest().getAsyncContext().complete();

        String body = "가".repeat(80);
        for (int i = 0; i < 26; i++) {
            now.set(now.get().plusSeconds(3));
            var ready = new CountDownLatch(2);
            var send = new CountDownLatch(1);
            try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
                var writes = new ArrayList<Future<JsonNode>>();
                for (var invitation : List.of(first, second)) {
                    writes.add(workers.submit(() -> {
                        ready.countDown();
                        await(send);
                        return data(player(json(post(path), Map.of("requestId", UUID.randomUUID(), "body", body)),
                                invitation.code()), 200);
                    }));
                }
                await(ready);
                send.countDown();
                for (var write : writes) {
                    write.get(5, TimeUnit.SECONDS);
                }
            }
        }

        var rest = data(player(get(readerState), reader.code()), 200);
        long revision = rest.path("revision").asLong();
        var window = rest.path("chatWindow");
        assertThat(window.path("items").size()).isEqualTo(20);
        assertThat(window.path("totalCount").asLong()).isEqualTo(53);
        var reconnected = subscribe(game, reader.code(), 200);
        assertThat(participantFrame(reconnected, revision)).isEqualTo(rest);
        var sse = reconnected.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(sse).contains("event:snapshot");
        reporter.publishEntry("snapshot", "UTF-8 MockMvc SSE frame: " + reconnected.getResponse().getContentAsByteArray().length
                + " bytes, 20/53 chats, 80 Korean characters per chat, 2 voters");

        String cursor = window.path("nextCursor").asString();
        var gap = data(player(get(path).param("cursor", cursor), reader.code()), 200);
        assertThat(gap.path("items").size()).isEqualTo(20);
        assertThat(gap.path("revision").asLong()).isEqualTo(revision);
        String tailCursor = gap.path("nextCursor").asString();
        var tail = data(player(get(path).param("cursor", tailCursor), reader.code()), 200);
        assertThat(tail.path("items").size()).isEqualTo(13);
        assertThat(tail.path("nextCursor").isNull()).isTrue();
        var codes = new ArrayList<String>();
        for (var page : List.of(window, gap, tail)) {
            page.path("items").forEach(chat -> codes.add(chat.path("chatCode").asString()));
        }
        assertThat(codes).hasSize(53).doesNotHaveDuplicates().endsWith(oldest.path("chatCode").asString());

        var atLimit = data(player(get(path).param("limit", "500"), reader.code()), 200);
        assertThat(atLimit.path("items").size()).isEqualTo(50);
        assertThat(data(player(get(path), reader.code()), 200).path("items")).isEqualTo(window.path("items"));
        data(player(get(path).param("limit", "0"), reader.code()), 400);
        data(player(get(path).param("cursor", UUID.randomUUID().toString()), reader.code()), 404);

        var sameTime = data(player(get(path).param("limit", "1"), reader.code()), 200);
        var following = data(player(get(path).param("limit", "1").param("cursor", sameTime.path("nextCursor").asString()),
                reader.code()), 200);
        var newer = sameTime.path("items").get(0);
        var older = following.path("items").get(0);
        assertThat(newer.path("createdAt")).isEqualTo(older.path("createdAt"));
        assertThat(newer.path("chatCode")).isNotEqualTo(older.path("chatCode"));
        assertThat(newer.path("side")).isNotEqualTo(older.path("side"));

        // Oldest authored chat drops outside the window. Remove that author from the visible vote names as well.
        vote(game, first.code(), match, null, 1, UUID.randomUUID().toString(), 200);
        var prior = data(player(get(readerState), reader.code()), 200);
        String oldCode = oldest.path("chatCode").asString();
        data(owner(patch(managerPath(game) + "/chats/" + oldCode), Map.of("hidden", true)), 200);
        long hideRevision = prior.path("revision").asLong() + 1;
        assertThat(participantFrame(reconnected, hideRevision).path("chatWindow").path("totalCount").asLong()).isEqualTo(52);
        var refreshed = data(player(get(path).param("cursor", tailCursor), reader.code()), 200);
        assertThat(refreshed.path("items").size()).isEqualTo(12);
        assertThat(refreshed.toString()).doesNotContain(oldCode);

        // The boundary remains usable if the exact message a client paged from was hidden.
        data(owner(patch(managerPath(game) + "/chats/" + tailCursor), Map.of("hidden", true)), 200);
        assertThat(data(player(get(path).param("cursor", tailCursor), reader.code()), 200).path("items"))
                .isEqualTo(refreshed.path("items"));

        // Approve one chat from an author absent from both the latest window and the live voter list.
        var historyOnly = invite(game, "History only");
        subscribe(game, historyOnly.code(), 200);
        vote(game, historyOnly.code(), match, "A", 0, UUID.randomUUID().toString(), 200);
        now.set(START.plusSeconds(1));
        String historical = chat(game, historyOnly.code(), match, UUID.randomUUID().toString(), 200).path("chatCode").asString();
        vote(game, historyOnly.code(), match, null, 1, UUID.randomUUID().toString(), 200);
        now.set(START.plusSeconds(90));
        var beforeRename = data(player(get(readerState), reader.code()), 200);
        long renamedRevision = beforeRename.path("revision").asLong() + 1;
        updateInvitation(game, historyOnly, "History renamed", true);
        assertThat(participantFrame(reconnected, renamedRevision).path("chatWindow")).isEqualTo(beforeRename.path("chatWindow"));
        var renamed = data(player(get(path).param("cursor", tailCursor), reader.code()), 200);
        assertThat(renamed.path("revision").asLong()).isEqualTo(renamedRevision);
        assertThat(renamed.toString()).contains(historical, "History renamed").doesNotContain("History only");
    }

    private JsonNode participantFrame(MvcResult stream, long revision) throws Exception {
        var frame = new AtomicReference<JsonNode>();
        waitFor(() -> {
            String content = stream.getResponse().getContentAsString(StandardCharsets.UTF_8);
            int end = content.lastIndexOf("\n\n");
            if (end < 0) {
                return false;
            }
            for (String event : content.substring(0, end).split("\n\n")) {
                if (!event.contains("\nid:" + revision + "\n")) {
                    continue;
                }
                for (String line : event.split("\n")) {
                    if (line.startsWith("data:")) {
                        frame.set(mapper.readTree(line.substring(5)));
                        return true;
                    }
                }
            }
            return false;
        });
        return frame.get();
    }

    @Test
    void verifiesWithoutAdmissionAndSeparatesTheScreensThroughCompletion() throws Exception {
        var game = balance();
        var guest = invite(game, "First name");
        var spectator = invite(game, "Spectator");
        assertThat(verify(game, guest.code()).path("detail").propertyNames())
                .containsExactlyInAnyOrder("mode", "status", "lobbyOpen", "nickname");
        assertThat(data(player(get(playerPath(game) + "/state"), guest.code()), 200).path("voteVersion").asLong()).isZero();
        subscribe(game, guest.code(), 409);
        action(game, Action.OPEN_LOBBY, 1, null, 200);
        action(game, Action.START, 2, null, 409);
        var first = subscribe(game, guest.code(), 200);
        var second = subscribe(game, guest.code(), 200);
        streams.remove(first.getRequest().getAsyncContext());
        first.getRequest().getAsyncContext().complete();
        String match = action(game, Action.START, 2, null, 200).path("currentMatchCode").asString();
        subscribe(game, spectator.code(), 200);
        String voteRequest = UUID.randomUUID().toString();
        vote(game, guest.code(), match, "A", 0, voteRequest, 200);
        vote(game, guest.code(), match, "A", 0, voteRequest, 200);
        String chatRequest = UUID.randomUUID().toString();
        String chat = chat(game, guest.code(), match, chatRequest, 200).path("chatCode").asString();
        assertThat(chat(game, guest.code(), match, chatRequest, 200).path("chatCode").asString()).isEqualTo(chat);
        assertThat(execute(player(json(post(playerPath(game) + "/matches/" + match + "/chats"),
                Map.of("requestId", UUID.randomUUID(), "body", "Later")), guest.code())).getResponse()
                .getHeader("Retry-After")).isEqualTo("3");

        var state = data(player(get(playerPath(game) + "/state"), guest.code()), 200);
        assertThat(state.path("voteVersion").asLong()).isEqualTo(1);
        assertThat(state.propertyNames()).doesNotContain("aRecentChats", "controlVersion", "schedule", "finalTally");
        var other = data(player(get(playerPath(game) + "/state"), spectator.code()), 200);
        assertThat(other.path("voteVersion").asLong()).isZero();
        var host = data(owner(get(managerPath(game) + "/state")), 200);
        assertThat(host.propertyNames()).doesNotContain("aLive", "aRecentChats", "side", "lastRequestId");
        var main = data(owner(get(managerPath(game) + "/main")), 200);
        assertThat(main.path("aLive").path("count").asInt()).isEqualTo(1);
        assertThat(main.path("aRecentChats").get(0).path("nickname").asString()).isEqualTo("First name");
        assertThat(main.propertyNames()).doesNotContain("side", "lastRequestId", "controlVersion");
        data(get(managerPath(game) + "/main"), 401);

        vote(game, guest.code(), match, null, 1, UUID.randomUUID().toString(), 200);
        vote(game, guest.code(), match, "A", 0, voteRequest, 409);
        vote(game, guest.code(), match, "B", 2, UUID.randomUUID().toString(), 200);
        updateInvitation(game, guest, "Renamed", false);
        data(player(get(playerPath(game) + "/state"), guest.code()), 400);
        main = data(owner(get(managerPath(game) + "/main")), 200);
        assertThat(main.path("aRecentChats").get(0).path("nickname").asString()).isEqualTo("Renamed");
        assertThat(main.path("bLive").path("count").asLong()).isEqualTo(1);
        data(owner(delete(MANAGE + "/" + game + "/invitation-codes/" + guest.id())), 200);
        data(player(get(playerPath(game) + "/state"), guest.code()), 404);
        action(game, Action.CLOSE, 3, match, 200);
        assertThat(voteCount(game)).isZero();
        assertThat(data(owner(get(managerPath(game) + "/main")), 200).path("finalTally").path("bCount").asLong()).isEqualTo(1);
        action(game, Action.COMPLETE, 4, null, 200);
        var results = data(player(get(playerPath(game) + "/results"), spectator.code()), 200);
        assertThat(results.path("matches").size()).isEqualTo(1);
        assertThat(results.path("matches").get(0).propertyNames()).doesNotContain("nicknames", "side");
        data(player(get(playerPath(game) + "/results"), guest.code()), 404);
        assertThat(data(player(get(playerPath(game) + "/matches/" + match + "/chats").param("side", "A"),
                spectator.code()), 200).path("items").size()).isEqualTo(1);
        data(owner(patch(managerPath(game) + "/chats/" + chat), Map.of("hidden", true)), 200);
        assertThat(data(player(get(playerPath(game) + "/matches/" + match + "/chats").param("side", "A"),
                spectator.code()), 200).path("items").isEmpty()).isTrue();
        data(owner(delete(MANAGE + "/" + game)), 200);
        data(player(get(playerPath(game) + "/results"), spectator.code()), 404);
    }

    @Test
    void restoresPausedAdmissionAndCompletesAtTheDeadlineBeforeIdempotentPurge() throws Exception {
        String game = balance();
        var guest = invite(game, "Guest");
        var outsider = invite(game, "Outsider");
        action(game, Action.OPEN_LOBBY, 1, null, 200);
        var originalStream = subscribe(game, guest.code(), 200);
        String match = action(game, Action.START, 2, null, 200).path("currentMatchCode").asString();
        vote(game, guest.code(), match, "A", 0, UUID.randomUUID().toString(), 200);
        String chatRequest = UUID.randomUUID().toString();
        chat(game, guest.code(), match, chatRequest, 200);
        now.set(START.plus(Duration.ofHours(24)).minusSeconds(1));
        assertThat(data(owner(get(managerPath(game) + "/state")), 200).path("status").asString()).isEqualTo("IN_PROGRESS");
        now.set(START.plus(Duration.ofHours(24)));
        vote(game, guest.code(), match, "B", 1, UUID.randomUUID().toString(), 409);
        assertThat(data(owner(get(managerPath(game) + "/state")), 200).path("status").asString()).isEqualTo("PAUSED");
        streams.remove(originalStream.getRequest().getAsyncContext());
        originalStream.getRequest().getAsyncContext().complete();
        subscribe(game, outsider.code(), 409);
        data(player(get(playerPath(game) + "/state"), outsider.code()), 409);
        var resumedStream = subscribe(game, guest.code(), 200);
        assertThat(resumedStream.getResponse().getContentAsString()).contains("event:snapshot");
        assertThat(data(player(get(playerPath(game) + "/state"), guest.code()), 200)
                .path("voteVersion").asLong()).isEqualTo(1);

        now.set(START.plus(Duration.ofDays(31)).minusSeconds(1));
        job.reconcile();
        assertThat(voteCount(game)).isOne();
        now.set(START.plus(Duration.ofDays(31)));
        job.reconcile();
        assertThat(voteCount(game)).isZero();
        waitFor(() -> asyncCompleted(resumedStream));
        assertThat(lastEvent(resumedStream).path("status").asString()).isEqualTo("COMPLETED");
        assertThat(lastEvent(resumedStream).has("match")).isFalse();
        assertThat(data(player(get(playerPath(game) + "/state"), outsider.code()), 200).path("status").asString())
                .isEqualTo("COMPLETED");
        subscribe(game, guest.code(), 409);
        var schedule = data(owner(get(managerPath(game) + "/state")), 200).path("schedule");
        assertThat(schedule.get(0).path("phase").asString()).isEqualTo("VOID");
        assertThat(schedule.get(0).path("voteMatchCount").asInt()).isOne();
        var completed = data(player(get(playerPath(game) + "/results"), guest.code()), 200);
        assertThat(OffsetDateTime.parse(completed.path("completedAt").asString()).toInstant())
                .isEqualTo(START.plus(Duration.ofDays(31)));
        assertThat(completed.path("matches").isEmpty()).isTrue();
        assertThat(data(player(get(playerPath(game) + "/chats/receipts/" + chatRequest), guest.code()), 200)
                .path("accepted").asBoolean()).isTrue();
        assertThat(data(player(get(playerPath(game) + "/chats/receipts/" + chatRequest), outsider.code()), 200)
                .path("accepted").asBoolean()).isFalse();
        data(player(get(playerPath(game) + "/matches/" + match + "/chats").param("side", "A"), guest.code()), 404);
        now.set(OffsetDateTime.parse(completed.path("expiresAt").asString()).toInstant());
        job.reconcile();
        job.reconcile();
        data(player(get(playerPath(game) + "/results"), guest.code()), 410);
        assertThat(countFor(game, "versus_options")).isZero();
        assertThat(countFor(game, "versus_match_options")).isZero();
        assertThat(countFor(game, "versus_matches")).isZero();
        assertThat(countFor(game, "versus_chats")).isZero();
        assertThat(countFor(game, "versus_admissions")).isZero();
        assertThat(data(owner(get(managerPath(game) + "/state")), 200).path("status").asString()).isEqualTo("COMPLETED");
    }

    @Test
    void dedicatedVerificationReconcilesBothOverdueTransitionsBeforeReturningStatus() throws Exception {
        String game = balance();
        var guest = invite(game, "Guest");
        action(game, Action.OPEN_LOBBY, 1, null, 200);
        var stream = subscribe(game, guest.code(), 200);
        action(game, Action.START, 2, null, 200);
        streams.remove(stream.getRequest().getAsyncContext());
        stream.getRequest().getAsyncContext().complete();

        now.set(START.plus(Duration.ofDays(91)));
        assertThat(data(verifyRequest(playerPath(game), guest.code()), 200).path("detail").path("status").asString())
                .isEqualTo("COMPLETED");
        var state = data(owner(get(managerPath(game) + "/state")), 200);
        assertThat(state.path("status").asString()).isEqualTo("COMPLETED");
        assertThat(state.path("controlVersion").asLong()).isEqualTo(5);
        assertThat(OffsetDateTime.parse(state.path("completedAt").asString()).toInstant())
                .isEqualTo(START.plus(Duration.ofDays(31)));
    }

    @Test
    void deliversACommitDuringSubscriptionAndClosesStreamsAfterRevocation() throws Exception {
        String game = balance();
        var guest = invite(game, "Guest");
        action(game, Action.OPEN_LOBBY, 1, null, 200);
        CountDownLatch initialRead = new CountDownLatch(1);
        CountDownLatch finishInitialization = new CountDownLatch(1);
        doAnswer(call -> {
            Object snapshot = call.callRealMethod();
            initialRead.countDown();
            await(finishInitialization);
            return snapshot;
        }).when(queries).initialParticipantSnapshot(any(Viewer.class));

        MvcResult stream;
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var opening = executor.submit(() -> subscribe(game, guest.code(), 200));
            try {
                await(initialRead);
                data(owner(put(managerPath(game) + "/chat-settings"),
                        Map.of("enabled", false, "expectedControlVersion", 2)), 200);
            } finally {
                finishInitialization.countDown();
            }
            stream = opening.get(5, TimeUnit.SECONDS);
        }
        waitFor(() -> stream.getResponse().getContentAsString().contains("event:state"));
        assertThat(stream.getResponse().getContentAsString()).contains("event:snapshot", "\"chatEnabled\":false");
        assertThat(stream.getResponse().getContentAsString()).doesNotContain("aLive", "controlVersion", "schedule");

        updateInvitation(game, guest, "Guest", false);
        waitFor(() -> asyncCompleted(stream));
        data(player(get(playerPath(game) + "/state"), guest.code()), 400);
        updateInvitation(game, guest, "Guest", true);
        var newStream = subscribe(game, guest.code(), 200);
        action(game, Action.START, 3, null, 200);
        data(owner(delete(MANAGE + "/" + game)), 200);
        waitFor(() -> asyncCompleted(newStream));
    }

    @Test
    void heartbeatRevalidatesExpiryWithNoGameWrites() throws Exception {
        String game = balance();
        String code = freshCode();
        data(owner(post(MANAGE + "/" + game + "/invitation-codes"), Map.of("code", code, "name", "Guest",
                "expiresAt", START.plusSeconds(5).toString())), 200);
        action(game, Action.OPEN_LOBBY, 1, null, 200);
        var stream = subscribe(game, code, 200);
        jdbc.update("""
                update versus_games set chat_enabled=false, revision=revision+1
                where content_id=(select id from contents where code=?)
                """, game);
        eventService.heartbeat();
        waitFor(() -> stream.getResponse().getContentAsString().contains("event:state"));
        assertThat(stream.getResponse().getContentAsString()).contains("\"chatEnabled\":false");
        now.set(START.plusSeconds(5));
        eventService.heartbeat();
        waitFor(() -> asyncCompleted(stream));
        action(game, Action.START, 2, null, 409);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void purgesOnTheCalendarAnniversaryOfLeapDay(boolean scheduled) throws Exception {
        now.set(Instant.parse("2028-02-29T13:00:00Z"));
        String game = balance();
        var guest = invite(game, "Guest");
        String match = start(game, guest);
        action(game, Action.CLOSE, 3, match, 200);
        action(game, Action.COMPLETE, 4, null, 200);
        var results = managerPath(game) + "/results";
        now.set(Instant.parse("2030-02-28T12:59:59Z"));
        if (scheduled) {
            job.reconcile();
        }
        var retained = data(owner(get(results)), 200);
        assertThat(OffsetDateTime.parse(retained.path("expiresAt").asString()).toInstant())
                .isEqualTo(Instant.parse("2030-02-28T13:00:00Z"));
        assertThat(countFor(game, "versus_matches")).isOne();
        now.set(Instant.parse("2030-02-28T13:00:00Z"));
        if (scheduled) {
            job.reconcile();
            assertThat(countFor(game, "versus_matches")).isZero();
        }
        data(owner(get(results)), 410);
        assertThat(countFor(game, "versus_matches")).isZero();
    }

    @Test
    void longLivedStreamsLeaveConnectionsAvailableForRestRequests() throws Exception {
        String game = balance();
        var guest = invite(game, "Guest");
        action(game, Action.OPEN_LOBBY, 1, null, 200);
        for (int tab = 0; tab < 12; tab++) {
            subscribe(game, guest.code(), 200);
        }
        action(game, Action.START, 2, null, 200);
        data(player(get(playerPath(game) + "/state"), guest.code()), 200);
    }

    private boolean asyncCompleted(MvcResult result) {
        try {
            result.getAsyncResult(0);
            return true;
        } catch (IllegalStateException pending) {
            return false;
        }
    }

    private void waitFor(Callable<Boolean> condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.call() && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertThat(condition.call()).isTrue();
    }

    @Test
    void balanceUsesTheSameQuestionProgressInTheScheduleAndCurrentMatch() throws Exception {
        String game = newBalance(Map.of("mode", "BALANCE"));
        data(owner(put(managerPath(game) + "/config"), Map.of("mode", "BALANCE", "expectedControlVersion", 0,
                "questions", List.of(Map.of("question", "First?", "a", "Left", "b", "Right"),
                        Map.of("question", "Second?", "a", "Up", "b", "Down")))), 200);
        var guest = invite(game, "Guest");
        String first = start(game, guest);
        action(game, Action.CLOSE, 3, first, 200);
        action(game, Action.NEXT, 4, first, 200);

        var schedule = data(owner(get(managerPath(game) + "/state")), 200).path("schedule");
        var current = data(owner(get(managerPath(game) + "/main")), 200).path("match");
        assertThat(current).isEqualTo(schedule.get(1));
        assertThat(current.path("slotNumber").asInt()).isEqualTo(2);
        assertThat(current.path("slotCount").asInt()).isEqualTo(2);
        assertThat(current.path("voteNumber").asInt()).isEqualTo(2);
        assertThat(current.path("voteMatchCount").asInt()).isEqualTo(2);
        assertThat(current.path("question").asString()).isEqualTo("Second?");
        assertThat(current.path("a").asString()).isEqualTo("Up");
        assertThat(current.path("b").asString()).isEqualTo("Down");
    }

    @Test
    void persistsWorldCupBracketAndRequiresAWinningVote() throws Exception {
        String game = newWorldCup(Map.of("mode", "WORLD_CUP"));
        var candidates = List.of("C1", "C1", "C3", "C4", "C5");
        var saved = data(owner(put(managerPath(game) + "/config"), Map.of("mode", "WORLD_CUP",
                "expectedControlVersion", 0, "candidates", candidates)), 200);
        assertThat(saved.path("controlVersion").asLong()).isEqualTo(1);
        assertThat(saved.path("candidates").valueStream().map(JsonNode::asString)).containsExactlyElementsOf(candidates);
        assertThat(data(owner(get(managerPath(game) + "/config")), 200).path("candidates"))
                .isEqualTo(saved.path("candidates"));
        var guest = invite(game, "Guest");
        String currentMatch = start(game, guest);
        var schedule = data(owner(get(managerPath(game) + "/state")), 200).path("schedule");
        assertThat(schedule.size()).isEqualTo(7);
        assertThat(schedule).isEqualTo(data(owner(get(managerPath(game) + "/state")), 200).path("schedule"));
        var first = data(player(get(playerPath(game) + "/state"), guest.code()), 200).path("match");
        assertThat(first.path("voteNumber").asInt()).isEqualTo(1);
        assertThat(first.path("voteMatchCount").asInt()).isEqualTo(1);
        assertThat(first.path("slotCount").asInt()).isEqualTo(4);
        assertThat(first).isEqualTo(schedule.get(first.path("slotNumber").asInt() - 1));
        var byes = schedule.valueStream().filter(match -> match.path("phase").asString().equals("BYE")).toList();
        assertThat(byes).hasSize(3).allSatisfy(bye -> {
            assertThat(bye.has("voteNumber")).isFalse();
            assertThat(bye.path("voteMatchCount").asInt()).isOne();
            assertThat(bye.path("slotCount").asInt()).isEqualTo(4);
            assertThat(bye.has("a")).isTrue();
            assertThat(bye.has("b")).isFalse();
        });
        action(game, Action.CLOSE, 3, currentMatch, 409);
        long version = 3;
        int nextOrdinal = (first.path("slotNumber").asInt() - 1) % 2;
        for (int i = 0; i < 4; i++) {
            String side = i == 0 && nextOrdinal == 0 ? "B" : "A";
            vote(game, guest.code(), currentMatch, side, 0, UUID.randomUUID().toString(), 200);
            action(game, Action.CLOSE, version++, currentMatch, 200);
            if (i == 0) {
                boolean advancedToOtherSide = Boolean.TRUE.equals(jdbc.queryForObject("""
                        select exists (
                            select 1 from versus_matches source
                            join versus_match_options original on original.match_id=source.id
                                and original.option_id=source.winner_id
                            join versus_matches target on target.content_id=source.content_id
                                and target.round_no=source.round_no/2 and target.slot_no=source.slot_no/2
                            join versus_match_options advanced on advanced.match_id=target.id
                                and advanced.option_id=source.winner_id
                            where source.code=? and advanced.ordinal=? and original.ordinal<>advanced.ordinal
                                and advanced.vote_count is null
                        )
                        """, Boolean.class, UUID.fromString(currentMatch), nextOrdinal));
                assertThat(advancedToOtherSide).isTrue();
            }
            if (i < 3) {
                currentMatch = action(game, Action.NEXT, version++, currentMatch, 200).path("currentMatchCode").asString();
            }
        }
        action(game, Action.COMPLETE, version, currentMatch, 200);
        var results = data(owner(get(managerPath(game) + "/results")), 200);
        assertThat(results.path("matches").size()).isEqualTo(7);
        assertThat(results.path("champion").asString()).startsWith("C");
        data(owner(delete(MANAGE + "/" + game)), 200);
        now.set(OffsetDateTime.parse(results.path("expiresAt").asString()).toInstant());
        job.reconcile();
        job.reconcile();
        assertThat(countFor(game, "versus_match_options")).isZero();
        assertThat(countFor(game, "versus_matches")).isZero();
    }

    @Test
    void publishesOpenApiPathsAndVerifyDiscriminator() throws Exception {
        var openApi = body(execute(get("/v3/api-docs")));
        assertThat(openApi.path("paths").path(MANAGE + "/{contentCode}/versus/actions")
                .path("post").path("operationId").asString()).isEqualTo("controlVersusGame");
        var verify = openApi.path("paths").path(PUBLIC + "/{contentCode}/versus/verify").path("post");
        assertThat(verify.path("operationId").asString()).isEqualTo("verifyVersusInvitation");
        assertThat(verify.path("requestBody").path("content").path("application/json").path("schema")
                .path("$ref").asString()).endsWith("/InvitationAccessRequest");
        assertThat(verify.path("responses").propertyNames()).contains("200", "400", "404", "429");
        assertThat(verify.path("responses").path("429").path("headers").has("Retry-After")).isTrue();
        var schemas = openApi.path("components").path("schemas");
        assertThat(schemas.path("InvitationVerifyResponse").path("discriminator").path("mapping").propertyNames())
                .containsExactlyInAnyOrder("DRAW", "MESSAGE", "VERSUS");
        assertThat(schemas.path("HostState").path("properties").path("moderationChats")
                .path("items").path("$ref").asString()).endsWith("/ModerationChat");
        assertThat(schemas.path("ModerationChat").path("properties").propertyNames())
                .containsExactlyInAnyOrder("chatCode", "nickname", "body", "createdAt");
        for (String state : List.of("ParticipantState", "MainState")) {
            assertThat(schemas.path(state).path("properties").propertyNames()).doesNotContain("moderationChats");
        }
        var create = schemas.path("ManagerContentCreateRequest").path("properties").path("detail");
        assertThat(create.path("$ref").asString()).endsWith("/CreateConfig");
        assertThat(schemas.path("CreateConfig").path("properties").propertyNames())
                .containsExactly("mode");
        assertThat(create.path("example").path("mode").asString()).isEqualTo("BALANCE");
        assertThat(create.path("example").propertyNames()).containsExactly("mode");
        var paths = openApi.path("paths");
        String config = MANAGE + "/{contentCode}/versus/config";
        var updateConfig = paths.path(config).path("put").path("requestBody").path("content")
                .path("application/json").path("schema");
        assertThat(updateConfig.path("$ref").asString()).endsWith("/ConfigUpdate");
        assertThat(schemas.path("ConfigUpdate").path("properties").path("candidates").path("type").asString())
                .isEqualTo("array");
        assertThat(schemas.path("ConfigUpdate").path("properties").path("questions").path("items")
                .path("$ref").asString()).endsWith("/Question");
        assertThat(schemas.path("Question").path("properties").propertyNames())
                .containsExactlyInAnyOrder("question", "a", "b");
        String participant = PUBLIC + "/{contentCode}/versus";
        var event = paths.path(participant + "/events").path("get");
        assertThat(event.path("description").asString()).contains("대기 취소", "snapshot");
        assertThat(event.path("responses").path("409").path("content").has("application/json")).isTrue();
        assertThat(event.path("responses").path("200").path("content").has("text/event-stream")).isTrue();
        var chatResource = paths.path(participant + "/matches/{matchCode}/chats");
        var chatRead = chatResource.path("get");
        assertThat(chatRead.path("operationId").asString()).isEqualTo("getVersusParticipantChats");
        assertThat(chatRead.path("parameters").valueStream()
                .filter(parameter -> parameter.path("in").asString().equals("query"))
                .map(parameter -> parameter.path("name").asString()).toList())
                .containsExactlyInAnyOrder("side", "cursor", "limit");
        assertThat(schemas.path("ParticipantState").path("properties").propertyNames())
                .contains("liveTally", "aLive", "bLive", "chatWindow");
        var chat = chatResource.path("post").path("responses").path("429");
        var examples = chat.path("content").path("application/json").path("examples");
        assertThat(examples.propertyNames()).containsExactlyInAnyOrder("RATE_LIMIT_EXCEEDED", "VERSUS_CHAT_RATE_LIMIT");
        assertThat(examples.path("VERSUS_CHAT_RATE_LIMIT").path("value").path("fieldErrors").has("retryAt")).isTrue();
        for (var operation : List.of(event, paths.path(participant + "/state").path("get"),
                chatRead, chatResource.path("post"),
                paths.path(PUBLIC + "/{contentCode}/verify").path("post"),
                paths.path(PUBLIC + "/{contentCode}").path("get"))) {
            assertThat(operation.path("responses").path("429").path("headers").has("Retry-After")).isTrue();
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "LUCKYDROP_VERSUS_TEST_POSTGRES_URL", matches = ".+")
    void serializesCloseAndVoteInBothOrdersAndRollsBackAForcedFailure() throws Exception {
        String voteFirst = balance();
        var firstGuest = invite(voteFirst, "First");
        var firstMatch = start(voteFirst, firstGuest);
        var voteFirstWait = lockedRace(voteFirst,
                () -> vote(voteFirst, firstGuest.code(), firstMatch, "A", 0, UUID.randomUUID().toString(), 200),
                () -> action(voteFirst, Action.CLOSE, 3, firstMatch, 200));
        assertThat(voteCount(voteFirst)).isZero();
        assertThat(data(owner(get(managerPath(voteFirst) + "/main")), 200).path("finalTally").path("aCount").asLong())
                .isEqualTo(1);

        String closeFirst = balance();
        var secondGuest = invite(closeFirst, "Second");
        var secondMatch = start(closeFirst, secondGuest);
        var closeFirstWait = lockedRace(closeFirst, () -> action(closeFirst, Action.CLOSE, 3, secondMatch, 200),
                () -> vote(closeFirst, secondGuest.code(), secondMatch, "A", 0, UUID.randomUUID().toString(), 409));
        assertThat(voteCount(closeFirst)).isZero();
        assertThat(data(owner(get(managerPath(closeFirst) + "/main")), 200).path("finalTally").path("noResponses").asBoolean())
                .isTrue();

        String rollback = balance();
        var thirdGuest = invite(rollback, "Third");
        var thirdMatch = start(rollback, thirdGuest);
        vote(rollback, thirdGuest.code(), thirdMatch, "A", 0, UUID.randomUUID().toString(), 200);
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
            run(() -> action(rollback, Action.CLOSE, 3, thirdMatch, 200));
            assertThat(voteCount(rollback)).isZero();
            throw new IllegalStateException("forced rollback");
        })).hasMessage("forced rollback");
        assertThat(voteCount(rollback)).isOne();
        var recovered = data(player(get(playerPath(rollback) + "/state"), thirdGuest.code()), 200);
        assertThat(recovered.path("match").path("phase").asString()).isEqualTo("OPEN");
        assertThat(recovered.path("voteVersion").asLong()).isEqualTo(1);
        System.out.printf("PostgreSQL wait before release, then total blocked command time: vote-first %s ms, close-first %s ms%n",
                voteFirstWait, closeFirstWait);
    }

    private record LockWait(long databaseWait, long commandTime) {
    }

    private LockWait lockedRace(String contentCode, Callable<?> first, Callable<?> second) throws Exception {
        var firstCommand = new CountDownLatch(1);
        var secondConnected = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var backend = new AtomicLong();
        var elapsed = new AtomicLong();
        try (var executor = Executors.newFixedThreadPool(2)) {
            var firstResult = executor.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                jdbc.queryForObject("select id from contents where code=? for update", Long.class, contentCode);
                run(first);
                firstCommand.countDown();
                await(release, 30);
            }));
            long databaseWait;
            try {
                await(firstCommand);
                var secondResult = executor.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                    backend.set(jdbc.queryForObject("select pg_backend_pid()", Long.class));
                    long before = System.nanoTime();
                    secondConnected.countDown();
                    run(second);
                    elapsed.set(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - before));
                    if (status.isRollbackOnly()) {
                        status.setRollbackOnly();
                    }
                }));
                if (!secondConnected.await(8, TimeUnit.SECONDS)) {
                    secondResult.get(1, TimeUnit.SECONDS);
                    throw new AssertionError("Second PostgreSQL transaction did not obtain a backend");
                }
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                do {
                    if (secondResult.isDone()) {
                        secondResult.get();
                        throw new AssertionError("The racing command completed before the first transaction released its lock");
                    }
                    databaseWait = jdbc.queryForObject("""
                            select coalesce(max(extract(epoch from clock_timestamp() - waitstart) * 1000), 0)::bigint
                            from pg_locks where pid=? and not granted
                            """, Long.class, backend.get());
                    if (databaseWait >= 150) {
                        break;
                    }
                    Thread.sleep(15);
                } while (System.nanoTime() < deadline);
                assertThat(databaseWait).isGreaterThanOrEqualTo(150);
                release.countDown();
                firstResult.get(5, TimeUnit.SECONDS);
                secondResult.get(5, TimeUnit.SECONDS);
            } finally {
                release.countDown();
            }
            assertThat(elapsed.get()).isGreaterThanOrEqualTo(databaseWait);
            return new LockWait(databaseWait, elapsed.get());
        }
    }

    private static void await(CountDownLatch latch) {
        await(latch, 5);
    }

    private static void await(CountDownLatch latch, int seconds) {
        try {
            assertThat(latch.await(seconds, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(error);
        }
    }

    private static void run(Callable<?> call) {
        try {
            call.call();
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
    }

    private String balance() throws Exception {
        var code = newBalance(Map.of("mode", "BALANCE"));
        data(owner(put(managerPath(code) + "/config"), Map.of("mode", "BALANCE", "expectedControlVersion", 0,
                "questions", List.of(Map.of("question", "Which?", "a", "Left", "b", "Right")))), 200);
        return code;
    }

    private String newBalance(Map<String, ?> detail) throws Exception {
        return data(owner(post(MANAGE), Map.of("type", "VERSUS", "title", "Balance", "detail", detail)),
                200).path("code").asString();
    }

    private String newWorldCup(Map<String, ?> detail) throws Exception {
        return data(owner(post(MANAGE), Map.of("type", "VERSUS", "title", "Cup", "detail", detail)),
                200).path("code").asString();
    }

    private String start(String game, Invitation guest) throws Exception {
        action(game, Action.OPEN_LOBBY, 1, null, 200);
        subscribe(game, guest.code(), 200);
        return action(game, Action.START, 2, null, 200).path("currentMatchCode").asString();
    }

    private record Invitation(String code, long id) {
        @Override
        public String toString() {
            return "Invitation[id=" + id + "]";
        }
    }

    private Invitation invite(String game, String name) throws Exception {
        String code = freshCode();
        var response = data(owner(post(MANAGE + "/" + game + "/invitation-codes"),
                Map.of("code", code, "name", name, "allowedDrawCount", 1)), 200);
        return new Invitation(code, response.path("id").asLong());
    }

    private void updateInvitation(String game, Invitation invitation, String name, boolean active) throws Exception {
        data(owner(put(MANAGE + "/" + game + "/invitation-codes/" + invitation.id()),
                Map.of("name", name, "active", active)), 200);
    }

    private MockHttpServletRequestBuilder verifyRequest(String path, String code) {
        return json(post(path + "/verify"), Map.of("invitationCode", code));
    }

    private JsonNode verify(String game, String code) throws Exception {
        return data(verifyRequest(PUBLIC + "/" + game, code), 200);
    }

    private MvcResult subscribe(String game, String code, int status) throws Exception {
        var result = execute(player(get(playerPath(game) + "/events").accept(MediaType.TEXT_EVENT_STREAM), code));
        assertThat(result.getResponse().getStatus()).isEqualTo(status);
        if (status == 200) {
            assertThat(result.getRequest().isAsyncStarted()).isTrue();
            streams.add(result.getRequest().getAsyncContext());
        }
        return result;
    }

    private JsonNode action(String game, Action action, long version, String match, int status) throws Exception {
        var request = mapper.createObjectNode().put("action", action.name()).put("expectedControlVersion", version);
        if (match != null) {
            request.put("matchCode", match);
        }
        return data(owner(post(managerPath(game) + "/actions"), request), status);
    }

    private JsonNode vote(String game, String guest, String match, String side, long version, String request, int status)
            throws Exception {
        var body = mapper.createObjectNode().put("expectedVoteVersion", version).put("requestId", request);
        if (side == null) {
            body.putNull("side");
        } else {
            body.put("side", side);
        }
        return data(player(json(put(playerPath(game) + "/matches/" + match + "/vote"), body), guest), status);
    }

    private JsonNode chat(String game, String guest, String match, String request, int status) throws Exception {
        return data(player(json(post(playerPath(game) + "/matches/" + match + "/chats"),
                Map.of("requestId", request, "body", "Hello")), guest), status);
    }

    private String managerPath(String game) {
        return MANAGE + "/" + game + "/versus";
    }

    private String playerPath(String game) {
        return PUBLIC + "/" + game + "/versus";
    }

    private String freshCode() {
        return UUID.randomUUID().toString().toUpperCase(java.util.Locale.ROOT);
    }

    private String identityToken() {
        UUID subject = UUID.randomUUID();
        String credential = UUID.randomUUID().toString();
        if (PG_URL != null) {
            jdbc.update("insert into auth.users (id) values (?)", subject);
        }
        when(decoder.decode(credential)).thenReturn(Jwt.withTokenValue(credential).header("alg", "ES256")
                .subject(subject.toString()).build());
        return credential;
    }

    private MockHttpServletRequestBuilder owner(MockHttpServletRequestBuilder request) {
        return request.header("Authorization", "Bearer " + token);
    }

    private MockHttpServletRequestBuilder owner(MockHttpServletRequestBuilder request, Object content) {
        return owner(json(request, content));
    }

    private MockHttpServletRequestBuilder player(MockHttpServletRequestBuilder request, String guest) {
        return request.header(HEADER, guest);
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, Object content) {
        return request.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(content));
    }

    private MvcResult execute(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn();
    }

    private JsonNode data(MockHttpServletRequestBuilder request, int status) throws Exception {
        var result = execute(request);
        assertThat(result.getResponse().getStatus()).as("%s %s (%s)", result.getRequest().getMethod(),
                result.getRequest().getRequestURI(), body(result).path("errorCode").asString()).isEqualTo(status);
        return body(result).path("data");
    }

    private JsonNode body(MvcResult result) throws Exception {
        return mapper.readTree(result.getResponse().getContentAsString());
    }

    private long voteCount(String code) {
        return countFor(code, "versus_votes");
    }

    private long countFor(String code, String table) {
        return jdbc.queryForObject("select count(*) from " + table + " v join contents c on c.id=v.content_id where c.code=?",
                Long.class, code);
    }
}
