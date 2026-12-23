package de.jf.karlsruhe.util;

import de.jf.karlsruhe.model.base.Team;
import de.jf.karlsruhe.util.RoundRobinScheduler.GamePair;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.*;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class FairFixtureSelectorTest {

    @ParameterizedTest
    @ValueSource(ints = {2, 3, 5, 6, 14, 15, 22})
    void everyLimitIsFairAndUsesTheAvailableTime(int teamCount) {
        List<Team> teams = IntStream.rangeClosed(1, teamCount)
                .mapToObj(i -> Team.builder().id(UUID.randomUUID()).name("Team " + i).build()).toList();
        int all = teamCount * (teamCount - 1) / 2;

        for (int limit = 0; limit <= all + 1; limit++) {
            List<GamePair> selected = FairFixtureSelector.select(teams, limit);

            Map<UUID, Integer> counts = new HashMap<>();
            teams.forEach(t -> counts.put(t.getId(), 0));
            selected.forEach(p -> {
                counts.merge(p.teamA().getId(), 1, Integer::sum);
                counts.merge(p.teamB().getId(), 1, Integer::sum);
            });

            assertThat(selected).doesNotHaveDuplicates().hasSizeBetween(Math.min(all, limit) - teamCount / 2 + 1, limit);
            assertThat(Collections.max(counts.values()) - Collections.min(counts.values()))
                    .as("%d Mannschaften, Limit %d", teamCount, limit).isLessThanOrEqualTo(1);
        }
    }
}
