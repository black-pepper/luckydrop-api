package com.luckydrop.api.controller;

import com.luckydrop.api.common.response.ApiResponse;
import com.luckydrop.api.domain.versus.dto.VersusRequest;
import com.luckydrop.api.domain.versus.dto.VersusResponse;
import com.luckydrop.api.domain.versus.entity.VersusRules.Side;
import com.luckydrop.api.service.VersusCommandService;
import com.luckydrop.api.service.VersusEventService;
import com.luckydrop.api.service.VersusLifecycleService;
import com.luckydrop.api.service.VersusQueryService;
import com.luckydrop.api.service.VersusQueryService.Screen;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.UUID;

@RestController
@RequestMapping("/api/manage/contents/{contentCode}/versus")
@RequiredArgsConstructor
public class ManagerVersusController {
    private final VersusCommandService commands;
    private final VersusQueryService queries;
    private final VersusLifecycleService lifecycle;
    private final VersusEventService events;

    @GetMapping("/config")
    @Operation(operationId = "getVersusConfiguration", summary = "VS 게임 구성 조회",
            description = "아직 설정하지 않은 밸런스 게임은 questions, 월드컵은 candidates에 빈 배열을 반환한다.")
    public ResponseEntity<ApiResponse<VersusResponse.Config>> configuration(@PathVariable String contentCode) {
        return response(queries.configuration(contentCode));
    }

    @PutMapping("/config")
    @Operation(operationId = "updateVersusConfiguration", summary = "VS 게임 구성 교체",
            description = "밸런스 게임은 질문과 좌우 선택지 한 세트 이상, 월드컵은 후보 두 명 이상을 저장해야 한다.")
    public ResponseEntity<ApiResponse<VersusResponse.Config>> configure(@PathVariable String contentCode,
            @Valid @RequestBody VersusRequest.ConfigUpdate request) {
        return response(commands.updateConfiguration(contentCode, request));
    }

    @PostMapping("/actions")
    @Operation(operationId = "controlVersusGame", summary = "VS 게임 진행 조작",
            description = "CANCEL_LOBBY는 참여 SSE 입장을 종료한다. 다시 개방한 뒤 새로 SSE에 입장한 참여자가 있어야 "
                    + "START할 수 있으며, 없으면 409 VERSUS_PARTICIPANT_REQUIRED를 반환한다. "
                    + "밸런스 질문이 없거나 월드컵 후보가 두 명 미만이면 OPEN_LOBBY와 START에 409 VERSUS_CONFLICT를 반환한다.")
    public ResponseEntity<ApiResponse<VersusResponse.Control>> control(@PathVariable String contentCode,
            @Valid @RequestBody VersusRequest.Control request) {
        return response(commands.control(contentCode, request));
    }

    @PutMapping("/chat-settings")
    @Operation(operationId = "updateVersusChatSettings", summary = "VS 게임 채팅 활성화 설정")
    public ResponseEntity<ApiResponse<VersusResponse.Control>> chatSettings(@PathVariable String contentCode,
            @Valid @RequestBody VersusRequest.ChatSettings request) {
        return response(commands.chatSettings(contentCode, request));
    }

    @PatchMapping("/chats/{chatCode}")
    @Operation(operationId = "hideVersusChat", summary = "VS 게임 채팅 숨기기")
    public ResponseEntity<ApiResponse<Void>> hide(@PathVariable String contentCode, @PathVariable UUID chatCode,
            @Valid @RequestBody VersusRequest.HideChat request) {
        commands.hideChat(contentCode, chatCode, request);
        return response(null);
    }

    @GetMapping("/state")
    @Operation(operationId = "getVersusHostState", summary = "VS 게임 주최자 상태 조회",
            description = "moderationChats에 현재 열린 대결의 숨기지 않은 최근 채팅을 최대 100건 제공한다.")
    public ResponseEntity<ApiResponse<VersusResponse.HostState>> state(@PathVariable String contentCode) {
        lifecycle.reconcile(contentCode);
        return response(queries.host(contentCode));
    }

    @GetMapping("/main")
    @Operation(operationId = "getVersusMainState", summary = "VS 게임 메인 화면 상태 조회")
    public ResponseEntity<ApiResponse<VersusResponse.MainState>> main(@PathVariable String contentCode) {
        lifecycle.reconcile(contentCode);
        return response(queries.main(contentCode));
    }

    @GetMapping("/results")
    @Operation(operationId = "getVersusHostResults", summary = "주최자의 VS 게임 종료 결과 조회")
    public ResponseEntity<ApiResponse<VersusResponse.Results>> results(@PathVariable String contentCode) {
        lifecycle.reconcile(contentCode);
        return response(queries.hostResults(contentCode));
    }

    @GetMapping("/matches/{matchCode}/chats")
    @Operation(operationId = "getVersusHostChats", summary = "주최자의 VS 게임 채팅 이력 조회")
    public ResponseEntity<ApiResponse<VersusResponse.ChatPage>> chats(@PathVariable String contentCode,
            @PathVariable UUID matchCode, @RequestParam Side side, @RequestParam(required = false) UUID cursor) {
        lifecycle.reconcile(contentCode);
        return response(queries.hostChats(contentCode, matchCode, side, cursor));
    }

    @GetMapping(value = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(operationId = "subscribeVersusHost", summary = "VS 게임 주최자 상태 SSE 구독",
            description = "최초 snapshot과 이후 state 이벤트는 주최자 상태 스키마를 사용한다. "
                    + "현재 열린 대결의 채팅 등록과 숨김은 moderationChats에 반영한다.")
    public ResponseEntity<SseEmitter> events(@PathVariable String contentCode, Authentication authentication) {
        return stream(events.manager(contentCode, Screen.HOST, authentication));
    }

    @GetMapping(value = "/main/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(operationId = "subscribeVersusMain", summary = "VS 게임 메인 화면 상태 SSE 구독",
            description = "최초 snapshot과 이후 state 이벤트는 메인 화면 상태 스키마를 사용한다.")
    public ResponseEntity<SseEmitter> mainEvents(@PathVariable String contentCode, Authentication authentication) {
        return stream(events.manager(contentCode, Screen.MAIN, authentication));
    }

    static ResponseEntity<SseEmitter> stream(SseEmitter emitter) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Accel-Buffering", "no").body(emitter);
    }

    static <T> ResponseEntity<ApiResponse<T>> response(T value) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.ok(value));
    }
}
