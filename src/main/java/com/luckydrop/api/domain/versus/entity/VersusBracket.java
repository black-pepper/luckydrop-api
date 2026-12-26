package com.luckydrop.api.domain.versus.entity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.random.RandomGenerator;

public final class VersusBracket {
    private VersusBracket() {
    }

    public record Seed(VersusMatch match, Long a, Long b, boolean bye) {
        Seed place(int ordinal, Long optionId) {
            return ordinal == 0 ? new Seed(match, optionId, b, bye) : new Seed(match, a, optionId, bye);
        }
    }

    public static List<Seed> seed(long contentId, List<Long> optionIds, RandomGenerator random) {
        int size = Integer.highestOneBit(optionIds.size() - 1) * 2;
        List<Long> shuffled = new ArrayList<>(optionIds);
        for (int i = shuffled.size() - 1; i > 0; i--) {
            Collections.swap(shuffled, i, random.nextInt(i + 1));
        }
        List<Seed> result = new ArrayList<>();
        List<Integer> slots = new ArrayList<>();
        for (int i = 0; i < size / 2; i++) {
            slots.add(i);
        }
        // Choose the slots that receive a second candidate independently of the candidate order.
        for (int i = slots.size() - 1; i > 0; i--) {
            Collections.swap(slots, i, random.nextInt(i + 1));
        }
        Long[] second = new Long[size / 2];
        for (int i = size / 2; i < shuffled.size(); i++) {
            second[slots.get(i - size / 2)] = shuffled.get(i);
        }
        for (int round = size; round >= 2; round /= 2) {
            for (int slot = 0; slot < round / 2; slot++) {
                Long a = round == size ? shuffled.get(slot) : null;
                Long b = round == size ? second[slot] : null;
                result.add(new Seed(new VersusMatch(contentId, round, slot, null), a, b, round == size && b == null));
            }
        }
        for (int i = 0; i < size / 2; i++) {
            var seed = result.get(i);
            if (seed.bye()) {
                int nextIndex = size / 2 + i / 2;
                result.set(nextIndex, result.get(nextIndex).place(i % 2, seed.a()));
            }
        }
        return result;
    }
}
