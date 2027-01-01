package com.luckydrop.api.controller;

import com.luckydrop.api.common.exception.DrawEventException;
import com.luckydrop.api.common.exception.ErrorCode;
import com.luckydrop.api.common.response.ApiResponse;
import com.luckydrop.api.domain.content.dto.ParticipantContentDetailResponse;
import com.luckydrop.api.domain.content.entity.ContentType;
import com.luckydrop.api.domain.invitationcode.dto.InvitationAccessRequest;
import com.luckydrop.api.domain.invitationcode.dto.InvitationVerifyResponse;
import com.luckydrop.api.domain.invitationcode.entity.InvitationCode;
import com.luckydrop.api.domain.drawresult.dto.DrawResponse;
import com.luckydrop.api.domain.drawresult.dto.DrawResultResponse;
import com.luckydrop.api.domain.reward.dto.RewardResponse;
import com.luckydrop.api.service.ContentService;
import com.luckydrop.api.service.DrawRateLimitService;
import com.luckydrop.api.service.DrawService;
import com.luckydrop.api.service.ResultService;
import com.luckydrop.api.service.RewardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/contents/{contentCode}")
@RequiredArgsConstructor
public class DrawController {

    private final ContentService contentService;
    private final DrawRateLimitService drawRateLimitService;
    private final DrawService drawService;
    private final ResultService resultService;
    private final RewardService rewardService;

