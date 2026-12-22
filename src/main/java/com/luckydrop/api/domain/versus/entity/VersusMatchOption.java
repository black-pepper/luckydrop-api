package com.luckydrop.api.domain.versus.entity;

import com.luckydrop.api.domain.versus.entity.VersusRules.Side;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.List;

@Entity
@Table(name = "versus_match_options")
@IdClass(VersusMatchOption.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class VersusMatchOption {
    @Id
    private Long matchId;
    @Id
    private Long optionId;
    @Column(nullable = false)
    private Long contentId;
    private int ordinal;
    private Long voteCount;

    public VersusMatchOption(VersusMatch match, Long optionId, int ordinal) {
        this.matchId = match.getId();
        this.contentId = match.getContentId();
        this.optionId = optionId;
        this.ordinal = ordinal;
    }

    public void confirm(long count) {
        voteCount = count;
    }

    public record Key(Long matchId, Long optionId) implements Serializable {
    }

    public record Sides(VersusMatchOption a, VersusMatchOption b) {
        public static Sides from(List<VersusMatchOption> assignments) {
            VersusMatchOption a = null;
            VersusMatchOption b = null;
            for (var assignment : assignments) {
                if (assignment.ordinal == 0) {
                    a = assignment;
                } else {
                    b = assignment;
                }
            }
            return new Sides(a, b);
        }

        public Long optionId(Side side) {
            if (side == null) {
                return null;
            }
            var assignment = side == Side.A ? a : b;
            return assignment == null ? null : assignment.optionId;
        }

        public Side sideOf(Long optionId) {
            if (optionId == null) {
                return null;
            }
            if (optionId.equals(optionId(Side.A))) {
                return Side.A;
            }
            if (optionId.equals(optionId(Side.B))) {
                return Side.B;
            }
            throw new IllegalStateException("Option is not assigned to the match");
        }
    }
}
