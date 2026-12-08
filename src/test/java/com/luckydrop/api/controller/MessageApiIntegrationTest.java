package com.luckydrop.api.controller;

import com.luckydrop.api.domain.content.repository.ContentRepository;
import com.luckydrop.api.domain.message.repository.MessageRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

@SpringBootTest(properties = {
        "SUPABASE_ISSUER_URI=http://127.0.0.1:1/auth/v1",
        "SUPABASE_SERVICE_ROLE_KEY=test-only"
})
@ActiveProfiles({"develop", "test"})
@AutoConfigureMockMvc
class MessageApiIntegrationTest {

    private static final Instant START = Instant.parse("2026-12-01T00:00:00Z");
    private static final Instant END = START.plusSeconds(60);
    private static final String INVITE = "T-010_AB";
    private static final String MANAGE = "/api/manage/contents";
    private static final String DRAW = "/api/draw/contents/";
    private static final String INVITATIONS = "/api/manage/invitation-codes";
    private static final String POSTGRES_URL = System.getenv("LUCKYDROP_MESSAGE_TEST_POSTGRES_URL");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        if (POSTGRES_URL != null) {
            if (!POSTGRES_URL.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/luckydrop_message_test")) {
                throw new IllegalArgumentException("Use a disposable loopback luckydrop_message_test database");
            }
            registry.add("spring.datasource.url", () -> POSTGRES_URL);
            registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
            registry.add("spring.datasource.username", () -> "postgres");
            registry.add("spring.datasource.password", () -> "");
            registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
            registry.add("spring.jpa.properties.hibernate.dialect", () -> "org.hibernate.dialect.PostgreSQLDialect");
        }
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ContentRepository contentRepository;

    @Autowired
    private MessageRepository messageRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @MockitoBean
    private Clock clock;

    private final AtomicReference<Instant> time = new AtomicReference<>();
    private String owner;

    @BeforeEach
    void setup() {
        time.set(START);
        when(clock.instant()).thenAnswer(call -> time.get());
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        owner = createIdentity();
    }

    @Test
    void periodIsOptionalWithInclusiveStartAndExclusiveEnd() throws Exception {
        String bounded = event("MESSAGEBOX", START, END);
        long invitation = invite(bounded, INVITE, 1, null);
        time.set(START.minusNanos(1));
        assertThat(detail(bounded).path("submissionStatus").asString()).isEqualTo("SCHEDULED");
        assertThat(data(ok(manageGet(bounded + "/messages/summary"))).path("drawState").asString())
                .isEqualTo("NOT_STARTED");
        assertError(send(bounded, "entry"), 400, "CONTENT_NOT_STARTED");
        assertError(managePost(bounded + "/messages/draw"), 400, "CONTENT_NOT_STARTED");
        assertThat(data(ok(access(bounded, INVITE))).path("submitted").asBoolean()).isFalse();
        assertThat(used(invitation)).isZero();

        time.set(START);
        assertThat(detail(bounded).path("submissionStatus").asString()).isEqualTo("OPEN");
        long messageId = data(ok(send(bounded, "entry"))).path("messageId").asLong();
        time.set(END.minusNanos(1));
        assertThat(data(ok(access(bounded, INVITE))).path("canRewrite").asBoolean()).isTrue();
        time.set(END);
        assertThat(detail(bounded).path("submissionStatus").asString()).isEqualTo("CLOSED");
        assertThat(data(ok(access(bounded, INVITE))).path("canRewrite").asBoolean()).isFalse();
        assertError(reset(bounded, messageId), 400, "CONTENT_EXPIRED");
        assertThat(data(ok(managePost(bounded + "/messages/draw"))).path("messageId").asLong())
                .isEqualTo(messageId);

        assertThat(detail(event("MESSAGEBOX", null, END)).path("submissionStatus").asString())
                .isEqualTo("CLOSED");
        assertThat(detail(event("MESSAGEBOX", START, null)).path("submissionStatus").asString())
                .isEqualTo("OPEN");
        assertThat(detail(event("MESSAGEBOX", null, null)).path("submissionStatus").asString())
                .isEqualTo("OPEN");
        MvcResult invalidPeriod = createContent("MESSAGEBOX", START, START, "Question");
        assertError(invalidPeriod, 400, "CONTENT_PERIOD_INVALID");
        assertThat(body(invalidPeriod).path("fieldErrors").has("endAt")).isTrue();
        MvcResult invalidQuestion = createContent("MESSAGEBOX", null, null, " ");
        assertError(invalidQuestion, 400, "VALIDATION_FAILED");
        assertThat(body(invalidQuestion).path("fieldErrors").has("description")).isTrue();
    }

