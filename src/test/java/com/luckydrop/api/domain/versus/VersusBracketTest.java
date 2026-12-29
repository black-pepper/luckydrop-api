package com.luckydrop.api.domain.versus;

import com.luckydrop.api.domain.versus.entity.VersusBracket;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Comparator;
import java.util.Objects;
import java.util.Random;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class VersusBracketTest {
    @ParameterizedTest
    @ValueSource(ints = {2, 3, 5, 8})
    void seedsEveryCandidateAndAdvancesByesToTheirAdjacentSlots(int count) {
        var candidates = LongStream.rangeClosed(1, count).boxed().toList();
        var bracket = VersusBracket.seed(1L, candidates, new Random(42));
        int size = Integer.highestOneBit(count - 1) * 2;
        assertThat(bracket).hasSize(size - 1);
        assertThat(bracket.stream().filter(VersusBracket.Seed::bye)).hasSize(size - count);
        assertThat(bracket.stream().filter(seed -> !seed.bye())).hasSize(count - 1);
        assertThat(bracket.stream().map(seed -> seed.match().getRoundNo())).isSortedAccordingTo(Comparator.reverseOrder());
        for (int round = size; round >= 2; round /= 2) {
            int roundSize = round;
            assertThat(bracket.stream().map(VersusBracket.Seed::match)
                    .filter(match -> match.getRoundNo() == roundSize)).hasSize(round / 2)
                    .allMatch(match -> match.getSlotNo() >= 0 && match.getSlotNo() < roundSize / 2);
        }
        assertThat(bracket.stream().filter(seed -> seed.match().getRoundNo() == size)
                .flatMap(seed -> Stream.of(seed.a(), seed.b())).filter(Objects::nonNull))
                .containsExactlyInAnyOrderElementsOf(candidates);
        for (var bye : bracket.stream().filter(VersusBracket.Seed::bye).toList()) {
            var next = bracket.stream().filter(seed -> seed.match().getRoundNo() == bye.match().getRoundNo() / 2
                    && seed.match().getSlotNo() == bye.match().getSlotNo() / 2).findFirst().orElseThrow();
            assertThat(bye.match().getSlotNo() % 2 == 0 ? next.a() : next.b()).isEqualTo(bye.a());
            assertThat(bye.b()).isNull();
        }
    }
}
