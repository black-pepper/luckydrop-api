package com.luckydrop.api.controller;

import com.luckydrop.api.domain.user.repository.UserRepository;
import com.luckydrop.api.infrastructure.supabase.SupabaseAdminClient;
import org.hamcrest.Matcher;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.is;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"SUPABASE_ISSUER_URI=http://127.0.0.1:1/auth/v1", "SUPABASE_SERVICE_ROLE_KEY=test-only"})
@ActiveProfiles({"develop", "test"})
@AutoConfigureMockMvc
class UserProfileIntegrationTest {
    @Autowired private MockMvc mvc;
    @Autowired private UserRepository users;
    @MockitoBean private JwtDecoder decoder;
    @MockitoBean private SupabaseAdminClient adminClient;

    private String token(UUID id, Object metadata) {
        String token = UUID.randomUUID().toString();
        var builder = Jwt.withTokenValue(token).header("alg", "none").subject(id.toString())
                .claim("email", "ignored@example.test")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600));
        if (metadata != null) builder.claim("user_metadata", metadata);
        when(decoder.decode(token)).thenReturn(builder.build());
        return "Bearer " + token;
    }

    @Test
    void newUserGetsSuggestionWithoutPersistingIt() throws Exception {
        UUID id = UUID.randomUUID();
        mvc.perform(get("/user").header("Authorization", token(id, Map.of("full_name", "Google Name"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("Google Name"))
                .andExpect(jsonPath("$.data.profileCompleted").value(false));
        assertThat(users.findByAuthIdAndDeletedAtIsNull(id).orElseThrow().getName()).isNull();
    }

    @Test
    void submittedSuggestionIsStoredAndTakesPrecedenceOverChangedToken() throws Exception {
        UUID id = UUID.randomUUID();
        String auth = token(id, Map.of("full_name", "Google Name"));
        mvc.perform(get("/user").header("Authorization", auth)).andExpect(status().isOk());
        mvc.perform(put("/user").header("Authorization", auth).contentType("application/json")
                        .content("{\"name\":\"Google Name\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.name").value("Google Name"))
                .andExpect(jsonPath("$.data.profileCompleted").value(true));
        mvc.perform(get("/user").header("Authorization", token(id, Map.of("full_name", "Changed"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.name").value("Google Name"))
                .andExpect(jsonPath("$.data.profileCompleted").value(true));
        assertThat(users.findByAuthIdAndDeletedAtIsNull(id).orElseThrow().getName()).isEqualTo("Google Name");
    }

    @ParameterizedTest
    @MethodSource("metadataCases")
    void invalidMetadataIsIgnoredAndValidNamesFollowPriority(Object metadata, Matcher<?> expected) throws Exception {
        UUID id = UUID.randomUUID();
        mvc.perform(get("/user").header("Authorization", token(id, metadata)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").hasJsonPath())
                .andExpect(jsonPath("$.data.name").value(expected))
                .andExpect(jsonPath("$.data.profileCompleted").value(false));
        assertThat(users.findByAuthIdAndDeletedAtIsNull(id).orElseThrow().getName()).isNull();
    }

    static Stream<Arguments> metadataCases() {
        return Stream.of(
                Arguments.of(null, nullValue()),
                Arguments.of("bad", nullValue()),
                Arguments.of(42, nullValue()),
                Arguments.of(List.of("name"), nullValue()),
                Arguments.of(Map.of(), nullValue()),
                Arguments.of(Map.of("full_name", "Primary", "name", "Fallback"), is("Primary")),
                Arguments.of(Map.of("full_name", 9, "name", "Fallback"), is("Fallback")),
                Arguments.of(Map.of("full_name", "  ", "name", "Fallback"), is("Fallback")),
                Arguments.of(Map.of("name", "Fallback"), is("Fallback")),
                Arguments.of(Map.of("full_name", "", "name", "  "), nullValue()),
                Arguments.of(Map.of("full_name", false, "name", 2), nullValue()));
    }

    @ParameterizedTest
    @MethodSource("invalidBodies")
    void rejectsInvalidNames(String body) throws Exception {
        UUID id = UUID.randomUUID();
        String auth = token(id, null);
        mvc.perform(get("/user").header("Authorization", auth)).andExpect(status().isOk());
        mvc.perform(put("/user").header("Authorization", auth).contentType("application/json").content(body))
                .andExpect(status().isBadRequest());
        assertThat(users.findByAuthIdAndDeletedAtIsNull(id).orElseThrow().getName()).isNull();
    }

    static Stream<String> invalidBodies() {
        return Stream.of("{}", "{\"name\":null}", "{\"name\":\"\"}", "{\"name\":\"   \"}");
    }

    @Test
    void rejectsUnauthenticatedRequestsAndFirstPutDoesNotCreateUser() throws Exception {
        mvc.perform(get("/user")).andExpect(status().isUnauthorized());
        mvc.perform(put("/user").contentType("application/json").content("{\"name\":\"x\"}"))
                .andExpect(status().isUnauthorized());
        UUID id = UUID.randomUUID();
        mvc.perform(put("/user").header("Authorization", token(id, null)).contentType("application/json")
                        .content("{\"name\":\"x\"}"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.errorCode").value("USER_NOT_FOUND"));
        assertThat(users.findByAuthIdAndDeletedAtIsNull(id)).isEmpty();
    }

    @Test
    void updateTargetsOnlyAuthenticatedUser() throws Exception {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        String firstAuth = token(first, Map.of("name", "private suggestion"));
        String secondAuth = token(second, null);
        mvc.perform(get("/user").header("Authorization", firstAuth)).andExpect(status().isOk());
        mvc.perform(get("/user").header("Authorization", secondAuth)).andExpect(status().isOk());
        mvc.perform(put("/user").header("Authorization", secondAuth).contentType("application/json")
                        .content("{\"name\":\"Second\",\"userId\":\"" + first + "\"}"))
                .andExpect(status().isOk());
        assertThat(users.findByAuthIdAndDeletedAtIsNull(first).orElseThrow().getName()).isNull();
        assertThat(users.findByAuthIdAndDeletedAtIsNull(second).orElseThrow().getName()).isEqualTo("Second");
    }

    @Test
    void unnamedUserCanWithdraw() throws Exception {
        UUID id = UUID.randomUUID();
        String auth = token(id, null);
        mvc.perform(get("/user").header("Authorization", auth)).andExpect(status().isOk());
        mvc.perform(delete("/user").header("Authorization", auth)).andExpect(status().isOk());
        assertThat(users.findByAuthIdAndDeletedAtIsNull(id)).isEmpty();
        verify(adminClient).deleteUser(id);
    }

    @Test
    void userOpenApiContractIsGenerated() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/user'].get.operationId").value("getCurrentUser"))
                .andExpect(jsonPath("$.paths['/user'].put.operationId").value("updateCurrentUser"))
                .andExpect(jsonPath("$.components.schemas.UserInfo.properties.name.type", containsInAnyOrder("string", "null")))
                .andExpect(jsonPath("$.components.schemas.UserInfo.properties.profileCompleted.type").value("boolean"))
                .andExpect(jsonPath("$.components.schemas.UserInfo.required", hasItem("profileCompleted")))
                .andExpect(jsonPath("$.components.schemas.UserInfo.properties.createdAt.type").value("string"))
                .andExpect(jsonPath("$.components.schemas.UserInfo.properties.createdAt.format").value("date-time"))
                .andExpect(jsonPath("$.components.schemas.UserRequest.required", hasItem("name")));
    }
}