    @Test
    void ownerSeesOnlyLiveMessagesAndParticipantCanResetWithTheCurrentId() throws Exception {
        String code = event("MESSAGEBOX", null, null);
        long invitationId = invite(code, " t-010_ab ", 1, null);
        JsonNode created = data(ok(send(code, "내 메시지 🧧")));
        long firstId = created.path("messageId").asLong();
        assertThat(created.size()).isEqualTo(3);
        assertThat(created.path("submitted").asBoolean()).isTrue();
        assertError(send(code, "duplicate"), 409, "MESSAGE_ALREADY_SUBMITTED");
        assertThat(used(invitationId)).isEqualTo(1);
        assertThat(lastUsedAt(invitationId)).isNotNull();

        String messagePath = code + "/messages/" + firstId;
        assertError(mvc.perform(get(MANAGE + "/" + messagePath)).andReturn(), 401, "UNAUTHORIZED");
        String visitor = createIdentity();
        assertError(mvc.perform(auth(get(MANAGE + "/" + messagePath), visitor)).andReturn(),
                404, "CONTENT_NOT_FOUND");
        assertThat(status(mvc.perform(auth(get(MANAGE + "/" + code), visitor)).andReturn())).isEqualTo(404);
        assertThat(data(ok(mvc.perform(auth(get(MANAGE), visitor)).andReturn())).isEmpty()).isTrue();
        assertThat(status(mvc.perform(auth(get(INVITATIONS).param("contentCode", code), visitor)).andReturn()))
                .isEqualTo(403);
        assertThat(status(mvc.perform(auth(get(INVITATIONS + "/" + invitationId), visitor)).andReturn()))
                .isEqualTo(403);
        String otherEvent = event("MESSAGEBOX", null, null);
        assertError(manageGet(otherEvent + "/messages/" + firstId), 404, "MESSAGE_NOT_FOUND");
        assertError(access(otherEvent, INVITE), 404, "CODE_NOT_FOUND");
        JsonNode managerMessage = data(ok(manageGet(messagePath)));
        assertThat(managerMessage.path("body").asString()).isEqualTo("내 메시지 🧧");
        assertThat(managerMessage.size()).isEqualTo(4);
        assertThat(managerMessage.path("drawn").asBoolean()).isFalse();
        assertThat(managerMessage.path("drawnAt").isNull()).isTrue();
        assertThat(data(ok(manageGet(code + "/messages"))).size()).isEqualTo(1);
        assertThat(data(ok(manageGet(code + "/messages/summary"))).path("unopenedCount").asLong()).isEqualTo(1);

        ok(manageDelete(messagePath));
        assertError(manageGet(messagePath), 404, "MESSAGE_NOT_FOUND");
        assertThat(data(ok(manageGet(code + "/messages"))).isEmpty()).isTrue();
        assertThat(data(ok(manageGet(code + "/messages/summary"))).path("receivedCount").asLong()).isZero();
        assertError(managePost(code + "/messages/draw"), 409, "NO_UNDRAWN_MESSAGE");
        assertThat(data(ok(access(code, "t-010_ab")))).isEqualTo(created);
        assertThat(used(invitationId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select body from messages where id = ?", String.class, firstId)).isNull();

        assertThat(data(ok(reset(code, firstId))).path("submitted").asBoolean()).isFalse();
        assertThat(used(invitationId)).isZero();
        assertThat(lastUsedAt(invitationId)).isNull();
        assertThat(jdbc.queryForObject("select count(*) from messages where id = ?", Long.class, firstId)).isZero();
        long secondId = data(ok(send(code, "fresh text"))).path("messageId").asLong();
        assertThat(secondId).isNotEqualTo(firstId);
        assertError(reset(code, firstId), 404, "MESSAGE_NOT_FOUND");

        JsonNode drawn = data(ok(managePost(code + "/messages/draw")));
        assertThat(drawn.path("messageId").asLong()).isEqualTo(secondId);
        assertThat(drawn.path("drawn").asBoolean()).isTrue();
        assertThat(drawn.path("body").asString()).isEqualTo("fresh text");
        assertThat(data(ok(manageGet(code + "/messages/" + secondId)))).isEqualTo(drawn);
        assertThat(data(ok(access(code, INVITE))).path("canRewrite").asBoolean()).isFalse();
        assertError(reset(code, secondId), 409, "MESSAGE_ALREADY_DRAWN");
        assertError(manageDelete(code + "/messages/" + secondId), 409, "MESSAGE_ALREADY_DRAWN");
    }

    @Test
    void canonicalManagerPathsRequireOwnershipAndRemainUncached() throws Exception {
        String code = event("MESSAGEBOX", null, null);
        invite(code, INVITE, 1, null);
        long messageId = data(ok(send(code, "private body"))).path("messageId").asLong();
        String visitor = createIdentity();
        String summary = code + "/messages/summary";
        String draw = code + "/messages/draw";
        assertError(mvc.perform(get(MANAGE + "/" + summary)).andReturn(), 401, "UNAUTHORIZED");
        assertError(mvc.perform(auth(get(MANAGE + "/" + summary), visitor)).andReturn(), 404, "CONTENT_NOT_FOUND");
        assertError(mvc.perform(post(MANAGE + "/" + draw)).andReturn(), 401, "UNAUTHORIZED");
        assertError(mvc.perform(auth(post(MANAGE + "/" + draw), visitor)).andReturn(), 404, "CONTENT_NOT_FOUND");
        MvcResult result = ok(manageGet(summary));
        assertThat(result.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        assertThat(data(result).path("receivedCount").asLong()).isEqualTo(1);
        assertThat(data(ok(manageGet(code + "/messages/" + messageId))).path("messageId").asLong()).isEqualTo(messageId);
        MvcResult drawn = ok(managePost(draw));
        assertThat(drawn.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        assertThat(data(drawn).path("messageId").asLong()).isEqualTo(messageId);
        assertError(managePost(draw), 409, "NO_UNDRAWN_MESSAGE");
    }

    @Test
    void oldMessagePathsAreNotControllerMappings() throws Exception {
        String code = event("MESSAGEBOX", null, null);
        for (String path : List.of("/message-summary", "/message-draws")) {
            MvcResult result = path.endsWith("summary") ? manageGet(code + path) : managePost(code + path);
            assertThat(result.getHandler()).isNotInstanceOf(org.springframework.web.method.HandlerMethod.class);
        }
        for (String path : List.of("/message-access", "/my-message", "/my-message/reset")) {
            MvcResult result = participantPost(code + path, Map.of("invitationCode", INVITE));
            assertThat(result.getHandler()).isNotInstanceOf(org.springframework.web.method.HandlerMethod.class);
        }
    }

    @Test
    void participantPathsShareNormalizedInvitationAndCachePolicy() throws Exception {
        String code = event("MESSAGEBOX", null, null);
        invite(code, INVITE, 1, null);
        MvcResult verify = ok(access(code, " t-010_ab "));
        assertThat(verify.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        MvcResult submitted = ok(participantPost(code + "/messages", Map.of("invitationCode", " t-010_ab ", "body", "private")));
        assertThat(submitted.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        long id = data(submitted).path("messageId").asLong();
        MvcResult reset = ok(participantPost(code + "/messages/reset", Map.of("invitationCode", "t-010_ab", "messageId", id)));
        assertThat(reset.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        assertThat(data(ok(access(code, INVITE))).path("submitted").asBoolean()).isFalse();
    }

    @Test
    void participantPathsAndCodeVariantsShareRateLimit() throws Exception {
        String code = event("MESSAGEBOX", null, null);
        invite(code, INVITE, 1, null);
        for (int i = 0; i < 8; i++) ok(access(code, i % 2 == 0 ? INVITE : " t-010_ab "));
        assertError(participantPost(code + "/messages/reset", Map.of("invitationCode", "t-010_ab", "messageId", 999999L)),
                404, "MESSAGE_NOT_FOUND");
        ok(participantPost(code + "/messages", Map.of("invitationCode", " T-010_ab ", "body", "entry")));
        MvcResult limited = access(code, INVITE);
        assertError(limited, 429, "RATE_LIMIT_EXCEEDED");
        assertThat(limited.getResponse().getHeader(HttpHeaders.RETRY_AFTER)).isNotBlank();
    }

    @Test
    void invalidInvitationCodesAreRejected() throws Exception {
        String code = event("MESSAGEBOX", null, null);
        assertError(access(code, "x".repeat(101)), 400, "VALIDATION_FAILED");
        assertError(access(code, " "), 400, "VALIDATION_FAILED");
    }

    @Test
    void bodyValidationPreservesPlainTextAndRejectsNonScalarOrOversizedInput() throws Exception {
        String code = event("MESSAGEBOX", null, null);
        long invitation = invite(code, INVITE, 1, null);
        for (String body : List.of("", " \t\n\u00A0\uFEFF", "bad\0", "🧧".repeat(301))) {
            assertError(send(code, body), 400, "VALIDATION_FAILED");
        }
        String raw = """
                {"invitationCode":"T-010_AB","body":23}
                """;
        assertError(mvc.perform(json(post(DRAW + code + "/messages"), raw)).andReturn(),
                400, "VALIDATION_FAILED");
        assertError(mvc.perform(json(post(DRAW + code + "/messages"),
                        "{\"invitationCode\":\"T-010_AB\",\"body\":\"\\uD800\"}")).andReturn(),
                400, "VALIDATION_FAILED");
        assertThat(used(invitation)).isZero();
        String text = " <tag>" + "🧧".repeat(293) + "\n";
        long id = data(ok(send(code, text))).path("messageId").asLong();
        assertThat(data(ok(manageGet(code + "/messages/" + id))).path("body").asString()).isEqualTo(text);
    }

    @Test
    void messageInvitationAlwaysUsesOneAndPreservesUsage() throws Exception {
        String code = event("MESSAGEBOX", null, null);
        String[] counts = {"", ",\"allowedDrawCount\":null", ",\"allowedDrawCount\":0",
                ",\"allowedDrawCount\":-3", ",\"allowedDrawCount\":1", ",\"allowedDrawCount\":9"};
        for (int i = 0; i < counts.length; i++) {
            String request = "{\"contentCode\":\"" + code + "\",\"code\":\"C" + i + "\"" + counts[i] + "}";
            JsonNode created = data(ok(mvc.perform(auth(json(post(INVITATIONS), request), owner)).andReturn()));
            assertThat(created.path("allowedDrawCount").asInt()).isEqualTo(1);
            assertThat(jdbc.queryForObject("select allowed_draw_count from invitation_codes where id = ?", Integer.class,
                    created.path("id").asLong())).isEqualTo(1);
        }
        long id = invite(code, INVITE, 0, END);
        ok(send(code, "message"));
        for (String value : List.of("", ",\"allowedDrawCount\":null", ",\"allowedDrawCount\":-2", ",\"allowedDrawCount\":0", ",\"allowedDrawCount\":7")) {
            JsonNode updated = data(ok(mvc.perform(auth(json(put(INVITATIONS + "/" + id),
                    "{\"name\":\"guest\",\"active\":true" + value + "}"), owner)).andReturn()));
            assertThat(updated.path("allowedDrawCount").asInt()).isEqualTo(1);
            assertThat(updated.path("usedDrawCount").asInt()).isEqualTo(1);
            assertThat(Instant.parse(updated.path("expiresAt").asString())).isEqualTo(END);
            assertThat(used(id)).isEqualTo(1);
        }
        String invalidJsonType = "{\"contentCode\":\"" + code + "\",\"code\":\"BAD\",\"allowedDrawCount\":\"not-a-number\"}";
        assertError(mvc.perform(auth(json(post(INVITATIONS), invalidJsonType), owner)).andReturn(), 400, "VALIDATION_FAILED");
    }

    @Test
    void rewardInvitationValidationAndBatchBehaviorRemainUnchanged() throws Exception {
        for (String type : List.of("DRAW", "QUIZ")) {
            String code = event(type, START, START);
            String prefix = "{\"contentCode\":\"" + code + "\",\"code\":\"A\",\"name\":\"Guest\"";
            MvcResult missing = mvc.perform(auth(json(post(INVITATIONS), prefix + "}"), owner)).andReturn();
            assertError(missing, 400, "VALIDATION_FAILED");
            assertThat(body(missing).path("message").asString()).isEqualTo("허용 추첨 횟수를 입력해 주세요.");
            assertThat(body(missing).path("fieldErrors").path("allowedDrawCount").asString()).isEqualTo("허용 추첨 횟수를 입력해 주세요.");
            MvcResult negative = mvc.perform(auth(json(post(INVITATIONS), prefix + ",\"allowedDrawCount\":-1}"), owner)).andReturn();
            assertError(negative, 400, "VALIDATION_FAILED");
            assertThat(body(negative).path("message").asString()).isEqualTo("허용 추첨 횟수는 0 이상이어야 합니다.");
            assertThat(body(negative).path("fieldErrors").path("allowedDrawCount").asString()).isEqualTo("허용 추첨 횟수는 0 이상이어야 합니다.");
            long id = data(ok(mvc.perform(auth(json(post(INVITATIONS), prefix + ",\"allowedDrawCount\":3}"), owner)).andReturn())).path("id").asLong();
            assertThat(data(ok(manageInvitationGet(id))).path("allowedDrawCount").asInt()).isEqualTo(3);
            assertError(mvc.perform(auth(json(put(INVITATIONS + "/" + id), "{\"name\":\"Guest\",\"active\":true}"), owner)).andReturn(),
                    400, "INVITATION_CODE_ALLOWED_COUNT_REQUIRED");
            MvcResult negativeUpdate = mvc.perform(auth(json(put(INVITATIONS + "/" + id),
                    "{\"name\":\"Guest\",\"active\":true,\"allowedDrawCount\":-1}"), owner)).andReturn();
            assertError(negativeUpdate, 400, "VALIDATION_FAILED");
            assertThat(body(negativeUpdate).path("fieldErrors").path("allowedDrawCount").asString()).isEqualTo("허용 추첨 횟수는 0 이상이어야 합니다.");
            jdbc.update("update invitation_codes set used_draw_count = 2 where id = ?", id);
            MvcResult lowerResult = mvc.perform(auth(json(put(INVITATIONS + "/" + id),
                    "{\"name\":\"Guest\",\"active\":true,\"allowedDrawCount\":1}"), owner)).andReturn();
            if (POSTGRES_URL == null) {
                JsonNode lower = data(ok(lowerResult));
                assertThat(lower.path("allowedDrawCount").asInt()).isEqualTo(1);
                assertThat(lower.path("usedDrawCount").asInt()).isEqualTo(2);
            } else {
                assertError(lowerResult, 500, "INTERNAL_ERROR");
            }
            String batchPrefix = "{\"contentCode\":\"" + code + "\",\"invitationCodes\":[{\"code\":\"B\",\"name\":\"Guest\"";
            assertError(mvc.perform(auth(json(post(INVITATIONS + "/batch"), batchPrefix + "}]}"), owner)).andReturn(), 400, "VALIDATION_FAILED");
            assertError(mvc.perform(auth(json(post(INVITATIONS + "/batch"), batchPrefix + ",\"allowedDrawCount\":-1}]}"), owner)).andReturn(), 400, "VALIDATION_FAILED");
            JsonNode batch = data(ok(mvc.perform(auth(json(post(INVITATIONS + "/batch"), batchPrefix + ",\"allowedDrawCount\":0}]}"), owner)).andReturn()));
            assertThat(batch.get(0).path("allowedDrawCount").asInt()).isZero();
        }
    }

    @Test
    void rewardInvitationNamesCanBeOmittedOrNull() throws Exception {
        for (String type : List.of("DRAW", "QUIZ")) {
            String contentCode = event(type, null, null);
            for (String invitation : List.of("OMITTED", "EXPLICIT_NULL")) {
                var request = mapper.createObjectNode().put("contentCode", contentCode)
                        .put("code", invitation).put("allowedDrawCount", 1);
                if (invitation.equals("EXPLICIT_NULL")) {
                    request.putNull("name");
                }
                JsonNode created = data(ok(mvc.perform(auth(json(post(INVITATIONS), request.toString()), owner))
                        .andReturn()));
                assertThat(invitationName(created.path("id").asLong())).isNull();
            }

            String batchRequest = """
                    {"contentCode":"%s","invitationCodes":[
                        {"code":"BATCH_OMITTED","allowedDrawCount":1},
                        {"code":"BATCH_NULL","name":null,"allowedDrawCount":1}
                    ]}
                    """.formatted(contentCode);
            JsonNode batch = data(ok(mvc.perform(auth(json(post(INVITATIONS + "/batch"), batchRequest), owner))
                    .andReturn()));
            assertThat(batch.size()).isEqualTo(2);
            assertThat(invitationName(batch.get(0).path("id").asLong())).isNull();
            assertThat(invitationName(batch.get(1).path("id").asLong())).isNull();

            long omittedNameId = invite(contentCode, "CLEAR_OMITTED", 2, null);
            long explicitNullId = invite(contentCode, "CLEAR_NULL", 2, null);
            assertThat(invitationName(omittedNameId)).isEqualTo("Guest");
            assertThat(invitationName(explicitNullId)).isEqualTo("Guest");
            ok(mvc.perform(auth(json(put(INVITATIONS + "/" + omittedNameId),
                    """
                    {"allowedDrawCount":2,"active":true}
                    """), owner)).andReturn());
            ok(mvc.perform(auth(json(put(INVITATIONS + "/" + explicitNullId),
                    """
                    {"name":null,"allowedDrawCount":2,"active":true}
                    """), owner)).andReturn());
            assertThat(invitationName(omittedNameId)).isNull();
            assertThat(invitationName(explicitNullId)).isNull();
        }
    }

    @Test
    void invitationManagementProtectsCountRelationshipAndRevocation() throws Exception {
        String code = event("MESSAGEBOX", null, null);
        assertError(createInvitation(code, INVITE, 1, START), 400, "VALIDATION_FAILED");
        assertError(mvc.perform(auth(json(post(INVITATIONS + "/batch"), mapper.writeValueAsString(Map.of(
                        "contentCode", code,
                        "invitationCodes", List.of(Map.of("code", INVITE, "allowedDrawCount", 1))))), owner)).andReturn(),
                400, "CONTENT_TYPE_INVALID");

        long id = invite(code, INVITE, 1, END);
        assertThat(data(ok(manageInvitationGet(id))).path("name").asString()).isEmpty();
        ok(mvc.perform(auth(json(put(INVITATIONS + "/" + id), """
                {"name":"Guest","active":false,"allowedDrawCount":9,"expiresAt":null,"code":"OTHER"}
                """), owner)).andReturn());
        JsonNode updated = data(ok(manageInvitationGet(id)));
        assertThat(updated.path("code").asString()).isEqualTo(INVITE);
        assertThat(updated.path("contentCode").asString()).isEqualTo(code);
        assertThat(updated.path("allowedDrawCount").asInt()).isEqualTo(1);
        assertThat(Instant.parse(updated.path("expiresAt").asString())).isEqualTo(END);
        assertError(access(code, INVITE), 400, "CODE_INACTIVE");
        ok(mvc.perform(auth(json(put(INVITATIONS + "/" + id), "{\"active\":true}"), owner)).andReturn());
        assertThat(invitationName(id)).isEmpty();

        time.set(END);
        assertError(access(code, INVITE), 400, "CODE_EXPIRED");
        time.set(START);
        long messageId = data(ok(send(code, "kept by host"))).path("messageId").asLong();
        ok(mvc.perform(auth(delete(INVITATIONS + "/" + id), owner)).andReturn());
        assertError(reset(code, messageId), 404, "CODE_NOT_FOUND");
        assertError(createInvitation(code, INVITE, 1, null), 409, "DRAW_CODE_DUPLICATE");
        assertThat(data(ok(manageGet(code + "/messages/" + messageId))).path("body").asString())
                .isEqualTo("kept by host");
    }

    @Test
    void rewardAndMessageEntryPointsEnforceTypesWithoutChangingLegacyResponses() throws Exception {
        String messageCode = event("MESSAGEBOX", null, null);
        invite(messageCode, INVITE, 1, null);
        assertThat(data(ok(manageGet(messageCode))).path("type").asString()).isEqualTo("MESSAGEBOX");
        assertThat(data(ok(mvc.perform(auth(get(MANAGE), owner)).andReturn())).toString()).contains(messageCode);
        for (String path : List.of("/api/draw/verify", "/api/draw/rewards", "/api/draw/results")) {
            assertError(mvc.perform(get(path).param("contentCode", messageCode).param("invitationCode", INVITE))
                    .andReturn(), 400, "CONTENT_TYPE_INVALID");
        }
        assertError(rewardDraw(messageCode), 400, "CONTENT_TYPE_INVALID");
        assertError(mvc.perform(auth(get("/api/manage/rewards").param("contentCode", messageCode), owner))
                .andReturn(), 400, "CONTENT_TYPE_INVALID");
        assertError(mvc.perform(auth(get("/api/manage/draw-results").param("contentCode", messageCode), owner))
                .andReturn(), 400, "CONTENT_TYPE_INVALID");
        assertError(updateContent(messageCode, "DRAW"), 400, "CONTENT_TYPE_INVALID");

        for (String type : List.of("DRAW", "QUIZ")) {
            String rewardCode = event(type, START, START);
            invite(rewardCode, INVITE, 2, null);
            assertThat(detail(rewardCode).has("submissionStatus")).isFalse();
            assertError(updateContent(rewardCode, "MESSAGEBOX"), 400, "CONTENT_TYPE_INVALID");
            assertError(access(rewardCode, INVITE), 400, "CONTENT_TYPE_INVALID");
            assertError(manageGet(rewardCode + "/messages/summary"), 400, "CONTENT_TYPE_INVALID");
            MvcResult absent = mvc.perform(get("/api/draw/verify").param("contentCode", rewardCode)
                    .param("invitationCode", "invalid")).andReturn();
            assertThat(status(absent)).isEqualTo(404);
            assertThat(body(absent).path("errorCode").asString()).isEqualTo("CODE_NOT_FOUND");
            assertThat(data(ok(mvc.perform(get("/api/draw/verify").param("contentCode", rewardCode)
                    .param("invitationCode", INVITE)).andReturn())).path("remainingCount").asInt()).isEqualTo(2);
        }
    }

    @Test
    void messageBasicInfoUpdateReplacesDatesAndControlsSubmission() throws Exception {
        String code = event("MESSAGEBOX", null, null);
        invite(code, INVITE, 1, null);
        String path = MANAGE + "/" + code;
        String body = "{\"type\":\"MESSAGEBOX\",\"title\":\"Changed\",\"description\":\"New question\",\"startAt\":\"2026-12-01T00:01:00Z\"}";
        String visitor = createIdentity();
        assertError(mvc.perform(auth(json(put(path), body), visitor)).andReturn(), 404, "CONTENT_NOT_FOUND");
        ok(mvc.perform(auth(json(put(path), body), owner)).andReturn());
        assertThat(data(ok(manageGet(code))).path("title").asString()).isEqualTo("Changed");
        assertThat(detail(code).path("description").asString()).isEqualTo("New question");
        assertThat(detail(code).path("submissionStatus").asString()).isEqualTo("SCHEDULED");
        assertError(send(code, "entry"), 400, "CONTENT_NOT_STARTED");
        String endOnly = "{\"type\":\"MESSAGEBOX\",\"title\":\"Changed\",\"description\":\"New question\",\"startAt\":null,\"endAt\":\"2026-12-01T00:01:00Z\"}";
        ok(mvc.perform(auth(json(put(path), endOnly), owner)).andReturn());
        assertThat(detail(code).path("submissionStatus").asString()).isEqualTo("OPEN");
        time.set(END);
        assertThat(detail(code).path("submissionStatus").asString()).isEqualTo("CLOSED");
        assertError(send(code, "entry"), 400, "CONTENT_EXPIRED");
        String invalid = "{\"type\":\"MESSAGEBOX\",\"title\":\"Changed\",\"description\":\"New question\",\"startAt\":\"2026-12-01T00:01:00Z\",\"endAt\":\"2026-12-01T00:01:00Z\"}";
        assertError(mvc.perform(auth(json(put(path), invalid), owner)).andReturn(), 400, "CONTENT_PERIOD_INVALID");
        String reversed = invalid.replace("2026-12-01T00:01:00Z\",\"endAt", "2026-12-01T00:02:00Z\",\"endAt");
        assertError(mvc.perform(auth(json(put(path), reversed), owner)).andReturn(), 400, "CONTENT_PERIOD_INVALID");
        String clear = "{\"type\":\"MESSAGEBOX\",\"title\":\"Changed\",\"description\":\"New question\",\"endAt\":null}";
        ok(mvc.perform(auth(json(put(path), clear), owner)).andReturn());
        assertThat(detail(code).path("submissionStatus").asString()).isEqualTo("OPEN");
        ok(send(code, "entry"));
        for (String type : List.of("DRAW", "QUIZ")) {
            String legacy = event(type, START, START);
            ok(updateContent(legacy, type));
        }
    }

    @Test
    void deletingMessageEventPreservesDataAndBlocksAccess() throws Exception {
        String code = event("MESSAGEBOX", null, null);
        long invitation = invite(code, INVITE, 1, null);
        long message = data(ok(send(code, "preserved"))).path("messageId").asLong();
        ok(managePost(code + "/messages/draw"));
        String other = createIdentity();
        assertError(mvc.perform(auth(delete(MANAGE + "/" + code), other)).andReturn(), 404, "CONTENT_NOT_FOUND");
        assertThat(data(ok(manageDelete(code))).path("code").asString()).isEqualTo(code);
        assertError(manageDelete(code), 404, "CONTENT_NOT_FOUND");
        assertError(manageGet(code), 404, "CONTENT_NOT_FOUND");
        assertThat(data(ok(mvc.perform(auth(get(MANAGE), owner)).andReturn())).toString()).doesNotContain(code);
        assertError(mvc.perform(get(DRAW + code)).andReturn(), 404, "CONTENT_NOT_FOUND");
        assertError(access(code, INVITE), 404, "CONTENT_NOT_FOUND");
        assertError(send(code, "another"), 404, "CONTENT_NOT_FOUND");
        assertError(reset(code, message), 404, "CONTENT_NOT_FOUND");
        for (String path : List.of("/messages/summary", "/messages", "/messages/" + message)) {
            assertError(manageGet(code + path), 404, "CONTENT_NOT_FOUND");
        }
        assertError(managePost(code + "/messages/draw"), 404, "CONTENT_NOT_FOUND");
        assertError(manageDelete(code + "/messages/" + message), 404, "CONTENT_NOT_FOUND");
        assertError(manageInvitationGet(invitation), 404, "DRAW_CODE_NOT_FOUND");
        assertError(createInvitation(code, "NEW", 1, null), 404, "CONTENT_NOT_FOUND");
        assertThat(jdbc.queryForObject("select body from messages where id = ?", String.class, message)).isEqualTo("preserved");
        assertThat(jdbc.queryForObject("select drawn_at from messages where id = ?", Object.class, message)).isNotNull();
        assertThat(jdbc.queryForObject("select code from invitation_codes where id = ?", String.class, invitation)).isEqualTo(INVITE);
    }

    @Test
    void eventDeletionBlocksWaitingSubmission() throws Exception {
        String code = event("MESSAGEBOX", null, null);
        long invitation = invite(code, INVITE, 1, null);
        raceBehindOwnerLock(code, () -> manageDelete(code), () -> send(code, "late"), 404, "CONTENT_NOT_FOUND");
        assertThat(used(invitation)).isZero();
    }

    @Test
    void openApiListsMessageOperationsAndRateLimitReturnsSafeRetryInfo() throws Exception {
        JsonNode spec = body(ok(mvc.perform(get("/v3/api-docs")).andReturn()));
        assertThat(spec.path("paths").path(DRAW + "{contentCode}/messages/verify")
                .path("post").path("operationId").asString()).isEqualTo("verifyMessageAccess");
        assertThat(spec.path("paths").path(DRAW + "{contentCode}/messages")
                .path("post").path("operationId").asString()).isEqualTo("submitMessage");
        assertThat(spec.path("paths").path(DRAW + "{contentCode}/messages/reset")
                .path("post").path("operationId").asString()).isEqualTo("resetMessageSubmission");
        for (String legacy : List.of("/message-access", "/my-message", "/my-message/reset")) {
            assertThat(spec.path("paths").has(DRAW + "{contentCode}" + legacy)).isFalse();
        }
        assertThat(spec.path("paths").path(MANAGE + "/{contentCode}/messages/draw")
                .path("post").path("security").get(0).has("bearerAuth")).isTrue();
        assertThat(spec.path("paths").path(MANAGE + "/{contentCode}/messages/summary")
                .path("get").path("operationId").asString()).isEqualTo("getMessageSummary");
        assertThat(spec.path("paths").has(MANAGE + "/{contentCode}/message-summary")).isFalse();
        assertThat(spec.path("paths").has(MANAGE + "/{contentCode}/message-draws")).isFalse();
        assertThat(spec.path("components").path("schemas").path("ParticipantContentDetailResponse")
                .path("properties").has("submissionStatus")).isTrue();
        for (String schema : List.of("InvitationCodeCreateRequest", "InvitationCodeUpdateRequest")) {
            JsonNode requestSchema = spec.path("components").path("schemas").path(schema);
            assertThat(requestSchema.path("properties").path("allowedDrawCount").path("description").asString())
                    .contains("MESSAGEBOX", "DRAW/QUIZ", "1");
            assertThat(requestSchema.path("required").toString()).doesNotContain("allowedDrawCount");
        }
        assertThat(spec.path("components").path("schemas").path("InvitationCodeBatchCreateItem")
                .path("required").toString()).contains("allowedDrawCount");
        assertThat(spec.path("components").path("schemas").path("MessageSubmitRequest")
                .path("properties").path("body").path("type").asString()).isEqualTo("string");

        String code = event("MESSAGEBOX", null, null);
        invite(code, INVITE, 1, null);
        for (int i = 0; i < 10; i++) {
            ok(access(code, i % 2 == 0 ? INVITE : " t-010_ab "));
        }
        MvcResult limited = access(code, INVITE);
        assertError(limited, 429, "RATE_LIMIT_EXCEEDED");
        assertThat(limited.getResponse().getHeader(HttpHeaders.RETRY_AFTER)).isNotBlank();
    }

    @Test
    void sameInvitationAndLastCandidateRacesHaveExactlyOneWinner() throws Exception {
        String code = event("MESSAGEBOX", null, null);
        long invitation = invite(code, INVITE, 1, null);
        assertThat(race(() -> send(code, "one"), () -> send(code, "two")))
                .extracting(this::status).containsExactlyInAnyOrder(200, 409);
        assertThat(used(invitation)).isEqualTo(1);
        assertThat(data(ok(manageGet(code + "/messages/summary"))).path("receivedCount").asLong()).isEqualTo(1);
        assertThat(race(() -> managePost(code + "/messages/draw"), () -> managePost(code + "/messages/draw")))
                .extracting(this::status).containsExactlyInAnyOrder(200, 409);
        assertThat(data(ok(manageGet(code + "/messages/summary"))).path("unopenedCount").asLong()).isZero();
    }

    @Test
    void waitingMutationsValidateFreshInvitationAndMessageState() throws Exception {
        String code = event("MESSAGEBOX", null, null);
        long invitation = invite(code, INVITE, 1, null);
        raceBehindOwnerLock(code,
                () -> mvc.perform(auth(json(put(INVITATIONS + "/" + invitation), "{\"active\":false}"), owner)).andReturn(),
                () -> send(code, "late"), 400, "CODE_INACTIVE");
        assertThat(used(invitation)).isZero();

        String deleteWins = event("MESSAGEBOX", null, null);
        invite(deleteWins, INVITE, 1, null);
        long deletedId = data(ok(send(deleteWins, "remove"))).path("messageId").asLong();
        raceBehindOwnerLock(deleteWins,
                () -> manageDelete(deleteWins + "/messages/" + deletedId),
                () -> managePost(deleteWins + "/messages/draw"), 409, "NO_UNDRAWN_MESSAGE");
        assertThat(data(ok(access(deleteWins, INVITE))).path("canRewrite").asBoolean()).isTrue();

        String drawWins = event("MESSAGEBOX", null, null);
        long drawInvitation = invite(drawWins, INVITE, 1, null);
        long drawnId = data(ok(send(drawWins, "keep"))).path("messageId").asLong();
        raceBehindOwnerLock(drawWins, () -> managePost(drawWins + "/messages/draw"),
                () -> reset(drawWins, drawnId), 409, "MESSAGE_ALREADY_DRAWN");
        assertThat(used(drawInvitation)).isEqualTo(1);
        assertThat(data(ok(manageGet(drawWins + "/messages/" + drawnId))).path("drawn").asBoolean()).isTrue();
    }

    @Test
    void submissionAndResetRollBackWithTheInvitationUseCount() throws Exception {
        String code = event("MESSAGEBOX", null, null);
        long invitation = invite(code, INVITE, 1, null);
        rollBack(() -> send(code, "rollback"));
        assertThat(used(invitation)).isZero();
        assertThat(lastUsedAt(invitation)).isNull();
        assertThat(data(ok(access(code, INVITE))).path("submitted").asBoolean()).isFalse();

        long messageId = data(ok(send(code, "keep"))).path("messageId").asLong();
        rollBack(() -> reset(code, messageId));
        assertThat(used(invitation)).isEqualTo(1);
        assertThat(lastUsedAt(invitation)).isNotNull();
        assertThat(data(ok(access(code, INVITE))).path("messageId").asLong()).isEqualTo(messageId);
    }

    private void rollBack(Callable<MvcResult> action) {
        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            try {
                ok(action.call());
                messageRepository.flush();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            tx.setRollbackOnly();
        });
    }

    @Test
    void submissionWaitingForTheEventLockUsesTheTimeAfterTheWait() throws Exception {
        String code = event("MESSAGEBOX", START, END);
        long invitation = invite(code, INVITE, 1, null);
        raceBehindOwnerLock(code, () -> {
            time.set(END);
            return manageGet(code + "/messages/summary");
        }, () -> send(code, "too late"), 400, "CONTENT_EXPIRED");
        assertThat(used(invitation)).isZero();
    }

    private List<MvcResult> race(Callable<MvcResult> first, Callable<MvcResult> second) throws Exception {
        try (var workers = Executors.newFixedThreadPool(2)) {
            CountDownLatch ready = new CountDownLatch(2);
            var left = workers.submit(() -> awaitStart(ready, first));
            var right = workers.submit(() -> awaitStart(ready, second));
            return List.of(left.get(10, TimeUnit.SECONDS), right.get(10, TimeUnit.SECONDS));
        }
    }

    private MvcResult awaitStart(CountDownLatch ready, Callable<MvcResult> action) throws Exception {
        ready.countDown();
        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        return action.call();
    }

    private void raceBehindOwnerLock(String code, Callable<MvcResult> first, Callable<MvcResult> waiting,
                                     int status, String error) throws Exception {
        try (var workers = Executors.newSingleThreadExecutor()) {
            var second = new TransactionTemplate(transactionManager).execute(tx -> {
                contentRepository.findByCodeForUpdate(code).orElseThrow();
                CountDownLatch started = new CountDownLatch(1);
                var future = workers.submit(() -> {
                    started.countDown();
                    return waiting.call();
                });
                try {
                    assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
                    if (POSTGRES_URL != null) {
                        awaitContentLockWaiter();
                    }
                    ok(first.call());
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                return future;
            });
            assertError(second.get(10, TimeUnit.SECONDS), status, error);
        }
    }

    private void awaitContentLockWaiter() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            jdbc.execute("select pg_stat_clear_snapshot()");
            Boolean waiting = jdbc.queryForObject("""
                    select exists (
                        select from pg_stat_activity
                        where datname = current_database()
                          and wait_event_type = 'Lock'
                          and lower(query) like '%from contents%for%update%'
                    )
                    """, Boolean.class);
            if (Boolean.TRUE.equals(waiting)) {
                return;
            }
            Thread.sleep(10);
        }
        throw new AssertionError("Peer transaction did not wait on the content row");
    }

    private String createIdentity() {
        String token = UUID.randomUUID().toString();
        UUID subject = UUID.randomUUID();
        if (POSTGRES_URL != null) {
            jdbc.update("insert into auth.users (id) values (?)", subject);
        }
        when(jwtDecoder.decode(token)).thenReturn(Jwt.withTokenValue(token).header("alg", "ES256")
                .subject(subject.toString()).build());
        return token;
    }

    private String event(String type, Instant start, Instant end) throws Exception {
        return data(ok(createContent(type, start, end, "Question"))).path("code").asString();
    }

    private MvcResult createContent(String type, Instant start, Instant end, String description) throws Exception {
        var request = mapper.createObjectNode().put("type", type).put("title", "An event")
                .put("description", description);
        if (start != null) {
            request.put("startAt", start.toString());
        }
        if (end != null) {
            request.put("endAt", end.toString());
        }
        return mvc.perform(auth(json(post(MANAGE), request.toString()), owner)).andReturn();
    }

    private MvcResult updateContent(String code, String type) throws Exception {
        return mvc.perform(auth(json(put(MANAGE + "/" + code),
                mapper.writeValueAsString(Map.of("type", type, "title", "Updated"))), owner)).andReturn();
    }

    private long invite(String code, String invitation, int count, Instant expiresAt) throws Exception {
        return data(ok(createInvitation(code, invitation, count, expiresAt))).path("id").asLong();
    }

    private MvcResult createInvitation(String code, String invitation, int count, Instant expiresAt) throws Exception {
        var request = mapper.createObjectNode().put("contentCode", code).put("code", invitation)
                .put("allowedDrawCount", count);
        if (count == 2) {
            request.put("name", "Guest");
        }
        if (expiresAt != null) {
            request.put("expiresAt", expiresAt.toString());
        }
        return mvc.perform(auth(json(post(INVITATIONS), request.toString()), owner)).andReturn();
    }

    private JsonNode detail(String code) throws Exception {
        return data(ok(mvc.perform(get(DRAW + code)).andReturn()));
    }

    private String invitationName(long id) {
        return jdbc.queryForObject("select name from invitation_codes where id = ?", String.class, id);
    }

    private int used(long id) {
        return jdbc.queryForObject("select used_draw_count from invitation_codes where id = ?", Integer.class, id);
    }

    private Object lastUsedAt(long id) {
        return jdbc.queryForObject("select last_used_at from invitation_codes where id = ?", Object.class, id);
    }

    private MvcResult access(String code, String invitation) throws Exception {
        return participantPost(code + "/messages/verify", Map.of("invitationCode", invitation));
    }

    private MvcResult send(String code, String text) throws Exception {
        return participantPost(code + "/messages", Map.of("invitationCode", INVITE, "body", text));
    }

    private MvcResult reset(String code, long messageId) throws Exception {
        return participantPost(code + "/messages/reset", Map.of("invitationCode", INVITE, "messageId", messageId));
    }

    private MvcResult participantPost(String path, Map<String, ?> fields) throws Exception {
        return mvc.perform(json(post(DRAW + path), mapper.writeValueAsString(fields))).andReturn();
    }

    private MvcResult rewardDraw(String code) throws Exception {
        return mvc.perform(json(post("/api/draw/execute"),
                mapper.writeValueAsString(Map.of("contentCode", code, "invitationCode", INVITE)))).andReturn();
    }

    private MvcResult manageGet(String path) throws Exception {
        return mvc.perform(auth(get(MANAGE + "/" + path), owner)).andReturn();
    }

    private MvcResult manageInvitationGet(long id) throws Exception {
        return mvc.perform(auth(get(INVITATIONS + "/" + id), owner)).andReturn();
    }

    private MvcResult managePost(String path) throws Exception {
        return mvc.perform(auth(post(MANAGE + "/" + path), owner)).andReturn();
    }

    private MvcResult manageDelete(String path) throws Exception {
        return mvc.perform(auth(delete(MANAGE + "/" + path), owner)).andReturn();
    }

    private MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request, String token) {
        return request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String content) {
        return request.contentType(MediaType.APPLICATION_JSON).content(content);
    }

    private MvcResult ok(MvcResult response) throws Exception {
        assertThat(status(response)).withFailMessage("Unexpected response: %s", body(response)).isEqualTo(200);
        return response;
    }

    private JsonNode data(MvcResult response) throws Exception {
        return body(response).path("data");
    }

    private JsonNode body(MvcResult response) throws Exception {
        return mapper.readTree(response.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private int status(MvcResult response) {
        return response.getResponse().getStatus();
    }

    private void assertError(MvcResult response, int status, String error) throws Exception {
        assertThat(status(response)).withFailMessage("Unexpected response: %s", body(response)).isEqualTo(status);
        assertThat(body(response).path("errorCode").asString()).isEqualTo(error);
        assertThat(response.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        assertThat(response.getResponse().getContentAsString(StandardCharsets.UTF_8)).doesNotContain(INVITE);
    }
}
