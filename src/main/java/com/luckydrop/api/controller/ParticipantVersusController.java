package com.luckydrop.api.controller;

import com.luckydrop.api.common.response.ApiResponse;
import com.luckydrop.api.domain.content.entity.ContentType;
import com.luckydrop.api.domain.invitationcode.dto.InvitationAccessRequest;
import com.luckydrop.api.domain.invitationcode.dto.InvitationVerifyResponse;
import com.luckydrop.api.domain.invitationcode.entity.InvitationCode;
import com.luckydrop.api.domain.versus.dto.VersusRequest;
import com.luckydrop.api.domain.versus.dto.VersusResponse;
import com.luckydrop.api.domain.versus.entity.VersusRules.Side;
import com.luckydrop.api.service.ContentService;
import com.luckydrop.api.service.DrawRateLimitService;
import com.luckydrop.api.service.VersusCommandService;
import com.luckydrop.api.service.VersusEventService;
import com.luckydrop.api.service.VersusLifecycleService;
import com.luckydrop.api.service.VersusQueryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.UUID;
import java.util.function.Function;

import static com.luckydrop.api.controller.ManagerVersusController.response;
import static com.luckydrop.api.controller.ManagerVersusController.stream;

@RestController
@RequestMapping("/api/contents/{contentCode}/versus")
@RequiredArgsConstructor
public class ParticipantVersusController {
    public static final String INVITATION_HEADER = "X-Invitation-Code";

    private final DrawRateLimitService limits;
    private final VersusCommandService commands;
    private final VersusQueryService queries;
    private final VersusEventService events;
    private final VersusLifecycleService lifecycle;
    private final ContentService contentService;

