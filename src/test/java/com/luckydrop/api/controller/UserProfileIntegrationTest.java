package com.luckydrop.api.controller;

import com.luckydrop.api.domain.user.entity.User;
import com.luckydrop.api.domain.user.repository.UserRepository;
import com.luckydrop.api.infrastructure.supabase.SupabaseAdminClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"SUPABASE_ISSUER_URI=http://127.0.0.1:1/auth/v1", "SUPABASE_SERVICE_ROLE_KEY=test-only"})
@ActiveProfiles({"prod", "test"})
@AutoConfigureMockMvc
class UserProfileIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @MockitoBean JwtDecoder decoder;
    @MockitoBean SupabaseAdminClient adminClient;

    private String token(UUID id, Object metadata) {
        String token = UUID.randomUUID().toString();
        var builder = Jwt.withTokenValue(token).header("alg", "none").subject(id.toString())
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600));
        if (metadata != null) builder.claim("user_metadata", metadata);
        when(decoder.decode(token)).thenReturn(builder.build());
        return "Bearer " + token;
    }

    @Test
    void suggestionsAreTransientAndOnlyOwnStoredNameCompletesProfile() throws Exception {
        UUID id = UUID.randomUUID();
        String auth = token(id, Map.of("full_name", "Google Name", "name", "Other"));
        mvc.perform(get("/user").header("Authorization", auth)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("Google Name"))
                .andExpect(jsonPath("$.data.profileCompleted").value(false));
        assertThat(users.findByAuthIdAndDeletedAtIsNull(id).orElseThrow().getName()).isNull();
        for (String body : new String[]{"{}", "{\"name\":null}", "{\"name\":\"\"}", "{\"name\":\"   \"}"}) {
            mvc.perform(put("/user").header("Authorization", auth).contentType("application/json").content(body))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(put("/user").header("Authorization", auth).contentType("application/json")
                        .content("{\"name\":\"Google Name\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.profileCompleted").value(true));
        String changed = token(id, Map.of("full_name", "Changed"));
        mvc.perform(get("/user").header("Authorization", changed)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("Google Name"))
                .andExpect(jsonPath("$.data.profileCompleted").value(true));
        assertThat(users.findByAuthIdAndDeletedAtIsNull(id).orElseThrow().getName()).isEqualTo("Google Name");
        mvc.perform(get("/user")).andExpect(status().isUnauthorized());
        mvc.perform(put("/user").contentType("application/json").content("{\"name\":\"x\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void malformedAndMissingMetadataAreIgnored() throws Exception {
        for (Object metadata : new Object[]{"bad", 42, Map.of("full_name", 9, "name", "Fallback"),
                Map.of("full_name", "  ", "name", "Fallback"), Map.of("name", 2)}) {
            UUID id = UUID.randomUUID();
            String auth = token(id, metadata);
            var result = mvc.perform(get("/user").header("Authorization", auth)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.profileCompleted").value(false)).andReturn();
            String json = result.getResponse().getContentAsString();
            if (metadata instanceof Map<?, ?> map && "Fallback".equals(map.get("name"))) {
                assertThat(json).contains("\"name\":\"Fallback\"");
            } else assertThat(json).contains("\"name\":null");
            assertThat(users.findByAuthIdAndDeletedAtIsNull(id).orElseThrow().getName()).isNull();
        }
        mvc.perform(get("/user").header("Authorization", token(UUID.randomUUID(), null)))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("\"name\":null")));
    }

    @Test
    void updateTargetsOnlyAuthenticatedUserAndUnnamedUserCanWithdraw() throws Exception {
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
        mvc.perform(delete("/user").header("Authorization", firstAuth)).andExpect(status().isOk());
        assertThat(users.findByAuthIdAndDeletedAtIsNull(first)).isEmpty();
    }
}
