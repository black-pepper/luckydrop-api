package com.luckydrop.api.controller;

import com.luckydrop.api.common.response.ApiResponse;
import com.luckydrop.api.domain.message.dto.ManagerMessageResponse;
import com.luckydrop.api.domain.message.dto.MessageSummaryResponse;
import com.luckydrop.api.service.ManagerMessageService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/manage/contents/{contentCode}/message")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
public class ManagerMessageController {

    private final ManagerMessageService messageService;

    @Operation(operationId = "getMessageSummary", summary = "소유 이벤트 메시지 집계 조회")
    @GetMapping("/summary")
    public ResponseEntity<ApiResponse<MessageSummaryResponse>> getSummary(@PathVariable @NotBlank String contentCode) {
        return response(messageService.getSummary(contentCode));
    }

    @Operation(operationId = "drawMessage", summary = "미추첨 메시지 한 장 뽑기",
            description = "접수 시작 이후 미삭제·미추첨 메시지를 같은 확률로 뽑는다.")
    @PostMapping("/draw")
    public ResponseEntity<ApiResponse<ManagerMessageResponse>> draw(@PathVariable @NotBlank String contentCode) {
        return response(messageService.draw(contentCode));
    }

    @Operation(operationId = "getMessages", summary = "소유 이벤트의 미삭제 메시지 목록 조회")
    @GetMapping
    public ResponseEntity<ApiResponse<List<ManagerMessageResponse>>> getMessages(@PathVariable @NotBlank String contentCode) {
        return response(messageService.getMessages(contentCode));
    }

    @Operation(operationId = "getMessage", summary = "소유 이벤트의 미삭제 메시지 상세 조회")
    @GetMapping("/{messageId}")
    public ResponseEntity<ApiResponse<ManagerMessageResponse>> getMessage(
            @PathVariable @NotBlank String contentCode, @PathVariable Long messageId) {
        return response(messageService.getMessage(contentCode, messageId));
    }

    @Operation(operationId = "deleteMessage", summary = "소유 이벤트의 미추첨 메시지 삭제",
            description = "메시지를 관리자 조회 및 추첨 대상에서 제외하고 본문과 참가자 사용량을 보존한다.")
    @DeleteMapping("/{messageId}")
    public ResponseEntity<ApiResponse<Void>> delete(@PathVariable @NotBlank String contentCode, @PathVariable Long messageId) {
        messageService.delete(contentCode, messageId);
        return response(null);
    }

    private <T> ResponseEntity<ApiResponse<T>> response(T data) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.ok(data));
    }
}