    @PostMapping("/verify")
    @Operation(operationId = "verifyVersusInvitation", summary = "VS 게임 초대 코드 검증",
            description = "게임 입장이나 플레이 권한을 부여하지 않는다. 공통 검증 경로의 VERSUS 요청과 한도를 공유한다.")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "성공", useReturnTypeSchema = true)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400",
            description = "VALIDATION_FAILED, CONTENT_TYPE_INVALID, CODE_INACTIVE 또는 CODE_EXPIRED",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404",
            description = "CONTENT_NOT_FOUND 또는 CODE_NOT_FOUND",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "429",
            description = "RATE_LIMIT_EXCEEDED. Retry-After 초 동안 기다린 뒤 다시 요청한다.",
            headers = @Header(name = HttpHeaders.RETRY_AFTER, schema = @Schema(type = "integer")),
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    public ResponseEntity<ApiResponse<InvitationVerifyResponse.Versus>> verify(HttpServletRequest servlet,
            @PathVariable @NotBlank String contentCode, @RequestBody @Valid InvitationAccessRequest request) {
        String invitationCode = InvitationCode.normalizeCode(request.invitationCode());
        limits.checkVersusVerificationRequest(servlet, contentCode, invitationCode);
        var verified = contentService.verifyVersusInvitation(contentCode, invitationCode);
        limits.rememberContentType(contentCode, ContentType.VERSUS);
        return response(verified);
    }

    @GetMapping("/state")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "성공", useReturnTypeSchema = true)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "429",
            description = "RATE_LIMIT_EXCEEDED. Retry-After 초 동안 기다린 뒤 다시 요청한다.",
            headers = @Header(name = HttpHeaders.RETRY_AFTER, schema = @Schema(type = "integer")),
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @Operation(operationId = "getVersusParticipantState", summary = "VS 게임 참여자 실시간 상태 조회",
            description = "현재 대결의 공개 집계·닉네임·최신 채팅과 요청자 본인의 투표 상태를 반환한다.")
    public ResponseEntity<ApiResponse<VersusResponse.ParticipantState>> state(HttpServletRequest servlet,
            @PathVariable String contentCode, @RequestHeader(INVITATION_HEADER) String invitationCode) {
        return response(play(servlet, contentCode, invitationCode, invitation -> {
            lifecycle.reconcile(contentCode);
            return queries.participant(contentCode, invitation);
        }));
    }

    @PutMapping("/matches/{matchCode}/vote")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "성공", useReturnTypeSchema = true)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "429",
            description = "RATE_LIMIT_EXCEEDED. Retry-After 초 동안 기다린 뒤 다시 요청한다.",
            headers = @Header(name = HttpHeaders.RETRY_AFTER, schema = @Schema(type = "integer")),
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @Operation(operationId = "voteInVersusMatch", summary = "VS 게임 투표 변경 또는 취소",
            description = "대결이나 투표 버전이 바뀌어 409가 반환되면 참여자 상태를 다시 조회한다.")
    public ResponseEntity<ApiResponse<VersusResponse.Vote>> vote(HttpServletRequest servlet,
            @PathVariable String contentCode, @PathVariable UUID matchCode,
            @RequestHeader(INVITATION_HEADER) String invitationCode, @Valid @RequestBody VersusRequest.Vote request) {
        return response(play(servlet, contentCode, invitationCode,
                invitation -> commands.vote(contentCode, invitation, matchCode, request)));
    }

    @PostMapping("/matches/{matchCode}/chats")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "성공", useReturnTypeSchema = true)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "429",
            description = "RATE_LIMIT_EXCEEDED 또는 VERSUS_CHAT_RATE_LIMIT. Retry-After는 대기 초, "
                    + "fieldErrors.retryAt은 채팅 간격 위반의 재전송 가능 시각이다.",
            headers = @Header(name = HttpHeaders.RETRY_AFTER, schema = @Schema(type = "integer")),
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(ref = "#/components/schemas/ApiResponseVoid"),
                    examples = {
                        @ExampleObject(name = "RATE_LIMIT_EXCEEDED", value = """
                                {"success":false,"errorCode":"RATE_LIMIT_EXCEEDED","message":"요청이 너무 많습니다. 잠시 후 다시 시도해주세요."}
                                """),
                        @ExampleObject(name = "VERSUS_CHAT_RATE_LIMIT", value = """
                                {"success":false,"errorCode":"VERSUS_CHAT_RATE_LIMIT","message":"채팅은 3초에 한 번 전송할 수 있습니다.","fieldErrors":{"retryAt":"2026-07-01T00:00:03Z"}}
                                """)
                    }))
    @Operation(operationId = "sendVersusChat", summary = "VS 게임 채팅 전송",
            description = "응답이 유실되면 요청 ID로 승인 여부를 조회한다. 전송 간격 위반 시 429, Retry-After 및 retryAt을 반환한다.")
    public ResponseEntity<ApiResponse<VersusResponse.ChatAccepted>> chat(HttpServletRequest servlet,
            @PathVariable String contentCode, @PathVariable UUID matchCode,
            @RequestHeader(INVITATION_HEADER) String invitationCode, @Valid @RequestBody VersusRequest.Chat request) {
        return response(play(servlet, contentCode, invitationCode,
                invitation -> commands.chat(contentCode, invitation, matchCode, request)));
    }

    @GetMapping("/chats/receipts/{requestId}")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "성공", useReturnTypeSchema = true)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "429",
            description = "RATE_LIMIT_EXCEEDED. Retry-After 초 동안 기다린 뒤 다시 요청한다.",
            headers = @Header(name = HttpHeaders.RETRY_AFTER, schema = @Schema(type = "integer")),
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @Operation(operationId = "getVersusChatReceipt", summary = "내 VS 게임 채팅 전송 승인 확인")
    public ResponseEntity<ApiResponse<VersusResponse.ChatReceipt>> receipt(HttpServletRequest servlet,
            @PathVariable String contentCode, @PathVariable UUID requestId,
            @RequestHeader(INVITATION_HEADER) String invitationCode) {
        return response(play(servlet, contentCode, invitationCode, invitation -> {
            lifecycle.reconcile(contentCode);
            return queries.receipt(contentCode, invitation, requestId);
        }));
    }

    @GetMapping("/results")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "성공", useReturnTypeSchema = true)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "429",
            description = "RATE_LIMIT_EXCEEDED. Retry-After 초 동안 기다린 뒤 다시 요청한다.",
            headers = @Header(name = HttpHeaders.RETRY_AFTER, schema = @Schema(type = "integer")),
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @Operation(operationId = "getVersusParticipantResults", summary = "참여자의 VS 게임 종료 결과 조회")
    public ResponseEntity<ApiResponse<VersusResponse.Results>> results(HttpServletRequest servlet,
            @PathVariable String contentCode, @RequestHeader(INVITATION_HEADER) String invitationCode) {
        return response(play(servlet, contentCode, invitationCode, invitation -> {
            lifecycle.reconcile(contentCode);
            return queries.participantResults(contentCode, invitation);
        }));
    }

    @GetMapping("/matches/{matchCode}/chats")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "성공", useReturnTypeSchema = true)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "429",
            description = "RATE_LIMIT_EXCEEDED. Retry-After 초 동안 기다린 뒤 다시 요청한다.",
            headers = @Header(name = HttpHeaders.RETRY_AFTER, schema = @Schema(type = "integer")),
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @Operation(operationId = "getVersusParticipantChats", summary = "VS 게임 참여자의 대결 채팅 이력 조회",
            description = "현재 대결의 양쪽 채팅을 승인 시각의 역순으로 반환한다. 종료 결과는 side를 지정해 확정 대결을 조회한다. "
                    + "상태 리비전이 바뀌면 저장된 이력 페이지를 다시 조회한다.")
    public ResponseEntity<ApiResponse<VersusResponse.ParticipantChatPage>> chats(HttpServletRequest servlet,
            @PathVariable String contentCode, @PathVariable UUID matchCode,
            @RequestHeader(INVITATION_HEADER) String invitationCode,
            @Parameter(description = "생략 시 양쪽 채팅, 지정 시 해당 진영만 조회")
            @RequestParam(required = false) Side side,
            @Parameter(description = "이전 페이지 또는 상태 응답의 nextCursor. 커서보다 오래된 항목만 반환")
            @RequestParam(required = false) UUID cursor,
            @Parameter(description = "페이지 크기. 기본 20건, 최대 50건")
            @RequestParam(required = false) Integer limit) {
        return response(play(servlet, contentCode, invitationCode, invitation -> {
            lifecycle.reconcile(contentCode);
            return queries.participantChats(contentCode, invitation, matchCode, side, cursor, limit);
        }));
    }

    @GetMapping(value = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200",
            description = "snapshot과 state 이벤트의 data는 ParticipantState JSON이다.",
            content = @Content(mediaType = MediaType.TEXT_EVENT_STREAM_VALUE, schema = @Schema(type = "string")))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "429",
            description = "RATE_LIMIT_EXCEEDED. Retry-After 초 동안 기다린 뒤 다시 요청한다.",
            headers = @Header(name = HttpHeaders.RETRY_AFTER, schema = @Schema(type = "integer")),
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @Operation(operationId = "subscribeVersusParticipant", summary = "VS 게임 참여 입장 및 참여자 상태 SSE 구독",
            description = "최초 snapshot과 이후 state 이벤트는 참여자 상태 스키마를 사용한다. 대기 취소 시 기존 연결은 종료된다. "
                    + "다시 개방되면 새 연결의 snapshot을 받은 뒤 조작한다. snapshot/state는 현재 대결의 전체 득표·닉네임과 "
                    + "최신 채팅을 담는다. 리비전 변경 시 저장된 이력은 현재 대결의 채팅 조회 API로 갱신한다.")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409",
            description = "VERSUS_CONFLICT. 대기 미개방, 입장 중 대기 취소, 또는 현재 입장할 수 없는 게임 상태.",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    public ResponseEntity<SseEmitter> events(HttpServletRequest servlet, @PathVariable String contentCode,
            @RequestHeader(INVITATION_HEADER) String invitationCode) {
        return stream(play(servlet, contentCode, invitationCode, invitation -> events.participant(contentCode, invitation)));
    }

    private <T> T play(HttpServletRequest request, String contentCode, String rawCode, Function<String, T> operation) {
        String code = InvitationCode.normalizeCode(rawCode);
        return limits.playVersus(request, contentCode, code, () -> operation.apply(code));
    }
}
