package com.luckydrop.api.common.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public enum ErrorCode {

    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "인증 정보가 없습니다."),
    FORBIDDEN(HttpStatus.FORBIDDEN, "접근 권한이 없습니다."),
    TOKEN_EXPIRED(HttpStatus.UNAUTHORIZED, "토큰이 만료되었습니다."),
    USER_NOT_FOUND(HttpStatus.NOT_FOUND, "해당 인증 정보에 매핑된 사용자를 찾을 수 없습니다."),
    USER_ALREADY_DELETED(HttpStatus.BAD_REQUEST, "이미 탈퇴한 사용자입니다."),
    CONTENT_NOT_FOUND(HttpStatus.NOT_FOUND, "존재하지 않는 콘텐츠입니다."),
    CONTENT_ALREADY_DELETED(HttpStatus.BAD_REQUEST, "이미 삭제된 콘텐츠입니다."),
    CONTENT_TYPE_INVALID(HttpStatus.BAD_REQUEST, "콘텐츠 타입이 올바르지 않습니다."),
    CONTENT_PERIOD_INVALID(HttpStatus.BAD_REQUEST, "시작일은 종료일보다 이전이어야 합니다."),
    CONTENT_NOT_STARTED(HttpStatus.BAD_REQUEST, "아직 이벤트 기간이 시작되지 않았습니다."),
    CONTENT_EXPIRED(HttpStatus.BAD_REQUEST, "이벤트 기간이 종료되었습니다."),
    FORBIDDEN_CONTENT_ACCESS(HttpStatus.FORBIDDEN, "본인 소유의 콘텐츠에만 접근할 수 있습니다."),
    CODE_NOT_FOUND(HttpStatus.NOT_FOUND, "존재하지 않는 코드입니다."),
    CODE_INACTIVE(HttpStatus.BAD_REQUEST, "비활성화된 코드입니다."),
    CODE_EXPIRED(HttpStatus.BAD_REQUEST, "만료된 코드입니다."),
    CODE_NO_REMAINING(HttpStatus.BAD_REQUEST, "남은 횟수가 없습니다."),
    PARTICIPANT_INACTIVE(HttpStatus.BAD_REQUEST, "비활성화된 사용자입니다."),
    DRAW_RESULT_NOT_FOUND(HttpStatus.NOT_FOUND, "존재하지 않는 추첨 결과입니다."),
    INQUIRY_NOT_FOUND(HttpStatus.NOT_FOUND, "존재하지 않는 문의입니다."),
    DRAW_CODE_NOT_FOUND(HttpStatus.NOT_FOUND, "존재하지 않는 초대 코드입니다."),
    DRAW_CODE_DUPLICATE(HttpStatus.CONFLICT, "이미 존재하는 초대 코드입니다."),
    PARTICIPANT_NOT_FOUND(HttpStatus.NOT_FOUND, "존재하지 않는 참여자입니다."),
    REWARD_NOT_FOUND(HttpStatus.NOT_FOUND, "존재하지 않는 보상입니다."),
    REWARD_OUT_OF_STOCK(HttpStatus.BAD_REQUEST, "보상 재고가 부족합니다."),
    INVITATION_CODE_ALLOWED_COUNT_REQUIRED(HttpStatus.BAD_REQUEST, "허용 추첨 횟수를 입력해 주세요."),
    INVITATION_CODE_USAGE_EXCEEDED(HttpStatus.BAD_REQUEST, "초대 코드의 사용 횟수를 초과했습니다."),
    NO_AVAILABLE_REWARD(HttpStatus.BAD_REQUEST, "추첨 가능한 보상이 없습니다."),
    VALIDATION_FAILED(HttpStatus.BAD_REQUEST, "요청 값을 확인해주세요."),
    MESSAGE_NOT_FOUND(HttpStatus.NOT_FOUND, "존재하지 않는 메시지입니다."),
    MESSAGE_ALREADY_SUBMITTED(HttpStatus.CONFLICT, "이미 메시지를 제출했습니다."),
    MESSAGE_ALREADY_DRAWN(HttpStatus.CONFLICT, "이미 뽑힌 메시지입니다."),
    NO_UNDRAWN_MESSAGE(HttpStatus.CONFLICT, "추첨 가능한 메시지가 없습니다."),
    VERSUS_CONFLICT(HttpStatus.CONFLICT, "게임 상태가 변경되었습니다. 최신 상태를 다시 조회해 주세요."),
    VERSUS_PARTICIPANT_REQUIRED(HttpStatus.CONFLICT, "접속 중인 참여자가 한 명 이상 필요합니다."),
    VERSUS_TIE(HttpStatus.CONFLICT, "동점인 월드컵 대결은 마감할 수 없습니다."),
    VERSUS_MATCH_NOT_FOUND(HttpStatus.NOT_FOUND, "존재하지 않는 대결입니다."),
    VERSUS_CHAT_NOT_FOUND(HttpStatus.NOT_FOUND, "존재하지 않는 채팅입니다."),
    VERSUS_CHAT_RATE_LIMIT(HttpStatus.TOO_MANY_REQUESTS, "채팅은 3초에 한 번 전송할 수 있습니다."),
    VERSUS_RESULTS_EXPIRED(HttpStatus.GONE, "게임 결과 보관 기한이 끝났습니다."),
    RETRYABLE_ERROR(HttpStatus.SERVICE_UNAVAILABLE, "요청을 처리할 수 없습니다. 잠시 후 다시 시도해주세요."),
    RATE_LIMIT_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS, "요청이 너무 많습니다. 잠시 후 다시 시도해주세요."),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "서버 오류가 발생했습니다.");

    private final HttpStatus status;
    private final String message;

    ErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }
}
