package com.luckydrop.api.controller;

import com.luckydrop.api.domain.content.repository.ContentRepository;
import com.luckydrop.api.domain.message.repository.MessageRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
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
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

@SpringBootTest(properties = {
        "SUPABASE_ISSUER_URI=http://127.0.0.1:1/auth/v1",
        "SUPABASE_SERVICE_ROLE_KEY=test-only",
        "app.security.draw-rate-limit.ip-per-minute=1000"
})
@ActiveProfiles({"develop", "test"})
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class MessageApiIntegrationTest {

    private static final Instant START = Instant.parse("2026-12-01T00:00:00Z");
    private static final Instant END = START.plusSeconds(60);
    private static final String INVITE = "T-010_AB";
    private static final String MANAGE = "/api/manage/contents";
    private static final String DRAW = "/api/contents/";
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
    private String participantIp;

    @BeforeEach
    void setup() {
        time.set(START);
        participantIp = "127.0.0.1";
        when(clock.instant()).thenAnswer(call -> time.get());
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        owner = createIdentity();
    }

    @Test
    void periodIsOptionalWithInclusiveStartAndExclusiveEnd() throws Exception {
        String bounded = event("MESSAGE", START, END);
        long invitation = invite(bounded, INVITE, 1, null);
        time.set(START.minusNanos(1));
        assertThat(detail(bounded).path("submissionStatus").asString()).isEqualTo("SCHEDULED");
        assertThat(data(ok(manageGet(bounded + "/message/summary"))).path("drawState").asString())
                .isEqualTo("NOT_STARTED");
        assertError(send(bounded, "entry"), 400, "CONTENT_NOT_STARTED");
        assertError(managePost(bounded + "/message/draw"), 400, "CONTENT_NOT_STARTED");
        assertThat(accessDetail(ok(access(bounded, INVITE))).path("submitted").asBoolean()).isFalse();
        assertThat(used(invitation)).isZero();

        time.set(START);
        assertThat(detail(bounded).path("submissionStatus").asString()).isEqualTo("OPEN");
        long messageId = data(ok(send(bounded, "entry"))).path("messageId").asLong();
        time.set(END.minusNanos(1));
        assertThat(accessDetail(ok(access(bounded, INVITE))).path("canRewrite").asBoolean()).isTrue();
        time.set(END);
        assertThat(detail(bounded).path("submissionStatus").asString()).isEqualTo("CLOSED");
        assertThat(accessDetail(ok(access(bounded, INVITE))).path("canRewrite").asBoolean()).isFalse();
        assertError(reset(bounded, messageId), 400, "CONTENT_EXPIRED");
        assertThat(data(ok(managePost(bounded + "/message/draw"))).path("messageId").asLong())
                .isEqualTo(messageId);

        assertThat(detail(event("MESSAGE", null, END)).path("submissionStatus").asString())
                .isEqualTo("CLOSED");
        assertThat(detail(event("MESSAGE", START, null)).path("submissionStatus").asString())
                .isEqualTo("OPEN");
        assertThat(detail(event("MESSAGE", null, null)).path("submissionStatus").asString())
                .isEqualTo("OPEN");
        MvcResult invalidPeriod = createContent("MESSAGE", START, START, "Question");
        assertError(invalidPeriod, 400, "CONTENT_PERIOD_INVALID");
        assertThat(body(invalidPeriod).path("fieldErrors").has("endAt")).isTrue();
        ok(createContent("MESSAGE", null, null, null));
    }

    @Test
    void ownerSeesOnlyLiveMessagesAndParticipantCanResetWithTheCurrentId() throws Exception {
        String code = event("MESSAGE", null, null);
        long invitationId = invite(code, " t-010_ab ", 1, null);
        JsonNode created = data(ok(send(code, "내 메시지 🧧")));
        long firstId = created.path("messageId").asLong();
        assertThat(created.size()).isEqualTo(3);
        assertThat(created.path("submitted").asBoolean()).isTrue();
        assertError(send(code, "duplicate"), 409, "MESSAGE_ALREADY_SUBMITTED");
        assertThat(used(invitationId)).isEqualTo(1);
        assertThat(lastUsedAt(invitationId)).isNotNull();

        String messagePath = code + "/message/" + firstId;
        assertError(mvc.perform(get(MANAGE + "/" + messagePath)).andReturn(), 401, "UNAUTHORIZED");
        String visitor = createIdentity();
        assertError(mvc.perform(auth(get(MANAGE + "/" + messagePath), visitor)).andReturn(),
                404, "CONTENT_NOT_FOUND");
        assertThat(status(mvc.perform(auth(get(MANAGE + "/" + code), visitor)).andReturn())).isEqualTo(404);
        assertThat(data(ok(mvc.perform(auth(get(MANAGE), visitor)).andReturn())).isEmpty()).isTrue();
        assertThat(status(mvc.perform(auth(get(invitationPath(code)), visitor)).andReturn()))
                .isEqualTo(403);
        assertThat(status(mvc.perform(auth(get(invitationPath(code) + "/" + invitationId), visitor)).andReturn()))
                .isEqualTo(403);
        String otherEvent = event("MESSAGE", null, null);
        assertError(manageGet(otherEvent + "/message/" + firstId), 404, "MESSAGE_NOT_FOUND");
        assertError(access(otherEvent, INVITE), 404, "CODE_NOT_FOUND");
        JsonNode managerMessage = data(ok(manageGet(messagePath)));
        assertThat(managerMessage.path("body").asString()).isEqualTo("내 메시지 🧧");
        assertThat(managerMessage.size()).isEqualTo(4);
        assertThat(managerMessage.path("drawn").asBoolean()).isFalse();
        assertThat(managerMessage.path("drawnAt").isNull()).isTrue();
        assertThat(data(ok(manageGet(code + "/message"))).size()).isEqualTo(1);
        assertThat(data(ok(manageGet(code + "/message/summary"))).path("unopenedCount").asLong()).isEqualTo(1);

        Object updatedAt = jdbc.queryForObject("select updated_at from messages where id = ?", Object.class, firstId);
        time.set(START.plusSeconds(1));
        ok(manageDelete(messagePath));
        assertThat(jdbc.queryForObject("select updated_at from messages where id = ?", Object.class, firstId))
                .isEqualTo(updatedAt);
        assertError(manageGet(messagePath), 404, "MESSAGE_NOT_FOUND");
        assertThat(data(ok(manageGet(code + "/message"))).isEmpty()).isTrue();
        assertThat(data(ok(manageGet(code + "/message/summary"))).path("receivedCount").asLong()).isZero();
        assertError(managePost(code + "/message/draw"), 409, "NO_UNDRAWN_MESSAGE");
        assertThat(accessDetail(ok(access(code, "t-010_ab")))).isEqualTo(created);
        assertThat(used(invitationId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select body from messages where id = ?", String.class, firstId)).isEqualTo("내 메시지 🧧");

        assertThat(data(ok(reset(code, firstId))).path("submitted").asBoolean()).isFalse();
        assertThat(used(invitationId)).isZero();
        assertThat(lastUsedAt(invitationId)).isNull();
        assertThat(jdbc.queryForObject("select count(*) from messages where id = ?", Long.class, firstId)).isZero();
        long secondId = data(ok(send(code, "fresh text"))).path("messageId").asLong();
        assertThat(secondId).isNotEqualTo(firstId);
        assertError(reset(code, firstId), 404, "MESSAGE_NOT_FOUND");

        JsonNode drawn = data(ok(managePost(code + "/message/draw")));
        assertThat(drawn.path("messageId").asLong()).isEqualTo(secondId);
        assertThat(drawn.path("drawn").asBoolean()).isTrue();
        assertThat(drawn.path("body").asString()).isEqualTo("fresh text");
        assertThat(data(ok(manageGet(code + "/message/" + secondId)))).isEqualTo(drawn);
        assertThat(accessDetail(ok(access(code, INVITE))).path("canRewrite").asBoolean()).isFalse();
        assertError(reset(code, secondId), 409, "MESSAGE_ALREADY_DRAWN");
        assertError(manageDelete(code + "/message/" + secondId), 409, "MESSAGE_ALREADY_DRAWN");
    }

    @Test
    void canonicalManagerPathsRequireOwnershipAndRemainUncached() throws Exception {
        String code = event("MESSAGE", null, null);
        invite(code, INVITE, 1, null);
        long messageId = data(ok(send(code, "private body"))).path("messageId").asLong();
        String visitor = createIdentity();
        String summary = code + "/message/summary";
        String draw = code + "/message/draw";
        assertError(mvc.perform(get(MANAGE + "/" + summary)).andReturn(), 401, "UNAUTHORIZED");
        assertError(mvc.perform(auth(get(MANAGE + "/" + summary), visitor)).andReturn(), 404, "CONTENT_NOT_FOUND");
        assertError(mvc.perform(post(MANAGE + "/" + draw)).andReturn(), 401, "UNAUTHORIZED");
        assertError(mvc.perform(auth(post(MANAGE + "/" + draw), visitor)).andReturn(), 404, "CONTENT_NOT_FOUND");
        MvcResult result = ok(manageGet(summary));
        assertThat(result.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        assertThat(data(result).path("receivedCount").asLong()).isEqualTo(1);
        assertThat(data(ok(manageGet(code + "/message/" + messageId))).path("messageId").asLong()).isEqualTo(messageId);
        MvcResult drawn = ok(managePost(draw));
        assertThat(drawn.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        assertThat(data(drawn).path("messageId").asLong()).isEqualTo(messageId);
        assertError(managePost(draw), 409, "NO_UNDRAWN_MESSAGE");
    }

    @Test
    void oldMessagePathsAreNotControllerMappings() throws Exception {
        String code = event("MESSAGE", null, null);
        for (String path : List.of("/message-summary", "/message-draws")) {
            MvcResult result = path.endsWith("summary") ? manageGet(code + path) : managePost(code + path);
            assertThat(result.getHandler() instanceof org.springframework.web.method.HandlerMethod).isFalse();
        }
        for (String path : List.of("/message-access", "/my-message", "/my-message/reset")) {
            MvcResult result = participantPost(code + path, Map.of("invitationCode", INVITE));
            assertThat(result.getHandler() instanceof org.springframework.web.method.HandlerMethod).isFalse();
        }
    }

    @Test
    void participantPathsShareNormalizedInvitationAndCachePolicy() throws Exception {
        String code = event("MESSAGE", null, null);
        invite(code, INVITE, 1, null);
        MvcResult verify = ok(access(code, " t-010_ab "));
        assertThat(verify.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        MvcResult submitted = ok(participantPost(code + "/message", Map.of("invitationCode", " t-010_ab ", "body", "private")));
        assertThat(submitted.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        long id = data(submitted).path("messageId").asLong();
        MvcResult reset = ok(participantPost(code + "/message/reset", Map.of("invitationCode", "t-010_ab", "messageId", id)));
        assertThat(reset.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        assertThat(accessDetail(ok(access(code, INVITE))).path("submitted").asBoolean()).isFalse();
    }

    @Test
    void participantPathsAndCodeVariantsShareRateLimit() throws Exception {
        String code = event("MESSAGE", null, null);
        invite(code, INVITE, 1, null);
        for (int i = 0; i < 8; i++) ok(access(code, i % 2 == 0 ? INVITE : " t-010_ab "));
        assertError(participantPost(code + "/message/reset", Map.of("invitationCode", "t-010_ab", "messageId", 999999L)),
                404, "MESSAGE_NOT_FOUND");
        ok(participantPost(code + "/message", Map.of("invitationCode", " T-010_ab ", "body", "entry")));
        MvcResult limited = access(code, INVITE);
        assertError(limited, 429, "RATE_LIMIT_EXCEEDED");
        assertThat(limited.getResponse().getHeader(HttpHeaders.RETRY_AFTER)).isNotBlank();
    }

    @Test
    void verifyDistinguishesMissingContentFromMissingInvitationForBothTypes() throws Exception {
        for (String type : List.of("DRAW", "MESSAGE")) {
            String code = event(type, null, null);
            assertError(access(code + "-MISSING", INVITE), 404, "CONTENT_NOT_FOUND");
            assertError(access(code, INVITE), 404, "CODE_NOT_FOUND");
            long invitation = invite(code, INVITE, 1, null);
            ok(access(code, INVITE));
            ok(manageDelete(code + "/invitation-codes/" + invitation));
            assertError(access(code, INVITE), 404, "CODE_NOT_FOUND");
            invite(code, "AVAILABLE", 1, null);
            ok(manageDelete(code));
            assertError(access(code, "AVAILABLE"), 404, "CONTENT_NOT_FOUND");
            assertError(access(code, INVITE), 404, "CONTENT_NOT_FOUND");
        }
    }

    @Test
    void verifyChargesRepeatedMissingAndDeletedContentRequests() throws Exception {
        assertVerifyRateLimitedAfterTenFailures("MISSING-CONTENT-RATE", INVITE, INVITE, "CONTENT_NOT_FOUND");
        String deleted = event("MESSAGE", null, null);
        invite(deleted, INVITE, 1, null);
        ok(manageDelete(deleted));
        assertVerifyRateLimitedAfterTenFailures(deleted, INVITE, INVITE, "CONTENT_NOT_FOUND");
    }

    @Test
    void verifyChargesUnsupportedContentUsingTheCanonicalCode() throws Exception {
        String content = event("DRAW", null, null);
        invite(content, INVITE, 1, null);
        jdbc.update("update contents set type = 'QUIZ' where code = ?", content);
        for (int i = 0; i < 10; i++) {
            assertError(access(content, INVITE), 400, "CONTENT_TYPE_INVALID");
        }
        MvcResult limited = access(content, INVITE);
        assertError(limited, 429, "RATE_LIMIT_EXCEEDED");
        assertThat(limited.getResponse().getHeader(HttpHeaders.RETRY_AFTER)).isNotBlank();
        assertError(access(content, " t-010_ab "), 429, "RATE_LIMIT_EXCEEDED");
    }

    @Test
    void verifyChargesMissingInvitationsUsingTheSameCodeRules() throws Exception {
        String draw = event("DRAW", null, null);
        assertVerifyRateLimitedAfterTenFailures(draw, INVITE, " t-010_ab ", "CODE_NOT_FOUND");

        String message = event("MESSAGE", null, null);
        assertVerifyRateLimitedAfterTenFailures(message, INVITE, " t-010_ab ", "CODE_NOT_FOUND");
    }

    private void assertVerifyRateLimitedAfterTenFailures(String content, String code, String codeVariant,
                                                         String errorCode) throws Exception {
        for (int i = 0; i < 10; i++) {
            assertError(access(content, i % 2 == 0 ? code : codeVariant), 404, errorCode);
        }
        MvcResult limited = access(content, code);
        assertError(limited, 429, "RATE_LIMIT_EXCEEDED");
        assertThat(limited.getResponse().getHeader(HttpHeaders.RETRY_AFTER)).isNotBlank();
    }

    @Test
    void invalidInvitationCodesAreRejectedAcrossPublicAndManagerEndpoints() throws Exception {
        String draw = event("DRAW", null, null);
        String message = event("MESSAGE", null, null);
        for (String invalid : List.of("", " \u2003 ", "x".repeat(101), "Straße", "ı", "A/B", "A B", "A\u0000",
                "\u00A0ABC\u00A0")) {
            assertValidationField(access(draw, invalid), "invitationCode");
            assertValidationField(access(message, invalid), "invitationCode");
            assertValidationField(participantPost(draw + "/draw/execute", Map.of("invitationCode", invalid)), "invitationCode");
            assertValidationField(participantDrawGet(draw, "results", invalid), "invitationCode");
            assertValidationField(participantDrawGet(draw, "rewards", invalid), "invitationCode");
            assertValidationField(participantPost(message + "/message", Map.of("invitationCode", invalid, "body", "entry")),
                    "invitationCode");
            assertValidationField(participantPost(message + "/message/reset", Map.of("invitationCode", invalid, "messageId", 1)),
                    "invitationCode");
            assertValidationField(manageDrawResults(draw, invalid), "invitationCode");
            assertValidationField(createInvitation(draw, invalid, 1, null), "code");
            assertValidationField(createInvitationBatch(message, "FIRST", invalid), "invitationCodes[1].code");
        }

        for (String request : List.of("{}", "{\"invitationCode\":null}")) {
            assertValidationField(mvc.perform(json(post(DRAW + draw + "/verify"), request)).andReturn(), "invitationCode");
            assertValidationField(mvc.perform(json(post(DRAW + draw + "/draw/execute"), request)).andReturn(), "invitationCode");
        }
        for (String request : List.of("{\"name\":\"Guest\"}", "{\"name\":\"Guest\",\"code\":null}")) {
            assertValidationField(manageJson(post(invitationPath(draw)), request), "code");
            assertValidationField(manageJson(post(invitationPath(draw) + "/batch"),
                    "{\"invitationCodes\":[" + request + "]}"), "invitationCodes[0].code");
        }
        assertError(mvc.perform(get(DRAW + draw + "/draw/results")).andReturn(), 400, "VALIDATION_FAILED");
        assertError(mvc.perform(get(DRAW + draw + "/draw/rewards")).andReturn(), 400, "VALIDATION_FAILED");
        assertThat(data(ok(manageGet(draw + "/draw/results"))).path("totalElements").asInt()).isZero();
        assertThat(data(ok(manageGet(message + "/invitation-codes"))).isEmpty()).isTrue();
    }

    @Test
    void creationUsesStrippedLengthAndIsIndependentOfTheDefaultLocale() throws Exception {
        String draw = event("DRAW", null, null);
        String message = event("MESSAGE", null, null);
        Locale original = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag("tr-TR"));
        try {
            String canonical = "I".repeat(97) + "1-_";
            String raw = "\u2003\t" + "i".repeat(97) + "1-_" + "\n ";
            JsonNode created = data(ok(createInvitation(draw, raw, 1, null)));
            assertThat(created.path("code").asString()).isEqualTo(canonical);
            long invitation = created.path("id").asLong();
            assertThat(data(ok(manageInvitationGet(draw, invitation))).path("code").asString()).isEqualTo(canonical);
            assertThat(jdbc.queryForObject("select code from invitation_codes where id = ?", String.class, invitation))
                    .isEqualTo(canonical);
            ok(access(draw, canonical));
            ok(access(draw, raw));

            JsonNode batch = data(ok(createInvitationBatch(message, raw, "  a  ")));
            assertThat(batch.get(0).path("code").asString()).isEqualTo(canonical);
            assertThat(batch.get(1).path("code").asString()).isEqualTo("A");
            ok(access(message, raw));
        } finally {
            Locale.setDefault(original);
        }
    }

    @Test
    void bodyValidationPreservesPlainTextAndRejectsNonScalarOrOversizedInput() throws Exception {
        String code = event("MESSAGE", null, null);
        long invitation = invite(code, INVITE, 1, null);
        for (String body : List.of("", " \t\n\u00A0\uFEFF", "bad\0", "🧧".repeat(301))) {
            assertError(send(code, body), 400, "VALIDATION_FAILED");
        }
        String raw = """
                {"invitationCode":"T-010_AB","body":{}}
                """;
        assertError(mvc.perform(json(post(DRAW + code + "/message"), raw)).andReturn(),
                400, "VALIDATION_FAILED");
        assertError(mvc.perform(json(post(DRAW + code + "/message"),
                        "{\"invitationCode\":\"T-010_AB\",\"body\":\"\\uD800\"}")).andReturn(),
                400, "VALIDATION_FAILED");
        assertThat(used(invitation)).isZero();
        String text = " <tag>" + "🧧".repeat(293) + "\n";
        long id = data(ok(send(code, text))).path("messageId").asLong();
        assertThat(data(ok(manageGet(code + "/message/" + id))).path("body").asString()).isEqualTo(text);
    }

    @Test
    void messageInvitationAlwaysUsesOneForCreateBatchAndUpdate() throws Exception {
        String code = event("MESSAGE", null, null);
        String[] counts = {"", ",\"allowedDrawCount\":null", ",\"allowedDrawCount\":0",
                ",\"allowedDrawCount\":-3", ",\"allowedDrawCount\":1", ",\"allowedDrawCount\":9"};
        for (int i = 0; i < counts.length; i++) {
            String item = "{\"code\":\"C" + i + "\",\"name\":\"Guest\",\"active\":false" + counts[i] + "}";
            JsonNode single = data(ok(manageJson(post(invitationPath(code)), item)));
            assertThat(single.path("allowedDrawCount").asInt()).isEqualTo(1);
            assertThat(single.path("active").asBoolean()).isTrue();
            String batch = "{\"invitationCodes\":[" + item.replace("C" + i, "B" + i) + "]}";
            assertThat(data(ok(manageJson(post(invitationPath(code) + "/batch"), batch)))
                    .get(0).path("allowedDrawCount").asInt()).isEqualTo(1);
        }
        long id = invite(code, INVITE, 0, END);
        ok(send(code, "message"));
        for (String count : counts) {
            JsonNode updated = data(ok(manageJson(put(invitationPath(code) + "/" + id),
                    "{\"name\":\"Guest\",\"active\":true" + count + "}")));
            assertThat(updated.path("allowedDrawCount").asInt()).isEqualTo(1);
            assertThat(updated.path("usedDrawCount").asInt()).isEqualTo(1);
            assertThat(updated.path("expiresAt").isNull()).isTrue();
            assertThat(used(id)).isEqualTo(1);
        }
        assertError(manageJson(post(invitationPath(code) + "/batch"), """
                {"invitationCodes":[{"code":"same","name":"One"},{"code":" SAME ","name":"Two"}]}
                """), 409, "DRAW_CODE_DUPLICATE");
    }

    @Test
    void drawInvitationCountIsRequiredAndCannotBeLowerThanUsage() throws Exception {
        String code = event("DRAW", START, END);
        String invitePath = invitationPath(code);
        String base = "{\"code\":\"A\",\"name\":\"Guest\"";
        for (String count : List.of("", ",\"allowedDrawCount\":-1")) {
            MvcResult single = manageJson(post(invitePath), base + count + "}");
            assertError(single, 400, "VALIDATION_FAILED");
            assertThat(body(single).path("fieldErrors").has("allowedDrawCount")).isTrue();
            String batch = "{\"invitationCodes\":[" + base + count + "}]}";
            assertError(manageJson(post(invitePath + "/batch"), batch), 400, "VALIDATION_FAILED");
        }
        long id = invite(code, "A", 3, null);
        String item = invitePath + "/" + id;
        assertError(manageJson(put(item), """
                {"name":"Guest","active":true}
                """), 400, "INVITATION_CODE_ALLOWED_COUNT_REQUIRED");
        jdbc.update("update invitation_codes set used_draw_count = 2 where id = ?", id);
        MvcResult lower = manageJson(put(item), """
                {"name":"Guest","active":true,"allowedDrawCount":1}
                """);
        assertError(lower, 400, "VALIDATION_FAILED");
        assertThat(body(lower).path("fieldErrors").has("allowedDrawCount")).isTrue();
        assertThat(data(ok(manageInvitationGet(code, id))).path("allowedDrawCount").asInt()).isEqualTo(3);
        assertThat(used(id)).isEqualTo(2);

        JsonNode batch = data(ok(manageJson(post(invitePath + "/batch"), """
                {"invitationCodes":[{"code":"B","name":"Guest","allowedDrawCount":0}]}
                """)));
        assertThat(batch.get(0).path("allowedDrawCount").asInt()).isZero();
    }

    @Test
    void bothTypesRequireInvitationNamesAndRejectWrongInputTypes() throws Exception {
        for (String type : List.of("DRAW", "MESSAGE")) {
            String code = event(type, null, null);
            String path = invitationPath(code);
            long id = invite(code, INVITE, 2, null);
            for (String name : List.of("", ",\"name\":null", ",\"name\":\"\"", ",\"name\":\"  \"", ",\"name\":{}")) {
                String item = "{\"code\":\"NEW\",\"allowedDrawCount\":2" + name + "}";
                assertError(manageJson(post(path), item), 400, "VALIDATION_FAILED");
                assertError(manageJson(post(path + "/batch"), "{\"invitationCodes\":[" + item + "]}"),
                        400, "VALIDATION_FAILED");
                assertError(manageJson(put(path + "/" + id), "{\"active\":true,\"allowedDrawCount\":2" + name + "}"),
                        400, "VALIDATION_FAILED");
            }
            assertError(manageJson(post(path + "/batch"), "{\"invitationCodes\":[null]}"), 400, "VALIDATION_FAILED");
            assertError(manageJson(post(path), """
                    {"code":"NEW","name":"Guest","allowedDrawCount":"many"}
                    """), 400, "VALIDATION_FAILED");
            assertError(manageJson(put(path + "/" + id), """
                    {"name":"Guest","allowedDrawCount":2,"active":"sometimes"}
                    """), 400, "VALIDATION_FAILED");
            assertError(manageJson(put(path + "/" + id), """
                    {"name":"Guest","allowedDrawCount":2}
                    """), 400, "VALIDATION_FAILED");
        }
    }

    @Test
    void expirationAndRevocationPoliciesAreShared() throws Exception {
        for (String type : List.of("DRAW", "MESSAGE")) {
            time.set(START);
            String code = event(type, null, null);
            String path = invitationPath(code);
            assertError(createInvitation(code, INVITE, 1, START), 400, "VALIDATION_FAILED");
            assertError(manageJson(post(path + "/batch"), """
                    {"invitationCodes":[{"code":"EXPIRED","name":"Guest","allowedDrawCount":1,
                    "expiresAt":"2026-11-30T23:59:59Z"}]}
                    """), 400, "VALIDATION_FAILED");
            long id = invite(code, INVITE, 1, END);
            String item = path + "/" + id;
            time.set(END.plusSeconds(1));
            assertError(access(code, INVITE), 400, "CODE_EXPIRED");
            String update = "{\"name\":\"Guest\",\"active\":true,\"allowedDrawCount\":1";
            ok(manageJson(put(item), update + ",\"expiresAt\":\"2026-12-01T09:01:00+09:00\"}"));
            assertError(manageJson(put(item), update + ",\"expiresAt\":\"2026-12-01T00:00:00Z\"}"),
                    400, "VALIDATION_FAILED");
            ok(manageJson(put(item), update + ",\"expiresAt\":\"2026-12-01T00:02:00Z\"}"));
            ok(access(code, INVITE));
            JsonNode cleared = data(ok(manageJson(put(item), update + ",\"expiresAt\":null}")));
            assertThat(cleared.path("expiresAt").isNull()).isTrue();
            ok(manageJson(put(item), update.replace("true", "false") + "}"));
            assertError(access(code, INVITE), 400, "CODE_INACTIVE");
            ok(manageDelete(code + "/invitation-codes/" + id));
            assertError(access(code, INVITE), 404, "CODE_NOT_FOUND");
            assertThat(data(ok(manageGet(code + "/invitation-codes"))).isEmpty()).isTrue();
        }
    }

    @Test
    void sharedVerifyKeepsTypeSpecificDetailAndFeatureRoutesEnforceTypes() throws Exception {
        String message = event("MESSAGE", null, null);
        invite(message, INVITE, 1, null);
        JsonNode messageVerify = data(ok(access(message, " t-010_ab ")));
        assertThat(messageVerify.path("type").asString()).isEqualTo("MESSAGE");
        assertThat(messageVerify.path("detail").propertyNames()).containsExactlyInAnyOrder("submitted", "canRewrite", "messageId");
        for (String suffix : List.of("rewards", "results")) {
            assertError(participantDrawGet(message, suffix, INVITE), 400, "CONTENT_TYPE_INVALID");
            assertError(manageGet(message + "/draw/" + suffix), 400, "CONTENT_TYPE_INVALID");
        }
        assertError(rewardDraw(message), 400, "CONTENT_TYPE_INVALID");

        String draw = event("DRAW", START, END);
        invite(draw, INVITE, 2, null);
        assertThat(detail(draw).has("submissionStatus")).isFalse();
        assertThat(detail(message).path("type").asString()).isEqualTo("MESSAGE");
        assertError(send(draw, "wrong feature"), 400, "CONTENT_TYPE_INVALID");
        assertError(manageGet(draw + "/message/summary"), 400, "CONTENT_TYPE_INVALID");
        ok(access(draw, "t-010_ab"));
        JsonNode drawVerify = data(ok(access(draw, INVITE)));
        assertThat(drawVerify.path("type").asString()).isEqualTo("DRAW");
        assertThat(drawVerify.path("detail").propertyNames())
                .containsExactlyInAnyOrder("name", "remainingCount", "canDraw", "drawStatus");
        assertThat(drawVerify.path("detail").path("remainingCount").asInt()).isEqualTo(2);
        assertError(rewardDraw(draw), 400, "NO_AVAILABLE_REWARD");
        assertError(createContent("QUIZ", null, null, null), 400, "CONTENT_TYPE_INVALID");
        assertError(createContent("MESSAGEBOX", null, null, null), 400, "VALIDATION_FAILED");
        assertThat(data(ok(updateContent(draw, "MESSAGE"))).path("type").asString()).isEqualTo("DRAW");
        assertThat(data(ok(updateContent(message, "DRAW"))).path("type").asString()).isEqualTo("MESSAGE");
        assertThat(detail(message).path("description").isNull()).isTrue();
        assertThat(data(ok(createContent("MESSAGE", null, null, null))).path("description").isNull()).isTrue();
    }

    @Test
    void legacyQuizCanBeReadWithoutAddingQuizDrawSupport() throws Exception {
        String code = event("DRAW", null, null);
        invite(code, INVITE, 1, null);
        jdbc.update("update contents set type = 'QUIZ' where code = ?", code);

        assertThat(detail(code).path("type").asString()).isEqualTo("QUIZ");
        assertThat(data(ok(updateContent(code, "DRAW"))).path("type").asString()).isEqualTo("QUIZ");
        assertError(rewardDraw(code), 400, "CONTENT_TYPE_INVALID");
        assertError(access(code, INVITE), 400, "CONTENT_TYPE_INVALID");
    }

    @Test
    void messageBasicInfoUpdateReplacesDatesAndControlsSubmission() throws Exception {
        String code = event("MESSAGE", null, null);
        invite(code, INVITE, 1, null);
        String path = MANAGE + "/" + code;
        String body = "{\"type\":\"MESSAGE\",\"title\":\"Changed\",\"description\":\"New question\",\"startAt\":\"2026-12-01T00:01:00Z\"}";
        String visitor = createIdentity();
        assertError(mvc.perform(auth(json(put(path), body), visitor)).andReturn(), 404, "CONTENT_NOT_FOUND");
        ok(mvc.perform(auth(json(put(path), body), owner)).andReturn());
        assertThat(data(ok(manageGet(code))).path("title").asString()).isEqualTo("Changed");
        assertThat(detail(code).path("description").asString()).isEqualTo("New question");
        assertThat(detail(code).path("submissionStatus").asString()).isEqualTo("SCHEDULED");
        assertError(send(code, "entry"), 400, "CONTENT_NOT_STARTED");
        String endOnly = "{\"type\":\"MESSAGE\",\"title\":\"Changed\",\"description\":\"New question\",\"startAt\":null,\"endAt\":\"2026-12-01T00:01:00Z\"}";
        ok(mvc.perform(auth(json(put(path), endOnly), owner)).andReturn());
        assertThat(detail(code).path("submissionStatus").asString()).isEqualTo("OPEN");
        time.set(END);
        assertThat(detail(code).path("submissionStatus").asString()).isEqualTo("CLOSED");
        assertError(send(code, "entry"), 400, "CONTENT_EXPIRED");
        String invalid = "{\"type\":\"MESSAGE\",\"title\":\"Changed\",\"description\":\"New question\",\"startAt\":\"2026-12-01T00:01:00Z\",\"endAt\":\"2026-12-01T00:01:00Z\"}";
        assertError(mvc.perform(auth(json(put(path), invalid), owner)).andReturn(), 400, "CONTENT_PERIOD_INVALID");
        String reversed = invalid.replace("2026-12-01T00:01:00Z\",\"endAt", "2026-12-01T00:02:00Z\",\"endAt");
        assertError(mvc.perform(auth(json(put(path), reversed), owner)).andReturn(), 400, "CONTENT_PERIOD_INVALID");
        String clear = "{\"type\":\"MESSAGE\",\"title\":\"Changed\",\"description\":\"New question\",\"endAt\":null}";
        ok(mvc.perform(auth(json(put(path), clear), owner)).andReturn());
        assertThat(detail(code).path("submissionStatus").asString()).isEqualTo("OPEN");
        ok(send(code, "entry"));
    }

    @Test
    void deletingMessageEventPreservesDataAndBlocksAccess() throws Exception {
        String code = event("MESSAGE", null, null);
        long invitation = invite(code, INVITE, 1, null);
        long message = data(ok(send(code, "preserved"))).path("messageId").asLong();
        ok(managePost(code + "/message/draw"));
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
        for (String path : List.of("/message/summary", "/message", "/message/" + message)) {
            assertError(manageGet(code + path), 404, "CONTENT_NOT_FOUND");
        }
        assertError(managePost(code + "/message/draw"), 404, "CONTENT_NOT_FOUND");
        assertError(manageDelete(code + "/message/" + message), 404, "CONTENT_NOT_FOUND");
        assertError(manageInvitationGet(code, invitation), 404, "CONTENT_NOT_FOUND");
        assertError(createInvitation(code, "NEW", 1, null), 404, "CONTENT_NOT_FOUND");
        assertThat(jdbc.queryForObject("select body from messages where id = ?", String.class, message)).isEqualTo("preserved");
        assertThat(jdbc.queryForObject("select drawn_at from messages where id = ?", Object.class, message)).isNotNull();
        assertThat(jdbc.queryForObject("select code from invitation_codes where id = ?", String.class, invitation)).isEqualTo(INVITE);
    }

    @Test
    void eventDeletionBlocksWaitingSubmission() throws Exception {
        String code = event("MESSAGE", null, null);
        long invitation = invite(code, INVITE, 1, null);
        raceBehindOwnerLock(code, () -> manageDelete(code), () -> send(code, "late"), 404, "CONTENT_NOT_FOUND");
        assertThat(used(invitation)).isZero();
    }

    @Test
    void springdocDescribesNewPathsAndDiscriminatesVerifyDetail() throws Exception {
        JsonNode spec = body(ok(mvc.perform(get("/v3/api-docs")).andReturn()));
        JsonNode paths = spec.path("paths");
        String participant = DRAW + "{contentCode}";
        String management = MANAGE + "/{contentCode}";
        Map<String, List<String>> expected = Map.ofEntries(
                Map.entry(MANAGE, List.of("get", "post")),
                Map.entry(management, List.of("get", "put", "delete")),
                Map.entry(management + "/invitation-codes", List.of("get", "post")),
                Map.entry(management + "/invitation-codes/batch", List.of("post")),
                Map.entry(management + "/invitation-codes/{invitationCodeId}", List.of("get", "put", "delete")),
                Map.entry(management + "/draw/rewards", List.of("get", "post")),
                Map.entry(management + "/draw/rewards/batch", List.of("post", "put", "delete")),
                Map.entry(management + "/draw/rewards/{rewardId}", List.of("get", "put", "delete")),
                Map.entry(management + "/draw/results", List.of("get")),
                Map.entry(management + "/draw/results/{drawResultId}/delivery", List.of("put")),
                Map.entry(management + "/message", List.of("get")),
                Map.entry(management + "/message/summary", List.of("get")),
                Map.entry(management + "/message/{messageId}", List.of("get", "delete")),
                Map.entry(management + "/message/draw", List.of("post")),
                Map.entry(participant, List.of("get")),
                Map.entry(participant + "/verify", List.of("post")),
                Map.entry(participant + "/draw/execute", List.of("post")),
                Map.entry(participant + "/draw/results", List.of("get")),
                Map.entry(participant + "/draw/rewards", List.of("get")),
                Map.entry(participant + "/message", List.of("post")),
                Map.entry(participant + "/message/reset", List.of("post"))
        );
        expected.forEach((path, methods) -> assertThat(paths.path(path).propertyNames())
                .as(path).containsExactlyInAnyOrderElementsOf(methods));
        assertThat(paths.propertyNames()).noneMatch(path -> path.startsWith("/api/draw")
                || path.startsWith("/api/manage/invitation-codes") || path.startsWith("/api/manage/rewards")
                || path.startsWith("/api/manage/draw-results") || path.contains("/messages"));
        var operationIds = new java.util.HashSet<String>();
        paths.forEach(path -> path.forEach(operation -> {
            String id = operation.path("operationId").asString();
            assertThat(id).isNotBlank();
            assertThat(operationIds.add(id)).as(id).isTrue();
        }));

        JsonNode verify = paths.path(participant + "/verify").path("post");
        assertThat(verify.path("operationId").asString()).isEqualTo("verifyInvitation");
        JsonNode notFound = verify.path("responses").path("404");
        assertThat(notFound.path("description").asString())
                .contains("CONTENT_NOT_FOUND는 콘텐츠가 없거나 삭제된 경우", "CODE_NOT_FOUND는 유효한 콘텐츠의 초대가 없거나 폐기된 경우");
        JsonNode notFoundJson = notFound.path("content").path("application/json");
        assertThat(notFoundJson.path("schema").path("$ref").asString()).isEqualTo("#/components/schemas/ApiResponseVoid");
        JsonNode notFoundSchema = dereference(spec, notFoundJson.path("schema"));
        assertThat(notFoundSchema.path("properties").propertyNames())
                .contains("success", "message", "errorCode", "fieldErrors");
        JsonNode examples = notFoundJson.path("examples");
        assertThat(examples.propertyNames()).containsExactlyInAnyOrder("CONTENT_NOT_FOUND", "CODE_NOT_FOUND");
        for (String errorCode : List.of("CONTENT_NOT_FOUND", "CODE_NOT_FOUND")) {
            JsonNode example = examples.path(errorCode).path("value");
            assertThat(example.propertyNames()).containsExactlyInAnyOrder("success", "message", "errorCode");
            assertThat(example.path("success").isBoolean()).isTrue();
            assertThat(example.path("success").asBoolean()).isFalse();
            assertThat(example.path("errorCode").asString()).isEqualTo(errorCode);
            assertThat(example.path("message").asString()).isNotBlank();
        }
        JsonNode request = dereference(spec, verify.path("requestBody").path("content")
                .path("application/json").path("schema"));
        assertThat(request.path("properties").propertyNames()).containsExactly("invitationCode");
        assertThat(request.path("required").get(0).asString()).isEqualTo("invitationCode");
        JsonNode envelope = dereference(spec, verify.path("responses").path("200").path("content")
                .iterator().next().path("schema"));
        JsonNode contract = dereference(spec, envelope.path("properties").path("data"));
        assertThat(contract.path("oneOf").size()).isEqualTo(2);
        assertThat(contract.path("discriminator").path("propertyName").asString()).isEqualTo("type");
        assertThat(contract.path("discriminator").path("mapping").path("DRAW").asString())
                .isEqualTo("#/components/schemas/DrawInvitationVerifyResponse");
        assertThat(contract.path("discriminator").path("mapping").path("MESSAGE").asString())
                .isEqualTo("#/components/schemas/MessageInvitationVerifyResponse");

        JsonNode schemas = spec.path("components").path("schemas");
        assertThat(schemas.path("DrawInvitationVerifyResponse").path("properties").path("type").path("enum").toString())
                .isEqualTo("[\"DRAW\"]");
        assertThat(schemas.path("MessageInvitationVerifyResponse").path("properties").path("type").path("enum").toString())
                .isEqualTo("[\"MESSAGE\"]");
        assertThat(schemas.path("ManagerContentCreateRequest").path("properties").path("type").path("enum").toString())
                .contains("DRAW", "MESSAGE").doesNotContain("QUIZ", "MESSAGEBOX");
        assertThat(schemas.path("DrawInvitationVerifyResponse").path("properties").path("detail").path("$ref").asString())
                .endsWith("/CodeVerifyResponse");
        assertThat(schemas.path("MessageInvitationVerifyResponse").path("properties").path("detail").path("$ref").asString())
                .endsWith("/MessageSubmissionResponse");
        assertThat(schemas.path("ParticipantContentDetailResponse").path("properties").propertyNames())
                .containsExactlyInAnyOrder("code", "type", "title", "description", "createdAt", "startAt", "endAt", "submissionStatus");
        assertThat(schemas.path("ManagerContentUpdateRequest").path("properties").has("type")).isFalse();
        for (String name : List.of("InvitationCodeCreateRequest", "InvitationCodeUpdateRequest", "InvitationCodeBatchCreateItem")) {
            assertThat(schemas.path(name).path("required").toString()).contains("name").doesNotContain("allowedDrawCount");
        }
        assertThat(schemas.path("InvitationCodeCreateRequest").path("properties").propertyNames())
                .containsExactlyInAnyOrder("code", "name", "allowedDrawCount", "expiresAt");
        JsonNode query = paths.path(participant + "/draw/results").path("get").path("parameters");
        assertThat(query.size()).isEqualTo(2);
        assertThat(query.toString()).contains("invitationCode", "query", "contentCode", "path");
        assertThat(paths.path(management + "/message/draw").path("post").path("security").get(0).has("bearerAuth"))
                .isTrue();
    }

    private JsonNode dereference(JsonNode spec, JsonNode schema) {
        return schema.has("$ref") ? spec.at(schema.path("$ref").asString().substring(1)) : schema;
    }

    @Test
    void migratedDrawCodeKeepsResultUsageAndHistoryOnTheLiveInvitation() throws Exception {
        String draw = event("DRAW", null, null);
        String other = event("DRAW", null, null);
        String oldCode = "FORMER-DRAW";
        String newCode = "REISSUED-DRAW";
        long liveId = invite(draw, oldCode, 2, null);
        invite(other, newCode, 2, null);
        ok(manageJson(post(MANAGE + "/" + draw + "/draw/rewards"), """
                {"name":"Prize","weight":1,"stock":2,"active":true}
                """));
        String participant = createIdentity();
        long resultId = data(ok(authenticatedDrawPost(draw, "draw/execute", oldCode, participant)))
                .path("drawResultId").asLong();
        long retiredId = modelMigratedCollision(draw, liveId, oldCode, newCode);
        jdbc.update("""
                update participation_histories set invitation_code = ? where invitation_code = ?
                and content_id = (select id from contents where code = ?)
                """, newCode, oldCode, draw);

        assertThat(myHistory(participant).get(0).path("invitationCode").asString()).isEqualTo(newCode);
        participantIp = "127.0.0.2";
        for (String oldVariant : List.of(oldCode, "former-draw", " Former-Draw ")) {
            assertError(authenticatedDrawPost(draw, "verify", oldVariant, participant), 404, "CODE_NOT_FOUND");
            assertError(authenticatedDrawPost(draw, "draw/execute", oldVariant, participant), 404, "CODE_NOT_FOUND");
            assertError(participantDrawGet(draw, "results", oldVariant), 404, "CODE_NOT_FOUND");
            assertError(participantDrawGet(draw, "rewards", oldVariant), 404, "CODE_NOT_FOUND");
        }
        JsonNode results = data(ok(participantDrawGet(draw, "results", " reIssued-draw ")));
        assertThat(results.get(0).path("drawResultId").asLong()).isEqualTo(resultId);
        assertThat(data(ok(participantDrawGet(other, "results", " reissued-draw "))).isEmpty()).isTrue();
        assertThat(data(ok(participantDrawGet(draw, "rewards", " reissued-draw "))).size()).isEqualTo(1);
        assertThat(data(ok(manageDrawResults(draw, " reissued-draw "))).path("totalElements").asInt()).isEqualTo(1);
        assertThat(data(ok(manageDrawResults(draw, " former-draw "))).path("totalElements").asInt()).isZero();
        assertThat(jdbc.queryForObject("select invitation_code_id from draw_results where id = ?", Long.class, resultId))
                .isEqualTo(liveId);
        assertThat(used(liveId)).isEqualTo(1);

        for (String variant : List.of(newCode, "reissued-draw", " ReIssued-Draw ")) {
            ok(authenticatedDrawPost(draw, "verify", variant, participant));
        }
        ok(authenticatedDrawPost(draw, "draw/execute", " reissued-draw ", participant));
        assertThat(myHistory(participant).size()).isEqualTo(1);
        assertThat(historyCount(draw)).isEqualTo(1);
        assertThat(used(liveId)).isEqualTo(2);
        assertThat(used(retiredId)).isZero();
        assertThat(myHistory(createIdentity()).isEmpty()).isTrue();
    }

    @Test
    void migratedMessageCodeKeepsMessageAndEnforcesInvitationAndOwnerScope() throws Exception {
        String event = event("MESSAGE", null, null);
        String other = event("MESSAGE", null, null);
        String oldCode = "FORMER-MESSAGE";
        String newCode = "REISSUED-MESSAGE";
        long liveId = invite(event, oldCode, 1, null);
        invite(other, newCode, 1, null);
        long message = data(ok(participantPost(event + "/message", Map.of("invitationCode", oldCode,
                "body", "Synthetic private message")))).path("messageId").asLong();
        long retiredId = modelMigratedCollision(event, liveId, oldCode, newCode);

        for (String oldVariant : List.of(oldCode, "former-message", " Former-Message ")) {
            assertError(access(event, oldVariant), 404, "CODE_NOT_FOUND");
            assertError(participantPost(event + "/message", Map.of("invitationCode", oldVariant, "body", "entry")),
                    404, "CODE_NOT_FOUND");
            assertError(participantPost(event + "/message/reset", Map.of("invitationCode", oldVariant, "messageId", message)),
                    404, "CODE_NOT_FOUND");
        }
        assertThat(accessDetail(ok(access(event, " reIssued-message "))).path("messageId").asLong()).isEqualTo(message);
        assertThat(accessDetail(ok(access(other, " reissued-message "))).path("submitted").asBoolean()).isFalse();
        assertThat(jdbc.queryForObject("select invitation_code_id from messages where id = ?", Long.class, message))
                .isEqualTo(liveId);
        assertThat(used(liveId)).isEqualTo(1);
        assertError(participantPost(other + "/message/reset", Map.of("invitationCode", newCode, "messageId", message)),
                404, "MESSAGE_NOT_FOUND");
        String managementPath = event + "/message/" + message;
        assertError(mvc.perform(auth(get(MANAGE + "/" + managementPath), createIdentity())).andReturn(),
                404, "CONTENT_NOT_FOUND");
        assertThat(data(ok(manageGet(managementPath))).path("body").asString()).isEqualTo("Synthetic private message");

        ok(participantPost(event + "/message/reset", Map.of("invitationCode", " reissued-mEssage ", "messageId", message)));
        assertThat(used(liveId)).isZero();
        assertThat(used(retiredId)).isZero();
        assertThat(historyCount(event)).isZero();
    }

    private long modelMigratedCollision(String content, long liveId, String oldCode, String newCode) throws Exception {
        // Model the post-cleanup state of a deleted lowercase code and a live uppercase collision.
        jdbc.update("update invitation_codes set code = ? where id = ?", newCode, liveId);
        long retiredId = invite(content, oldCode, 1, null);
        ok(manageDelete(content + "/invitation-codes/" + retiredId));
        return retiredId;
    }

    private MvcResult authenticatedDrawPost(String content, String path, String invitation, String token) throws Exception {
        String payload = mapper.writeValueAsString(Map.of("invitationCode", invitation));
        return mvc.perform(auth(json(post(DRAW + content + "/" + path), payload), token)).andReturn();
    }

    private JsonNode myHistory(String token) throws Exception {
        return data(ok(mvc.perform(auth(get("/api/me/participation-histories"), token)).andReturn())).path("content");
    }

    @Test
    void drawRoutesShareThePerCodeLimitAcrossRequestVariants() throws Exception {
        String draw = event("DRAW", null, null);
        invite(draw, INVITE, 1, null);
        for (int i = 0; i < 3; i++) {
            ok(access(draw, " t-010_ab "));
            ok(participantDrawGet(draw, "results", INVITE));
            ok(participantDrawGet(draw, "rewards", " T-010_aB "));
        }
        assertError(participantPost(draw + "/draw/execute", Map.of("invitationCode", "t-010_Ab")),
                400, "NO_AVAILABLE_REWARD");
        assertError(access(draw, INVITE), 429, "RATE_LIMIT_EXCEEDED");
        assertValidationField(access(draw, "invalid!"), "invitationCode");
    }

    @Test
    void drawLifecycleKeepsHistoryPrivateReadsAndDeliveryScoped() throws Exception {
        String code = event("DRAW", START, END);
        String unrelated = event("DRAW", null, null);
        long invitation = invite(code, INVITE, 2, END);
        String rewards = MANAGE + "/" + code + "/draw/rewards";
        long rewardId = data(ok(manageJson(post(rewards), """
                {"name":"Prize","weight":1,"stock":2,"active":true,"allowDuplicateReward":true}
                """))).path("id").asLong();
        assertThat(data(ok(manageGet(code + "/draw/rewards/" + rewardId))).path("name").asString()).isEqualTo("Prize");

        time.set(START.minusNanos(1));
        assertThat(accessDetail(ok(access(code, INVITE))).path("drawStatus").asString()).isEqualTo("CONTENT_NOT_STARTED");
        assertError(rewardDraw(code), 400, "CONTENT_NOT_STARTED");
        assertThat(historyCount(code)).isZero();

        time.set(START);
        String participant = createIdentity();
        MvcResult verify = mvc.perform(auth(json(post(DRAW + code + "/verify"),
                mapper.writeValueAsString(Map.of("invitationCode", INVITE))), participant)).andReturn();
        assertThat(accessDetail(ok(verify)).path("drawStatus").asString()).isEqualTo("DRAWABLE");
        assertThat(historyCount(code)).isEqualTo(1);
        assertThat(used(invitation)).isZero();

        String executingParticipant = createIdentity();
        MvcResult draw = mvc.perform(auth(json(post(DRAW + code + "/draw/execute"),
                mapper.writeValueAsString(Map.of("invitationCode", INVITE))), executingParticipant)).andReturn();
        assertThat(ok(draw).getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        long resultId = data(draw).path("drawResultId").asLong();
        assertThat(historyCount(code)).isEqualTo(2);
        assertThat(used(invitation)).isEqualTo(1);

        time.set(END);
        assertThat(accessDetail(ok(access(code, INVITE))).path("drawStatus").asString()).isEqualTo("CONTENT_EXPIRED");
        assertError(rewardDraw(code), 400, "CONTENT_EXPIRED");
        time.set(END.plusSeconds(1));
        participantIp = "127.0.0.2";
        assertError(access(code, INVITE), 400, "CODE_EXPIRED");
        assertError(rewardDraw(code), 400, "CODE_EXPIRED");
        assertDrawReads(code, resultId, rewardId);

        ok(manageJson(put(invitationPath(code) + "/" + invitation), """
                {"name":"Guest","allowedDrawCount":2,"active":false,"expiresAt":null}
                """));
        assertError(access(code, INVITE), 400, "CODE_INACTIVE");
        assertError(rewardDraw(code), 400, "CODE_INACTIVE");
        assertDrawReads(code, resultId, rewardId);
        assertThat(historyCount(code)).isEqualTo(2);
        assertThat(used(invitation)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select stock from rewards where id = ?", Integer.class, rewardId)).isEqualTo(1);

        String delivery = "/draw/results/" + resultId + "/delivery";
        assertError(manageJson(put(MANAGE + "/" + unrelated + delivery), "{\"delivered\":true}"),
                404, "DRAW_RESULT_NOT_FOUND");
        assertError(mvc.perform(auth(json(put(MANAGE + "/" + code + delivery), "{\"delivered\":true}"),
                createIdentity())).andReturn(), 404, "CONTENT_NOT_FOUND");
        assertError(manageJson(put(MANAGE + "/" + code + delivery), "{\"delivered\":[]}"),
                400, "VALIDATION_FAILED");
        JsonNode delivered = data(ok(manageJson(put(MANAGE + "/" + code + delivery), "{\"delivered\":true}")));
        assertThat(delivered.path("delivered").asBoolean()).isTrue();
        JsonNode results = data(ok(manageGet(code + "/draw/results")));
        assertThat(results.path("content").get(0).path("drawResultId").asLong()).isEqualTo(resultId);
        ok(manageDelete(code + "/invitation-codes/" + invitation));
        for (String resource : List.of("rewards", "results")) {
            assertError(participantDrawGet(code, resource, INVITE), 404, "CODE_NOT_FOUND");
        }
        ok(manageDelete(code));
        assertError(manageJson(put(MANAGE + "/" + code + delivery), "{\"delivered\":false}"),
                404, "CONTENT_NOT_FOUND");
        assertThat(jdbc.queryForObject("select delivered from draw_results where id = ?", Boolean.class, resultId)).isTrue();
    }

    private int historyCount(String code) {
        return jdbc.queryForObject("""
                select count(*) from participation_histories ph
                join contents c on c.id = ph.content_id where c.code = ?
                """, Integer.class, code);
    }

    private void assertDrawReads(String code, long resultId, long rewardId) throws Exception {
        MvcResult results = ok(participantDrawGet(code, "results", INVITE));
        MvcResult rewards = ok(participantDrawGet(code, "rewards", INVITE));
        assertThat(results.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        assertThat(rewards.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        assertThat(data(results).get(0).path("drawResultId").asLong()).isEqualTo(resultId);
        assertThat(data(rewards).get(0).path("id").asLong()).isEqualTo(rewardId);
    }

    @Test
    void nestedResourcesAndBatchesUsePathScopeAndKeepOwnershipErrors() throws Exception {
        String first = event("DRAW", null, null);
        String second = event("DRAW", null, null);
        long invitation = invite(first, INVITE, 1, null);
        String wrongInvitation = "/" + second + "/invitation-codes/" + invitation;
        String invitationJson = "{\"name\":\"Guest\",\"allowedDrawCount\":1,\"active\":true}";
        assertError(manageGet(wrongInvitation.substring(1)), 404, "DRAW_CODE_NOT_FOUND");
        assertError(manageJson(put(MANAGE + wrongInvitation), invitationJson), 404, "DRAW_CODE_NOT_FOUND");
        assertError(manageDelete(wrongInvitation.substring(1)), 404, "DRAW_CODE_NOT_FOUND");
        assertThat(data(ok(manageInvitationGet(first, invitation))).path("id").asLong()).isEqualTo(invitation);

        String rewardBody = "{\"name\":\"Original\",\"weight\":1,\"active\":true}";
        String firstRewards = MANAGE + "/" + first + "/draw/rewards";
        String secondRewards = MANAGE + "/" + second + "/draw/rewards";
        JsonNode batch = data(ok(manageJson(post(firstRewards + "/batch"),
                "{\"contentCode\":\"" + second + "\",\"rewards\":[" + rewardBody + "]}")));
        long firstReward = batch.get(0).path("id").asLong();
        assertThat(batch.get(0).path("contentCode").asString()).isEqualTo(first);
        long secondReward = data(ok(manageJson(post(secondRewards), rewardBody))).path("id").asLong();
        String wrongReward = second + "/draw/rewards/" + firstReward;
        assertError(manageGet(wrongReward), 404, "REWARD_NOT_FOUND");
        assertError(manageJson(put(MANAGE + "/" + wrongReward), rewardBody), 404, "REWARD_NOT_FOUND");
        assertError(manageDelete(wrongReward), 404, "REWARD_NOT_FOUND");

        String batchUpdate = """
                {"rewards":[{"rewardId":%d,"name":"Scoped","weight":1,"active":true},
                            {"rewardId":%d,"name":"Wrong content","weight":1,"active":true}]}
                """.formatted(firstReward, secondReward);
        assertError(manageJson(put(firstRewards + "/batch"), batchUpdate), 404, "REWARD_NOT_FOUND");
        assertThat(data(ok(manageGet(first + "/draw/rewards/" + firstReward))).path("name").asString())
                .isEqualTo("Original");
        assertThat(data(ok(manageJson(put(firstRewards + "/batch"), """
                {"rewards":[{"rewardId":%d,"name":"Updated","poolCount":2,"active":true}]}
                """.formatted(firstReward)))).get(0).path("name").asString()).isEqualTo("Updated");
        ok(manageJson(put(firstRewards + "/" + firstReward), rewardBody));
        String visitor = createIdentity();
        assertError(mvc.perform(auth(get(firstRewards + "/" + secondReward), visitor)).andReturn(),
                403, "FORBIDDEN_CONTENT_ACCESS");
        assertError(mvc.perform(auth(get(invitationPath(first) + "/" + invitation), visitor)).andReturn(),
                403, "FORBIDDEN_CONTENT_ACCESS");
        ok(manageDelete(first + "/draw/rewards/batch"));
        assertThat(data(ok(manageGet(first + "/draw/rewards"))).isEmpty()).isTrue();
        assertError(manageGet(first + "/draw/rewards/" + firstReward), 404, "REWARD_NOT_FOUND");
        ok(manageDelete(second + "/draw/rewards/" + secondReward));
    }

    @Test
    void concurrentDrawsKeepStockAndUsageConsistent() throws Exception {
        String code = event("DRAW", null, null);
        String path = MANAGE + "/" + code;
        long first = invite(code, INVITE, 1, null);
        long second = invite(code, "SECOND_INVITATION", 1, null);
        long reward = data(ok(manageJson(post(path + "/draw/rewards"), """
                {"name":"Last prize","poolCount":1,"active":true}
                """))).path("id").asLong();
        assertThat(race(() -> rewardDraw(code), () -> participantPost(code + "/draw/execute",
                Map.of("invitationCode", "SECOND_INVITATION")))).extracting(this::status).containsExactlyInAnyOrder(200, 400);
        assertThat(used(first) + used(second)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select pool_count from rewards where id = ?", Integer.class, reward)).isZero();
        assertThat(data(ok(manageGet(code + "/draw/results"))).path("totalElements").asInt()).isEqualTo(1);

    }

    @Test
    @EnabledIfEnvironmentVariable(named = "LUCKYDROP_MESSAGE_TEST_POSTGRES_URL", matches = ".+")
    void postgresUniqueConstraintReservesCodesAndRollsBackConflictingBatches(CapturedOutput output) throws Exception {
        String draw = event("DRAW", null, null);
        String message = event("MESSAGE", null, null);
        String reserved = "SYNTHETIC-RESERVED";
        long invitation = invite(draw, reserved, 1, null);
        invite(message, reserved, 1, null);
        MvcResult duplicate = createInvitation(draw, " synthetic-reserved ", 1, null);
        assertError(duplicate, 409, "DRAW_CODE_DUPLICATE");
        assertThat(duplicate.getResponse().getContentAsString()).doesNotContain(reserved, "synthetic-reserved", "23505");
        ok(manageDelete(draw + "/invitation-codes/" + invitation));
        assertError(createInvitation(draw, "Synthetic-Reserved", 1, null), 409, "DRAW_CODE_DUPLICATE");
        assertError(createInvitationBatch(draw, "A-ROLLBACK", " synthetic-reserved "), 409, "DRAW_CODE_DUPLICATE");
        assertThat(data(ok(manageGet(draw + "/invitation-codes"))).isEmpty()).isTrue();

        assertDuplicateRace(() -> createInvitation(draw, " another ", 1, null),
                () -> createInvitation(draw, "aNoThEr", 1, null));
        assertDuplicateRace(() -> createInvitation(draw, " shared ", 1, null),
                () -> createInvitationBatch(draw, "sHaReD"));
        assertDuplicateRace(() -> createInvitationBatch(draw, " LEFT ", "right"),
                () -> createInvitationBatch(draw, " RIGHT ", "left"));
        assertThat(data(ok(manageGet(draw + "/invitation-codes"))).size()).isEqualTo(4);
        assertThat(output.getAll()).doesNotContain(reserved, "synthetic-reserved", "insert into invitation_codes");
        assertThatThrownBy(() -> jdbc.update("update invitation_codes set code = ? where id = ?", "invalid", invitation))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "LUCKYDROP_MESSAGE_TEST_POSTGRES_URL", matches = ".+")
    void invitationWaitingOnUniquenessRollsBackIfContentIsDeleted() throws Exception {
        String content = event("DRAW", null, null);
        String key = "SYNTHETIC-WAIT";
        try (var worker = Executors.newSingleThreadExecutor()) {
            var creation = new TransactionTemplate(transactionManager).execute(tx -> {
                Long id = jdbc.queryForObject("""
                        insert into invitation_codes (code, content_id, allowed_draw_count)
                        select ?, id, 1 from contents where code = ?
                        returning id
                        """, Long.class, key, content);
                var future = worker.submit(() -> createInvitation(content, key, 1, null));
                try {
                    awaitDatabaseLockWaiter("insert into invitation_codes%");
                    ok(manageDelete(content));
                    jdbc.update("delete from invitation_codes where id = ?", id);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                return future;
            });
            assertError(creation.get(10, TimeUnit.SECONDS), 404, "CONTENT_NOT_FOUND");
        }
        assertThat(jdbc.queryForObject("""
                select count(*) from invitation_codes ic join contents c on c.id = ic.content_id where c.code = ?
                """, Integer.class, content)).isZero();
    }

    private void assertDuplicateRace(Callable<MvcResult> first, Callable<MvcResult> second) throws Exception {
        List<MvcResult> creates = race(first, second);
        assertThat(creates).extracting(this::status).containsExactlyInAnyOrder(200, 409);
        assertError(creates.stream().filter(response -> status(response) == 409).findFirst().orElseThrow(),
                409, "DRAW_CODE_DUPLICATE");
    }

    @Test
    void drawResultStockAndUsageRollBackTogether() throws Exception {
        String code = event("DRAW", null, null);
        long invitation = invite(code, INVITE, 1, null);
        long reward = data(ok(manageJson(post(MANAGE + "/" + code + "/draw/rewards"), """
                {"name":"Prize","weight":1,"stock":1,"active":true}
                """))).path("id").asLong();

        rollBack(() -> rewardDraw(code));
        assertThat(used(invitation)).isZero();
        assertThat(lastUsedAt(invitation)).isNull();
        assertThat(jdbc.queryForObject("select stock from rewards where id = ?", Integer.class, reward)).isEqualTo(1);
        assertThat(data(ok(participantDrawGet(code, "results", INVITE))).isEmpty()).isTrue();
        assertThat(data(ok(rewardDraw(code))).path("drawNo").asInt()).isEqualTo(1);
    }

    @Test
    void malformedRequestsUseTheCommonErrorAndLegacyPathsRequireAuthentication() throws Exception {
        String code = event("DRAW", null, null);
        for (String payload : List.of("{}", "{\"invitationCode\":null}", "{\"invitationCode\":\" \"}",
                "{\"invitationCode\":[]}", "{\"invitationCode\":{}}", "{")) {
            assertError(mvc.perform(json(post(DRAW + code + "/verify"), payload)).andReturn(), 400, "VALIDATION_FAILED");
        }
        for (String payload : List.of("{\"type\":\"DRAW\"}", "{\"type\":\"DRAW\",\"title\":[]}",
                "{\"type\":\"MESSAGE\",\"title\":\" \"}", "{\"type\":\"MESSAGE\",\"title\":\"X\",\"startAt\":\"tomorrow\"}")) {
            assertError(manageJson(post(MANAGE), payload), 400, "VALIDATION_FAILED");
        }
        assertError(mvc.perform(get(DRAW + code + "/draw/rewards")).andReturn(), 400, "VALIDATION_FAILED");
        assertError(participantDrawGet(code, "results", " "), 400, "VALIDATION_FAILED");
        assertError(manageGet(code + "/invitation-codes/wrong-id"), 400, "VALIDATION_FAILED");
        assertError(mvc.perform(auth(get(MANAGE + "/" + code + "/draw/results")
                .param("delivered", "bad"), owner)).andReturn(), 400, "VALIDATION_FAILED");
        assertError(mvc.perform(get("/api/draw/contents/" + code)).andReturn(), 401, "UNAUTHORIZED");
        assertThat(status(mvc.perform(auth(get("/api/draw/contents/" + code), owner)).andReturn())).isEqualTo(404);
        assertError(mvc.perform(post(DRAW + code + "/draw/results")).andReturn(), 401, "UNAUTHORIZED");
        assertError(mvc.perform(get(invitationPath(code))).andReturn(), 401, "UNAUTHORIZED");
    }

    @Test
    void malformedBodyValuesStaySeparateFromBeanValidation() throws Exception {
        String code = event("MESSAGE", null, null);
        String invitePath = invitationPath(code);
        for (String count : List.of("\"many\"", "[]", "[1]", "{}")) {
            String item = "{\"code\":\"B\",\"name\":\"Guest\",\"allowedDrawCount\":" + count + "}";
            MvcResult malformed = manageJson(post(invitePath + "/batch"), "{\"invitationCodes\":[" + item + "]}");
            assertError(malformed, 400, "VALIDATION_FAILED");
            assertThat(body(malformed).has("fieldErrors")).isFalse();
        }
        MvcResult blankName = manageJson(post(invitePath + "/batch"),
                "{\"invitationCodes\":[{\"code\":\"B\",\"name\":\" \"}]}");
        assertError(blankName, 400, "VALIDATION_FAILED");
        assertThat(body(blankName).path("fieldErrors").has("invitationCodes[0].name")).isTrue();
        for (String id : List.of("\"many\"", "[]", "[1]", "\" \"", "null")) {
            String reset = "{\"invitationCode\":\"T-010_AB\",\"messageId\":" + id + "}";
            assertError(mvc.perform(json(post(DRAW + code + "/message/reset"), reset)).andReturn(),
                    400, "VALIDATION_FAILED");
        }
        for (String time : List.of("{}", "[]", "[\"2026-12-01T00:00:00Z\"]", "\"2026-13-01T00:00:00Z\"")) {
            String request = "{\"type\":\"MESSAGE\",\"title\":\"Question\",\"startAt\":" + time + "}";
            assertError(manageJson(post(MANAGE), request), 400, "VALIDATION_FAILED");
        }
        ok(manageJson(post(MANAGE),
                "{\"type\":\"MESSAGE\",\"title\":\"Question\",\"startAt\":\"2026-12-01T09:00:00+09:00\"}"));
    }

    @Test
    void sameInvitationAndLastCandidateRacesHaveExactlyOneWinner() throws Exception {
        String code = event("MESSAGE", null, null);
        long invitation = invite(code, INVITE, 1, null);
        assertThat(race(() -> send(code, "one"), () -> send(code, "two")))
                .extracting(this::status).containsExactlyInAnyOrder(200, 409);
        assertThat(used(invitation)).isEqualTo(1);
        assertThat(data(ok(manageGet(code + "/message/summary"))).path("receivedCount").asLong()).isEqualTo(1);
        assertThat(race(() -> managePost(code + "/message/draw"), () -> managePost(code + "/message/draw")))
                .extracting(this::status).containsExactlyInAnyOrder(200, 409);
        assertThat(data(ok(manageGet(code + "/message/summary"))).path("unopenedCount").asLong()).isZero();
    }

    @Test
    void waitingMutationsValidateFreshInvitationAndMessageState() throws Exception {
        String code = event("MESSAGE", null, null);
        long invitation = invite(code, INVITE, 1, null);
        raceBehindOwnerLock(code,
                () -> mvc.perform(auth(json(put(invitationPath(code) + "/" + invitation), "{\"name\":\"Guest\",\"active\":false}"), owner)).andReturn(),
                () -> send(code, "late"), 400, "CODE_INACTIVE");
        assertThat(used(invitation)).isZero();

        String deleteWins = event("MESSAGE", null, null);
        invite(deleteWins, INVITE, 1, null);
        long deletedId = data(ok(send(deleteWins, "remove"))).path("messageId").asLong();
        raceBehindOwnerLock(deleteWins,
                () -> manageDelete(deleteWins + "/message/" + deletedId),
                () -> managePost(deleteWins + "/message/draw"), 409, "NO_UNDRAWN_MESSAGE");
        assertThat(accessDetail(ok(access(deleteWins, INVITE))).path("canRewrite").asBoolean()).isTrue();

        String drawWins = event("MESSAGE", null, null);
        long drawInvitation = invite(drawWins, INVITE, 1, null);
        long drawnId = data(ok(send(drawWins, "keep"))).path("messageId").asLong();
        raceBehindOwnerLock(drawWins, () -> managePost(drawWins + "/message/draw"),
                () -> reset(drawWins, drawnId), 409, "MESSAGE_ALREADY_DRAWN");
        assertThat(used(drawInvitation)).isEqualTo(1);
        assertThat(data(ok(manageGet(drawWins + "/message/" + drawnId))).path("drawn").asBoolean()).isTrue();
    }

    @Test
    void submissionAndResetRollBackWithTheInvitationUseCount() throws Exception {
        String code = event("MESSAGE", null, null);
        long invitation = invite(code, INVITE, 1, null);
        rollBack(() -> send(code, "rollback"));
        assertThat(used(invitation)).isZero();
        assertThat(lastUsedAt(invitation)).isNull();
        assertThat(accessDetail(ok(access(code, INVITE))).path("submitted").asBoolean()).isFalse();

        long messageId = data(ok(send(code, "keep"))).path("messageId").asLong();
        rollBack(() -> reset(code, messageId));
        assertThat(used(invitation)).isEqualTo(1);
        assertThat(lastUsedAt(invitation)).isNotNull();
        assertThat(accessDetail(ok(access(code, INVITE))).path("messageId").asLong()).isEqualTo(messageId);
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
        String code = event("MESSAGE", START, END);
        long invitation = invite(code, INVITE, 1, null);
        raceBehindOwnerLock(code, () -> {
            time.set(END);
            return manageGet(code + "/message/summary");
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
                        awaitDatabaseLockWaiter("%from contents%for%update%");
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

    private void awaitDatabaseLockWaiter(String queryPattern) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            jdbc.execute("select pg_stat_clear_snapshot()");
            Boolean waiting = jdbc.queryForObject("""
                    select exists (
                        select from pg_stat_activity
                        where datname = current_database()
                          and wait_event_type = 'Lock'
                          and lower(query) like ?
                    )
                    """, Boolean.class, queryPattern);
            if (Boolean.TRUE.equals(waiting)) {
                return;
            }
            Thread.sleep(10);
        }
        throw new AssertionError("Peer transaction did not wait on a lock for the expected query");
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
        var request = mapper.createObjectNode().put("code", invitation)
                .put("allowedDrawCount", count).put("name", "Guest");
        if (expiresAt != null) {
            request.put("expiresAt", expiresAt.toString());
        }
        return manageJson(post(invitationPath(code)), request.toString());
    }

    private MvcResult createInvitationBatch(String content, String... codes) throws Exception {
        var request = mapper.createObjectNode();
        var items = request.putArray("invitationCodes");
        for (String code : codes) {
            items.addObject().put("code", code).put("name", "Guest").put("allowedDrawCount", 1);
        }
        return manageJson(post(invitationPath(content) + "/batch"), request.toString());
    }

    private MvcResult manageDrawResults(String content, String filter) throws Exception {
        return mvc.perform(auth(get(MANAGE + "/" + content + "/draw/results")
                .param("invitationCode", filter), owner)).andReturn();
    }

    private void assertValidationField(MvcResult result, String field) throws Exception {
        assertError(result, 400, "VALIDATION_FAILED");
        assertThat(body(result).path("fieldErrors").has(field)).isTrue();
    }

    private JsonNode detail(String code) throws Exception {
        return data(ok(mvc.perform(get(DRAW + code)).andReturn()));
    }

    private int used(long id) {
        return jdbc.queryForObject("select used_draw_count from invitation_codes where id = ?", Integer.class, id);
    }

    private Object lastUsedAt(long id) {
        return jdbc.queryForObject("select last_used_at from invitation_codes where id = ?", Object.class, id);
    }

    private MvcResult access(String code, String invitation) throws Exception {
        return participantPost(code + "/verify", Map.of("invitationCode", invitation));
    }

    private MvcResult send(String code, String text) throws Exception {
        return participantPost(code + "/message", Map.of("invitationCode", INVITE, "body", text));
    }

    private MvcResult reset(String code, long messageId) throws Exception {
        return participantPost(code + "/message/reset", Map.of("invitationCode", INVITE, "messageId", messageId));
    }

    private MvcResult participantPost(String path, Map<String, ?> fields) throws Exception {
        return mvc.perform(participantRequest(json(post(DRAW + path), mapper.writeValueAsString(fields)))).andReturn();
    }

    private MvcResult rewardDraw(String code) throws Exception {
        return participantPost(code + "/draw/execute", Map.of("invitationCode", INVITE));
    }

    private MvcResult participantDrawGet(String code, String resource, String invite) throws Exception {
        return mvc.perform(participantRequest(get(DRAW + code + "/draw/" + resource).param("invitationCode", invite))).andReturn();
    }

    private MockHttpServletRequestBuilder participantRequest(MockHttpServletRequestBuilder request) {
        return request.with(servletRequest -> {
            servletRequest.setRemoteAddr(participantIp);
            return servletRequest;
        });
    }

    private String invitationPath(String code) {
        return MANAGE + "/" + code + "/invitation-codes";
    }

    private MvcResult manageGet(String path) throws Exception {
        return mvc.perform(auth(get(MANAGE + "/" + path), owner)).andReturn();
    }

    private MvcResult manageInvitationGet(String code, long id) throws Exception {
        return manageGet(code + "/invitation-codes/" + id);
    }

    private MvcResult manageJson(MockHttpServletRequestBuilder request, String body) throws Exception {
        return mvc.perform(auth(json(request, body), owner)).andReturn();
    }

    private JsonNode accessDetail(MvcResult response) throws Exception {
        return data(response).path("detail");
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
