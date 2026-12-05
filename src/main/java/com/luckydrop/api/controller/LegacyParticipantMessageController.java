package com.luckydrop.api.controller;

import com.luckydrop.api.common.response.ApiResponse;
import com.luckydrop.api.domain.message.dto.MessageAccessRequest;
import com.luckydrop.api.domain.message.dto.MessageResetRequest;
import com.luckydrop.api.domain.message.dto.MessageSubmissionResponse;
import com.luckydrop.api.domain.message.dto.MessageSubmitRequest;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Deprecated
@Hidden
@RestController
@RequestMapping("/api/draw/contents/{contentCode}")
@RequiredArgsConstructor
public class LegacyParticipantMessageController {

    private final ParticipantMessageController controller;

    @PostMapping("/message-access")
    public ResponseEntity<ApiResponse<MessageSubmissionResponse>> getAccess(
            @PathVariable String contentCode, @Valid @RequestBody MessageAccessRequest request,
            HttpServletRequest httpRequest) {
        return controller.getAccess(contentCode, request, httpRequest);
    }

    @PostMapping("/my-message")
    public ResponseEntity<ApiResponse<MessageSubmissionResponse>> submit(
            @PathVariable String contentCode, @Valid @RequestBody MessageSubmitRequest request,
            HttpServletRequest httpRequest) {
        return controller.submit(contentCode, request, httpRequest);
    }

    @PostMapping("/my-message/reset")
    public ResponseEntity<ApiResponse<MessageSubmissionResponse>> reset(
            @PathVariable String contentCode, @Valid @RequestBody MessageResetRequest request,
            HttpServletRequest httpRequest) {
        return controller.reset(contentCode, request, httpRequest);
    }
}
