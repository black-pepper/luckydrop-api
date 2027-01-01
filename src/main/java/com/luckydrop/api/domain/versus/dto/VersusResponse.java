package com.luckydrop.api.domain.versus.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.luckydrop.api.domain.versus.entity.VersusRules.Mode;
import com.luckydrop.api.domain.versus.entity.VersusRules.Phase;
import com.luckydrop.api.domain.versus.entity.VersusRules.Side;
import com.luckydrop.api.domain.versus.entity.VersusRules.Status;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public final class VersusResponse {
    private VersusResponse() {
    }

    public record Invitation(Mode mode, Status status, boolean lobbyOpen, String nickname) {
    }

    public record Config(long controlVersion, Mode mode, List<VersusRequest.Question> questions,
                         List<String> candidates) {
    }

    public record Control(long controlVersion, long revision, Status status, UUID currentMatchCode) {
    }

    public record Vote(Side side, long voteVersion, UUID requestId, long revision) {
    }

    public record ChatAccepted(UUID chatCode, OffsetDateTime acceptedAt, long revision) {
    }

    public record ChatReceipt(boolean accepted) {
    }

    public record Chat(@Schema(description = "공개 채팅 식별자") UUID chatCode, String nickname,
                       @Schema(description = "채팅 승인 당시의 선택지") Side side, String body,
                       @Schema(description = "서버 채팅 승인 시각") OffsetDateTime createdAt) {
    }

    public record ModerationChat(UUID chatCode, String nickname, String body, OffsetDateTime createdAt) {
    }

    public record ChatPage(List<Chat> items,
                           @Schema(description = "이전 메시지를 요청할 때 사용할 불투명 커서") UUID nextCursor) {
    }

    public record ParticipantChatPage(
            @Schema(description = "숨기지 않은 채팅, 최신순") List<Chat> items,
            @Schema(description = "다음 조회에서 더 오래된 채팅을 요청할 때 사용할 커서") UUID nextCursor,
            @Schema(description = "이 이력 페이지를 읽은 게임 리비전") long revision) {
    }

    public record ChatWindow(
            @Schema(description = "현재 대결의 숨기지 않은 최신 채팅") List<Chat> items,
            @Schema(description = "현재 대결의 숨기지 않은 전체 채팅 수") long totalCount,
            @Schema(description = "더 오래된 채팅을 조회할 때 사용할 커서") UUID nextCursor) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Match(UUID matchCode, int roundNo, int slotNumber, int slotCount,
                        Integer voteNumber, int voteMatchCount, Phase phase,
                        String question, String a, String b) {
    }

    public record Tally(long aCount, long bCount, Double aRatio, Double bRatio, boolean noResponses) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record FinalMatch(Match match, Tally tally, Side winnerSide) {
    }

    public interface State {
        long revision();
        Status status();
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record HostState(Mode mode, Status status, boolean lobbyOpen, boolean chatEnabled,
                            long revision, long controlVersion, UUID currentMatchCode, List<Match> schedule,
                            @Schema(description = "현재 열린 대결의 숨기지 않은 최근 채팅 최대 100건, 최신순. 중단 중 열린 대결을 포함한다.")
                            List<ModerationChat> moderationChats,
                            Tally finalTally, OffsetDateTime lastActionAt, OffsetDateTime pausedAt,
                            OffsetDateTime completedAt) implements State {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record MainState(Mode mode, Status status, boolean lobbyOpen, boolean chatEnabled,
                            long revision, UUID currentMatchCode, Match match, LiveSide aLive, LiveSide bLive,
                            List<Chat> aRecentChats, List<Chat> bRecentChats, Tally finalTally) implements State {
    }

    public record LiveSide(long count, List<String> nicknames) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ParticipantState(Mode mode, Status status, boolean lobbyOpen, boolean chatEnabled,
                                   @Schema(description = "최신 상태 적용 및 캐시한 채팅 이력 무효화에 사용하는 게임 리비전")
                                   long revision, UUID currentMatchCode, Match match,
                                   @Schema(description = "마감 전 전체 득표수 및 득표율") Tally liveTally,
                                   @Schema(description = "마감 전 A에 투표한 공개 닉네임과 득표수") LiveSide aLive,
                                   @Schema(description = "마감 전 B에 투표한 공개 닉네임과 득표수") LiveSide bLive,
                                   Tally finalTally, ChatWindow chatWindow,
                                   String nickname, @JsonInclude(JsonInclude.Include.ALWAYS) Side side, long voteVersion,
                                   @JsonInclude(JsonInclude.Include.ALWAYS) UUID lastRequestId)
            implements State {
    }

    public record Results(Mode mode, OffsetDateTime completedAt, OffsetDateTime expiresAt,
                          List<FinalMatch> matches, Integer bracketSize, String champion) {
    }
}
