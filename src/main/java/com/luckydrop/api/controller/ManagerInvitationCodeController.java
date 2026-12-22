package com.luckydrop.api.controller;

import com.luckydrop.api.common.response.ApiResponse;
import com.luckydrop.api.domain.invitationcode.dto.InvitationCodeBatchCreateRequest;
import com.luckydrop.api.domain.invitationcode.dto.InvitationCodeCreateRequest;
import com.luckydrop.api.domain.invitationcode.dto.InvitationCodeResponse;
import com.luckydrop.api.domain.invitationcode.dto.InvitationCodeUpdateRequest;
import com.luckydrop.api.service.ManagerInvitationCodeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/manage/contents/{contentCode}/invitation-codes")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
public class ManagerInvitationCodeController {

    private final ManagerInvitationCodeService invitationCodeManagerService;

    @Operation(operationId = "getInvitationCodesByContent", summary = "초대 코드 목록 조회")
    @GetMapping
    public ResponseEntity<ApiResponse<List<InvitationCodeResponse>>> getInvitationCodesByContent(
            @PathVariable @NotBlank String contentCode) {
        return ResponseEntity.ok(ApiResponse.ok(invitationCodeManagerService.getInvitationCodesByContent(contentCode)));
    }

    @Operation(operationId = "getInvitationCode", summary = "초대 코드 상세 조회")
    @GetMapping("/{invitationCodeId}")
    public ResponseEntity<ApiResponse<InvitationCodeResponse>> getInvitationCode(
            @PathVariable @NotBlank String contentCode,
            @PathVariable Long invitationCodeId) {
        return ResponseEntity.ok(ApiResponse.ok(invitationCodeManagerService.getInvitationCode(contentCode, invitationCodeId)));
    }

    @Operation(operationId = "createInvitationCode", summary = "초대 코드 생성", description = "MESSAGE는 허용 횟수를 생략할 수 있고 입력값을 무시해 1로 저장한다. DRAW는 0 이상의 허용 횟수가 필수다.")
    @PostMapping
    public ResponseEntity<ApiResponse<InvitationCodeResponse>> createInvitationCode(
            @PathVariable @NotBlank String contentCode,
            @RequestBody @Valid InvitationCodeCreateRequest request) {
        return ResponseEntity.ok(ApiResponse.ok(invitationCodeManagerService.createInvitationCode(contentCode, request)));
    }

    @Operation(operationId = "createInvitationCodes", summary = "초대 코드 일괄 생성", description = "DRAW와 MESSAGE에서 지원한다. MESSAGE의 허용 횟수는 1로 저장한다.")
    @PostMapping("/batch")
    public ResponseEntity<ApiResponse<List<InvitationCodeResponse>>> createInvitationCodes(
            @PathVariable @NotBlank String contentCode,
            @RequestBody @Valid InvitationCodeBatchCreateRequest request) {
        return ResponseEntity.ok(ApiResponse.ok(invitationCodeManagerService.createInvitationCodes(contentCode, request)));
    }

    @Operation(operationId = "updateInvitationCode", summary = "초대 코드 수정", description = "MESSAGE의 허용 횟수 입력은 무시해 1로 유지한다. 만료 시각을 생략하거나 null로 지정하면 만료 제한을 해제한다. DRAW는 0 이상의 허용 횟수가 필수다.")
    @PutMapping("/{invitationCodeId}")
    public ResponseEntity<ApiResponse<InvitationCodeResponse>> updateInvitationCode(
            @PathVariable @NotBlank String contentCode,
            @PathVariable Long invitationCodeId,
            @RequestBody @Valid InvitationCodeUpdateRequest request) {
        return ResponseEntity.ok(ApiResponse.ok(invitationCodeManagerService.updateInvitationCode(contentCode, invitationCodeId, request)));
    }

    @Operation(operationId = "deleteInvitationCode", summary = "초대 코드 폐기")
    @DeleteMapping("/{invitationCodeId}")
    public ResponseEntity<ApiResponse<Void>> deleteInvitationCode(
            @PathVariable @NotBlank String contentCode,
            @PathVariable Long invitationCodeId) {
        invitationCodeManagerService.deleteInvitationCode(contentCode, invitationCodeId);
        return ResponseEntity.ok(ApiResponse.ok(null));
    }
}
