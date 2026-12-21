package com.luckydrop.api.domain.versus.entity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.random.RandomGenerator;

public final class VersusBracket {
    private VersusBracket() {
    }

    public static List<VersusMatch> seed(long contentId, List<Long> optionIds, RandomGenerator random) {
        int size = Integer.highestOneBit(optionIds.size() - 1) * 2;
        List<Long> shuffled = new ArrayList<>(optionIds);
        for (int i = shuffled.size() - 1; i > 0; i--) {
            Collections.swap(shuffled, i, random.nextInt(i + 1));
        }
        List<VersusMatch> result = new ArrayList<>();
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
                var match = new VersusMatch(contentId, round, slot, null, a, b);
                if (round == size && b == null) {
                    match.bye();
                }
                result.add(match);
            }
        }
        for (VersusMatch match : result) {
            if (match.getPhase() == VersusRules.Phase.BYE) {
                int slot = match.getSlotNo();
                result.get(size / 2 + slot / 2).placeWinner(slot, match.getWinnerId());
            }
        }
        return result;
    }
}
