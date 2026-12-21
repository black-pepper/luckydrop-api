package com.luckydrop.api.domain.versus;

import com.luckydrop.api.domain.versus.entity.VersusBracket;
import com.luckydrop.api.domain.versus.entity.VersusMatch;
import com.luckydrop.api.domain.versus.entity.VersusRules.Phase;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Random;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;

class VersusBracketTest {
    @ParameterizedTest
    @ValueSource(ints = {2, 3, 5, 8})
    void seedsEveryCandidateAndAdvancesByesToTheirAdjacentSlots(int count) {
        var candidates = LongStream.rangeClosed(1, count).boxed().toList();
        var bracket = VersusBracket.seed(1L, candidates, new Random(42));
        int size = Integer.highestOneBit(count - 1) * 2;
        assertThat(bracket).hasSize(size - 1);
        assertThat(bracket.stream().filter(match -> match.getPhase() == Phase.BYE)).hasSize(size - count);
        assertThat(bracket.stream().filter(match -> match.getPhase() == Phase.PENDING)).hasSize(count - 1);
        assertThat(bracket.stream().map(VersusMatch::getRoundNo)).isSortedAccordingTo(java.util.Comparator.reverseOrder());
        for (int round = size; round >= 2; round /= 2) {
            int roundSize = round;
            assertThat(bracket.stream().filter(match -> match.getRoundNo() == roundSize)).hasSize(round / 2)
                    .allMatch(match -> match.getSlotNo() >= 0 && match.getSlotNo() < roundSize / 2);
        }
        assertThat(bracket.stream().filter(match -> match.getRoundNo() == size)
                .flatMap(match -> java.util.stream.Stream.of(match.getAId(), match.getBId()))
                .filter(java.util.Objects::nonNull)).containsExactlyInAnyOrderElementsOf(candidates);
        for (var bye : bracket.stream().filter(match -> match.getPhase() == Phase.BYE).toList()) {
            var next = bracket.stream().filter(match -> match.getRoundNo() == bye.getRoundNo() / 2
                    && match.getSlotNo() == bye.getSlotNo() / 2).findFirst().orElseThrow();
            assertThat(bye.getSlotNo() % 2 == 0 ? next.getAId() : next.getBId()).isEqualTo(bye.getWinnerId());
        }
    }
}
