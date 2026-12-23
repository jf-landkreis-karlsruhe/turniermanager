package de.jf.karlsruhe.util;

import de.jf.karlsruhe.model.base.Pitch;
import de.jf.karlsruhe.model.base.ScheduleItem;
import de.jf.karlsruhe.model.base.Team;
import de.jf.karlsruhe.util.SlotPlanner.PlannedGame;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SlotPlannerTest {

    private static final LocalDateTime START = LocalDateTime.of(2027, 3, 20, 10, 0);
    private static final Duration PLAY = Duration.ofMinutes(10);
    private static final Duration BREAK = Duration.ofMinutes(5);

    /** Größen des letzten Turniers und Fälle, in denen es mehr Felder als gleichzeitig mögliche Spiele gibt. */
    @ParameterizedTest
    @CsvSource({"22,4", "14,2", "14,3", "5,1", "5,2", "5,3", "4,3", "3,2", "2,4", "9,5"})
    void noTeamPlaysTwiceAtTheSameTime(int teamCount, int pitchCount) {
        List<Team> teams = teams(teamCount);

        List<PlannedGame> plan = planner(pitches(pitchCount), List.of()).plan(RoundRobinScheduler.generateSortedFixtures(teams));

        assertThat(plan).hasSize(teamCount * (teamCount - 1) / 2);
        Set<String> occupied = new HashSet<>();
        for (PlannedGame game : plan) {
            assertThat(occupied.add(game.start() + "/" + game.pitch().getId())).as("Feld frei um %s", game.start()).isTrue();
            assertThat(occupied.add(game.start() + "/" + game.pair().teamA().getId())).as("Team A frei um %s", game.start()).isTrue();
            assertThat(occupied.add(game.start() + "/" + game.pair().teamB().getId())).as("Team B frei um %s", game.start()).isTrue();
        }
    }

    @Test
    void largeGroupUsesAllPitches() {
        List<PlannedGame> plan = planner(pitches(4), List.of()).plan(RoundRobinScheduler.generateSortedFixtures(teams(22)));

        // 231 Spiele auf 4 Feldern brauchen mindestens 58 Zeitfenster
        assertThat(plan.stream().map(PlannedGame::start).distinct().count()).isLessThanOrEqualTo(60);
    }

    @Test
    void plansAroundOccupiedTimes() {
        List<Pitch> pitches = pitches(2);
        ScheduleItem pause = ScheduleItem.builder().scheduledPitch(pitches.getFirst())
                .startTime(START.plusMinutes(20)).endTime(START.plusMinutes(35)).build();

        List<PlannedGame> plan = planner(pitches, List.of(pause)).plan(RoundRobinScheduler.generateSortedFixtures(teams(6)));

        assertThat(plan).filteredOn(game -> game.pitch().equals(pitches.getFirst())).extracting(PlannedGame::start)
                .contains(START, START.plusMinutes(45)).doesNotContain(START.plusMinutes(15), START.plusMinutes(30));
        assertThat(plan).filteredOn(game -> game.pitch().equals(pitches.getLast())).extracting(PlannedGame::start)
                .contains(START.plusMinutes(15), START.plusMinutes(30));
    }

    @Test
    void missingPitchesOrPlayTimeAreRejectedInsteadOfPlanningForever() {
        assertThatThrownBy(() -> planner(List.of(), List.of()).plan(RoundRobinScheduler.generateSortedFixtures(teams(4))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SlotPlanner(START, Duration.ZERO, Duration.ZERO, pitches(1), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static SlotPlanner planner(List<Pitch> pitches, List<ScheduleItem> occupied) {
        return new SlotPlanner(START, PLAY, BREAK, pitches, occupied);
    }

    private static List<Team> teams(int count) {
        return IntStream.range(0, count).mapToObj(i -> Team.builder().id(UUID.randomUUID()).name("T" + i).build()).toList();
    }

    private static List<Pitch> pitches(int count) {
        return IntStream.rangeClosed(1, count).mapToObj(i -> Pitch.builder().id(UUID.randomUUID()).name("Feld " + i).build()).toList();
    }
}
