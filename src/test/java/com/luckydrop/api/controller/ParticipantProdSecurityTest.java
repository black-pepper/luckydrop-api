package com.luckydrop.api.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "SUPABASE_ISSUER_URI=http://127.0.0.1:1/auth/v1",
        "SUPABASE_SERVICE_ROLE_KEY=test-only"
})
@ActiveProfiles({"prod", "test"})
@AutoConfigureMockMvc
class ParticipantProdSecurityTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @Test
    void prodPermitsOnlyPublishedParticipantOperationsAndStillChecksSuppliedJwt() throws Exception {
        String content = "/api/contents/MISSING";
        mvc.perform(get(content))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("CONTENT_NOT_FOUND"));
        for (String endpoint : new String[]{"/draw/results", "/draw/rewards"}) {
            mvc.perform(get(content + endpoint).param("invitationCode", "INVITE"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.errorCode").value("CODE_NOT_FOUND"));
        }
        mvc.perform(post(content + "/verify").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"invitationCode\":\"INVITE\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("CONTENT_NOT_FOUND"));
        mvc.perform(post(content + "/draw/execute").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"invitationCode\":\"INVITE\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("CODE_NOT_FOUND"));
        mvc.perform(post(content + "/message").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"invitationCode\":\"INVITE\",\"body\":\"entry\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("CONTENT_NOT_FOUND"));
        mvc.perform(post(content + "/message/reset").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"invitationCode\":\"INVITE\",\"messageId\":1}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("CONTENT_NOT_FOUND"));

        mvc.perform(get("/api/draw/contents/MISSING")).andExpect(status().isUnauthorized());
        mvc.perform(get(content + "/verify")).andExpect(status().isUnauthorized());
        mvc.perform(put(content + "/message")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/manage/contents/MISSING/invitation-codes")).andExpect(status().isUnauthorized());
        when(jwtDecoder.decode("invalid")).thenThrow(new BadJwtException("Invalid token"));
        mvc.perform(get(content).header(HttpHeaders.AUTHORIZATION, "Bearer invalid"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
    }
}
