package com.luckydrop.api.controller;

import com.luckydrop.api.common.response.ApiResponse;
import com.luckydrop.api.common.exception.DrawEventException;
import com.luckydrop.api.domain.invitationcode.entity.InvitationCode;
import com.luckydrop.api.domain.message.dto.MessageAccessRequest;
import com.luckydrop.api.domain.message.dto.MessageResetRequest;
import com.luckydrop.api.domain.message.dto.MessageSubmissionResponse;
import com.luckydrop.api.domain.message.dto.MessageSubmitRequest;
import com.luckydrop.api.service.DrawRateLimitService;
import com.luckydrop.api.service.ParticipantMessageService;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.BindException;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/draw/contents/{contentCode}/messages")
@RequiredArgsConstructor
public class ParticipantMessageController {

    private final ParticipantMessageService messageService;
    private final DrawRateLimitService drawRateLimitService;

    @Operation(operationId = "verifyMessageAccess", summary = "메시지 초대 확인 및 제출 상태 조회",
            description = "초대 코드 사용 횟수를 차감하지 않는다. 기존 본문이나 삭제 여부는 응답하지 않는다.")
    @PostMapping("/verify")
    public ResponseEntity<ApiResponse<MessageSubmissionResponse>> getAccess(
            @PathVariable String contentCode, @Valid @RequestBody MessageAccessRequest request,
            BindingResult binding, HttpServletRequest httpRequest) throws BindException {
        rejectInvalid(httpRequest, contentCode, binding);
        String invitationCode = normalizeInvitationCode(httpRequest, contentCode, request.invitationCode());
        drawRateLimitService.checkInvitationCodeRequest(httpRequest, contentCode, invitationCode);
        return response(messageService.getAccess(contentCode, invitationCode));
    }

    @Operation(operationId = "submitMessage", summary = "코드당 메시지 한 통 제출")
    @PostMapping
    public ResponseEntity<ApiResponse<MessageSubmissionResponse>> submit(
            @PathVariable String contentCode, @Valid @RequestBody MessageSubmitRequest request,
            BindingResult binding, HttpServletRequest httpRequest) throws BindException {
        rejectInvalid(httpRequest, contentCode, binding);
        String invitationCode = normalizeInvitationCode(httpRequest, contentCode, request.invitationCode());
        drawRateLimitService.checkExecuteRequest(httpRequest, contentCode, invitationCode);
        return response(messageService.submit(contentCode, invitationCode, request.body()));
    }

    @Operation(operationId = "resetMessageSubmission", summary = "제출 메시지 초기화",
            description = "접수 중에만 초대 코드와 일치하는 미추첨 메시지의 초기화를 허용한다.")
    @PostMapping("/reset")
    public ResponseEntity<ApiResponse<MessageSubmissionResponse>> reset(
            @PathVariable String contentCode, @Valid @RequestBody MessageResetRequest request,
            BindingResult binding, HttpServletRequest httpRequest) throws BindException {
        rejectInvalid(httpRequest, contentCode, binding);
        String invitationCode = normalizeInvitationCode(httpRequest, contentCode, request.invitationCode());
        drawRateLimitService.checkExecuteRequest(httpRequest, contentCode, invitationCode);
        return response(messageService.reset(contentCode, invitationCode, request.messageId()));
    }

    private void rejectInvalid(HttpServletRequest request, String contentCode, BindingResult binding) throws BindException {
        if (binding.hasErrors()) {
            drawRateLimitService.checkContentDetail(request, contentCode);
            throw new BindException(binding);
        }
    }

    private String normalizeInvitationCode(HttpServletRequest request, String contentCode, String code) {
        try {
            return InvitationCode.normalizeMessageCode(code);
        } catch (DrawEventException invalid) {
            drawRateLimitService.checkContentDetail(request, contentCode);
            throw invalid;
        }
    }

    private ResponseEntity<ApiResponse<MessageSubmissionResponse>> response(MessageSubmissionResponse submission) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.ok(submission));
    }
}
