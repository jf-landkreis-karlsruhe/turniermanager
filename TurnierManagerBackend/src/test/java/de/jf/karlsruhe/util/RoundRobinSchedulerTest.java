package de.jf.karlsruhe.util;

import de.jf.karlsruhe.model.base.Team;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.*;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class RoundRobinSchedulerTest {

    private static List<Team> teams(int count) {
        return IntStream.rangeClosed(1, count)
                .mapToObj(i -> Team.builder().id(UUID.randomUUID()).name("Team " + i).build()).toList();
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 3, 4, 5, 14, 22})
    void everyTeamPlaysEveryOtherTeamExactlyOnce(int count) {
        var fixtures = RoundRobinScheduler.generateSortedFixtures(teams(count));

        Set<Set<UUID>> pairs = new HashSet<>();
        fixtures.forEach(f -> pairs.add(Set.of(f.teamA().getId(), f.teamB().getId())));

        assertThat(fixtures).hasSize(count * (count - 1) / 2);
        assertThat(pairs).hasSameSizeAs(fixtures);
    }

    @ParameterizedTest
    @ValueSource(ints = {4, 14, 22})
    void noTeamPlaysTwiceWithinOneRound(int count) {
        var fixtures = RoundRobinScheduler.generateSortedFixtures(teams(count));
        int perRound = count / 2;

        for (int i = 0; i < fixtures.size(); i += perRound) {
            Set<UUID> seen = new HashSet<>();
            fixtures.subList(i, i + perRound).forEach(f -> {
                assertThat(seen.add(f.teamA().getId())).isTrue();
                assertThat(seen.add(f.teamB().getId())).isTrue();
            });
        }
    }

    @Test
    void fewerThanTwoTeamsYieldNoGames() {
        assertThat(RoundRobinScheduler.generateSortedFixtures(null)).isEmpty();
        assertThat(RoundRobinScheduler.generateSortedFixtures(teams(1))).isEmpty();
    }
}
