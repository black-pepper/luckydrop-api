package com.luckydrop.api.controller;

import com.luckydrop.api.common.exception.DrawEventException;
import com.luckydrop.api.common.exception.ErrorCode;
import com.luckydrop.api.common.exception.GlobalExceptionHandler;
import com.luckydrop.api.config.ClockConfig;
import com.luckydrop.api.domain.content.entity.Content;
import com.luckydrop.api.domain.content.entity.ContentType;
import com.luckydrop.api.domain.content.repository.ContentRepository;
import com.luckydrop.api.service.VersusLifecycleService;
import com.luckydrop.api.service.VersusQueryService;
import com.luckydrop.api.service.CodeService;
import com.luckydrop.api.service.ParticipantMessageService;
import com.luckydrop.api.service.ContentService;
import com.luckydrop.api.service.DrawRateLimitService;
import com.luckydrop.api.service.DrawService;
import com.luckydrop.api.service.ResultService;
import com.luckydrop.api.service.RewardService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(DrawController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import({GlobalExceptionHandler.class, ClockConfig.class, ContentService.class})
@ActiveProfiles("local")
class DrawControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private CodeService codeService;

    @MockitoBean
    private ContentRepository contentRepository;

    @MockitoBean
    private DrawRateLimitService drawRateLimitService;

    @MockitoBean
    private DrawService drawService;

    @MockitoBean
    private ResultService resultService;

    @MockitoBean
    private RewardService rewardService;

    @MockitoBean
    private ParticipantMessageService participantMessageService;

    @MockitoBean
    private VersusQueryService versusQueryService;

    @MockitoBean
    private VersusLifecycleService versusLifecycleService;

    @Test
    void contentDetailChecksRateLimitBeforeServiceCall() throws Exception {
        when(contentRepository.findByCodeWithUser("CONTENT-001")).thenReturn(Optional.of(
                new Content("CONTENT-001", ContentType.DRAW, null, "Event", null)));
        mockMvc.perform(get("/api/contents/{contentCode}", "CONTENT-001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        verify(drawRateLimitService).checkContentDetail(any(HttpServletRequest.class), eq("CONTENT-001"));
        verify(contentRepository).findByCodeWithUser("CONTENT-001");
    }

    @Test
    void verifyCodeChecksRateLimitBeforeServiceCall() throws Exception {
        when(contentRepository.findActiveTypeByCode("CONTENT-001")).thenReturn(Optional.of(ContentType.DRAW));
        mockMvc.perform(post("/api/contents/CONTENT-001/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"invitationCode\":\" invite-001 \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        var order = inOrder(drawRateLimitService, contentRepository, codeService);
        order.verify(drawRateLimitService).checkContentLookupBudget(any(HttpServletRequest.class), eq("CONTENT-001"));
        order.verify(contentRepository).findActiveTypeByCode("CONTENT-001");
        order.verify(drawRateLimitService).checkInvitationCodeRequest(
                any(HttpServletRequest.class),
                eq("CONTENT-001"),
                eq("INVITE-001")
        );
        order.verify(codeService).verifyCode("CONTENT-001", "INVITE-001");
    }

    @Test
    void rewardsChecksRateLimitBeforeServiceCall() throws Exception {
        mockMvc.perform(get("/api/contents/CONTENT-001/draw/rewards")
                        .param("invitationCode", " invite-001 "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        verify(drawRateLimitService).checkInvitationCodeRequest(
                any(HttpServletRequest.class),
                eq("CONTENT-001"),
                eq("INVITE-001")
        );
        verify(rewardService).getAvailableRewards("CONTENT-001", "INVITE-001");
    }

    @Test
    void resultsChecksRateLimitBeforeServiceCall() throws Exception {
        mockMvc.perform(get("/api/contents/CONTENT-001/draw/results")
                        .param("invitationCode", " invite-001 "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        verify(drawRateLimitService).checkInvitationCodeRequest(
                any(HttpServletRequest.class),
                eq("CONTENT-001"),
                eq("INVITE-001")
        );
        verify(resultService).getResultsByCode("CONTENT-001", "INVITE-001");
    }

    @Test
    void executeChecksRateLimitBeforeServiceCall() throws Exception {
        mockMvc.perform(post("/api/contents/CONTENT-001/draw/execute")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "invitationCode": " invite-001 "
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        verify(drawRateLimitService).checkExecuteRequest(
                any(HttpServletRequest.class),
                eq("CONTENT-001"),
                eq("INVITE-001")
        );
        verify(drawService).draw("CONTENT-001", "INVITE-001");
    }

    @Test
    void returnsTooManyRequestsWhenRateLimitIsExceeded() throws Exception {
        doThrow(new DrawEventException(ErrorCode.RATE_LIMIT_EXCEEDED, 60L))
                .when(drawRateLimitService)
                .checkContentDetail(any(HttpServletRequest.class), eq("CONTENT-001"));

        mockMvc.perform(get("/api/contents/{contentCode}", "CONTENT-001"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "60"))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value("요청이 너무 많습니다. 잠시 후 다시 시도해주세요."));

        verify(contentRepository, never()).findByCodeWithUser("CONTENT-001");
    }
}