    @Operation(operationId = "verifyInvitation", summary = "초대 코드 검증",
            description = "사용 횟수를 차감하지 않는다. DRAW에서 인증된 참가자의 접속 이력을 기록한다. "
                    + "전환 기간의 VERSUS 요청은 /versus/verify와 한도를 공유한다.")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200",
            description = "초대 코드 검증 성공", useReturnTypeSchema = true)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404",
            description = "CONTENT_NOT_FOUND는 콘텐츠가 없거나 삭제된 경우, CODE_NOT_FOUND는 유효한 콘텐츠의 초대가 없거나 폐기된 경우다.",
            content = @Content(mediaType = "application/json",
                    schema = @Schema(ref = "#/components/schemas/ApiResponseVoid"),
                    examples = {
                            @ExampleObject(name = "CONTENT_NOT_FOUND", value = """
                                    {"success":false,"message":"존재하지 않는 콘텐츠입니다.","errorCode":"CONTENT_NOT_FOUND"}
                                    """),
                            @ExampleObject(name = "CODE_NOT_FOUND", value = """
                                    {"success":false,"message":"존재하지 않는 코드입니다.","errorCode":"CODE_NOT_FOUND"}
                                    """)
                    }))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "429",
            description = "RATE_LIMIT_EXCEEDED. 초대 코드 검증 한도 초과. Retry-After 초 후 다시 요청한다.",
            headers = @Header(name = HttpHeaders.RETRY_AFTER, schema = @Schema(type = "integer")),
            content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @PostMapping("/verify")
    public ResponseEntity<ApiResponse<InvitationVerifyResponse>> verifyInvitation(
            HttpServletRequest httpServletRequest,
            @PathVariable @NotBlank String contentCode,
            @RequestBody @Valid InvitationAccessRequest request) {
        String invitationCode = InvitationCode.normalizeCode(request.invitationCode());
        ContentType type = drawRateLimitService.knownContentType(contentCode);
        if (type == null) {
            drawRateLimitService.checkUnclassifiedLookup(httpServletRequest, contentCode);
            type = contentService.findActiveType(contentCode);
            drawRateLimitService.rememberContentType(contentCode, type);
        }
        if (type == ContentType.VERSUS) {
            drawRateLimitService.checkVersusVerificationRequest(httpServletRequest, contentCode, invitationCode);
        } else {
            drawRateLimitService.checkInvitationCodeRequest(httpServletRequest, contentCode, invitationCode);
        }
        return privateResponse(contentService.verifyInvitation(contentCode, invitationCode, type));
    }

    @Operation(operationId = "executeRewardDraw", summary = "추첨 실행", description = "콘텐츠 코드와 초대 코드를 함께 받아 해당 참가자 기준으로 실제 추첨을 수행한다.")
    @PostMapping("/draw/execute")
    public ResponseEntity<ApiResponse<DrawResponse>> executeDraw(
            HttpServletRequest httpServletRequest,
            @PathVariable @NotBlank String contentCode,
            @RequestBody @Valid InvitationAccessRequest request) {
        String code = InvitationCode.normalizeCode(request.invitationCode());
        drawRateLimitService.checkExecuteRequest(httpServletRequest, contentCode, code);
        return privateResponse(drawService.draw(contentCode, code));
    }

    @Operation(operationId = "getParticipantContent", summary = "참가자용 콘텐츠 상세 조회", description = "콘텐츠 코드만으로 참가자에게 공개 가능한 콘텐츠 상세 정보를 조회한다.")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "성공", useReturnTypeSchema = true)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "429",
            description = "RATE_LIMIT_EXCEEDED. 콘텐츠 상세 조회 한도 초과. Retry-After 초 후 다시 요청한다.",
            headers = @Header(name = HttpHeaders.RETRY_AFTER, schema = @Schema(type = "integer")),
            content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @GetMapping
    public ResponseEntity<ApiResponse<ParticipantContentDetailResponse>> getContentDetail(
            HttpServletRequest httpServletRequest,
            @Parameter(description = "조회할 콘텐츠 코드", example = "CONTENT-001")
            @PathVariable @NotBlank String contentCode) {
        boolean unclassified = drawRateLimitService.checkContentDetail(httpServletRequest, contentCode);
        ParticipantContentDetailResponse detail;
        try {
            detail = contentService.getDetail(contentCode);
        } catch (DrawEventException failure) {
            if (unclassified && failure.getErrorCode() == ErrorCode.CONTENT_NOT_FOUND) {
                drawRateLimitService.finishContentDetail(httpServletRequest, contentCode, null);
            }
            throw failure;
        }
        if (unclassified) {
            drawRateLimitService.finishContentDetail(httpServletRequest, contentCode, detail.getType());
        }
        ResponseEntity.BodyBuilder response = ResponseEntity.ok();
        if (detail.getSubmissionStatus() != null) {
            response.cacheControl(CacheControl.noStore());
        }
        return response.body(ApiResponse.ok(detail));
    }

    @Operation(operationId = "getParticipantDrawResults", summary = "참가자 추첨 결과 조회", description = "콘텐츠 코드와 초대 코드를 함께 받아 해당 참가자의 추첨 결과 이력을 조회한다.")
    @GetMapping("/draw/results")
    public ResponseEntity<ApiResponse<List<DrawResultResponse>>> getResults(
            HttpServletRequest httpServletRequest,
            @Parameter(description = "참가자가 진입한 콘텐츠 코드", example = "CONTENT-001")
            @PathVariable @NotBlank String contentCode,
            @Parameter(description = InvitationCode.CODE_FORMAT, example = "INVITE-001")
            @RequestParam @NotBlank String invitationCode) {
        String code = InvitationCode.normalizeCode(invitationCode);
        drawRateLimitService.checkInvitationCodeRequest(httpServletRequest, contentCode, code);
        return privateResponse(resultService.getResultsByCode(contentCode, code));
    }

    @Operation(operationId = "getParticipantDrawRewards", summary = "참가자별 보상 목록 조회", description = "콘텐츠 코드와 초대 코드를 함께 받아 해당 참가자 기준으로 현재 추첨 가능한 보상 목록을 조회한다.")
    @GetMapping("/draw/rewards")
    public ResponseEntity<ApiResponse<List<RewardResponse>>> getRewards(
            HttpServletRequest httpServletRequest,
            @Parameter(description = "참가자가 진입한 콘텐츠 코드", example = "CONTENT-001")
            @PathVariable @NotBlank String contentCode,
            @Parameter(description = InvitationCode.CODE_FORMAT, example = "INVITE-001")
            @RequestParam @NotBlank String invitationCode) {
        String code = InvitationCode.normalizeCode(invitationCode);
        drawRateLimitService.checkInvitationCodeRequest(httpServletRequest, contentCode, code);
        return privateResponse(rewardService.getAvailableRewards(contentCode, code));
    }

    private <T> ResponseEntity<ApiResponse<T>> privateResponse(T data) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.ok(data));
    }
}
