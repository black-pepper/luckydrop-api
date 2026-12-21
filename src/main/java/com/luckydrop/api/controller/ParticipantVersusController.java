package com.luckydrop.api.controller;

import com.luckydrop.api.common.response.ApiResponse;
import com.luckydrop.api.domain.invitationcode.entity.InvitationCode;
import com.luckydrop.api.domain.versus.dto.VersusRequest;
import com.luckydrop.api.domain.versus.dto.VersusResponse;
import com.luckydrop.api.domain.versus.entity.VersusRules.Side;
import com.luckydrop.api.service.DrawRateLimitService;
import com.luckydrop.api.service.VersusCommandService;
import com.luckydrop.api.service.VersusEventService;
import com.luckydrop.api.service.VersusLifecycleService;
import com.luckydrop.api.service.VersusQueryService;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.UUID;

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

    @GetMapping("/state")
    @Operation(operationId = "getVersusParticipantState", summary = "VS 게임 참여자 상태 조회")
    public ResponseEntity<ApiResponse<VersusResponse.ParticipantState>> state(HttpServletRequest servlet,
            @PathVariable String contentCode, @RequestHeader(INVITATION_HEADER) String invitationCode) {
        String invitation = check(servlet, contentCode, invitationCode);
        lifecycle.reconcile(contentCode);
        return response(queries.participant(contentCode, invitation));
    }

    @PutMapping("/matches/{matchCode}/vote")
    @Operation(operationId = "voteInVersusMatch", summary = "VS 게임 투표 변경 또는 취소",
            description = "대결이나 투표 버전이 바뀌어 409가 반환되면 참여자 상태를 다시 조회한다.")
    public ResponseEntity<ApiResponse<VersusResponse.Vote>> vote(HttpServletRequest servlet,
            @PathVariable String contentCode, @PathVariable UUID matchCode,
            @RequestHeader(INVITATION_HEADER) String invitationCode, @Valid @RequestBody VersusRequest.Vote request) {
        return response(commands.vote(contentCode, check(servlet, contentCode, invitationCode), matchCode, request));
    }

    @PostMapping("/matches/{matchCode}/chats")
    @Operation(operationId = "sendVersusChat", summary = "VS 게임 채팅 전송",
            description = "응답이 유실되면 요청 ID로 승인 여부를 조회한다. 전송 간격 위반 시 429, Retry-After 및 retryAt을 반환한다.")
    public ResponseEntity<ApiResponse<VersusResponse.ChatAccepted>> chat(HttpServletRequest servlet,
            @PathVariable String contentCode, @PathVariable UUID matchCode,
            @RequestHeader(INVITATION_HEADER) String invitationCode, @Valid @RequestBody VersusRequest.Chat request) {
        return response(commands.chat(contentCode, check(servlet, contentCode, invitationCode), matchCode, request));
    }

    @GetMapping("/chats/receipts/{requestId}")
    @Operation(operationId = "getVersusChatReceipt", summary = "내 VS 게임 채팅 전송 승인 확인")
    public ResponseEntity<ApiResponse<VersusResponse.ChatReceipt>> receipt(HttpServletRequest servlet,
            @PathVariable String contentCode, @PathVariable UUID requestId,
            @RequestHeader(INVITATION_HEADER) String invitationCode) {
        String invitation = check(servlet, contentCode, invitationCode);
        lifecycle.reconcile(contentCode);
        return response(queries.receipt(contentCode, invitation, requestId));
    }

    @GetMapping("/results")
    @Operation(operationId = "getVersusParticipantResults", summary = "참여자의 VS 게임 종료 결과 조회")
    public ResponseEntity<ApiResponse<VersusResponse.Results>> results(HttpServletRequest servlet,
            @PathVariable String contentCode, @RequestHeader(INVITATION_HEADER) String invitationCode) {
        String invitation = check(servlet, contentCode, invitationCode);
        lifecycle.reconcile(contentCode);
        return response(queries.participantResults(contentCode, invitation));
    }

    @GetMapping("/matches/{matchCode}/chats")
    @Operation(operationId = "getVersusParticipantChats", summary = "참여자의 종료된 VS 게임 채팅 이력 조회")
    public ResponseEntity<ApiResponse<VersusResponse.ChatPage>> chats(HttpServletRequest servlet,
            @PathVariable String contentCode, @PathVariable UUID matchCode,
            @RequestHeader(INVITATION_HEADER) String invitationCode, @RequestParam Side side,
            @RequestParam(required = false) UUID cursor) {
        String invitation = check(servlet, contentCode, invitationCode);
        lifecycle.reconcile(contentCode);
        return response(queries.participantChats(contentCode, invitation, matchCode, side, cursor));
    }

    @GetMapping(value = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(operationId = "subscribeVersusParticipant", summary = "VS 게임 참여 입장 및 참여자 상태 SSE 구독",
            description = "최초 snapshot과 이후 state 이벤트는 참여자 상태 스키마를 사용한다. 재접속 시 최신 상태에서 시작한다.")
    public ResponseEntity<SseEmitter> events(HttpServletRequest servlet, @PathVariable String contentCode,
            @RequestHeader(INVITATION_HEADER) String invitationCode) {
        return stream(events.participant(contentCode, check(servlet, contentCode, invitationCode)));
    }

    private String check(HttpServletRequest request, String contentCode, String rawCode) {
        String code = InvitationCode.normalizeCode(rawCode);
        limits.checkInvitationCodeRequest(request, contentCode, code);
        return code;
    }
}
