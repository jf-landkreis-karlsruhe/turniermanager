package de.jf.karlsruhe.service;

import de.jf.karlsruhe.IntegrationTest;
import de.jf.karlsruhe.PlanAssertions;
import de.jf.karlsruhe.model.base.*;
import de.jf.karlsruhe.model.dto.PlannedAgeGroupDTO;
import de.jf.karlsruhe.model.dto.TeamScoreStatsDTO;
import de.jf.karlsruhe.model.dto.StartQualificationDTO;
import de.jf.karlsruhe.model.enums.GameStatus;
import de.jf.karlsruhe.model.enums.RoundType;
import de.jf.karlsruhe.model.enums.ScheduledItemType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import java.time.LocalDateTime;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class GamePlanGeneratorServiceTest extends IntegrationTest {

    @Autowired GameScoreService scoreService;
    @Autowired RoundStatsService statsService;

    @Test
    void qualificationPlansAllGamesWithoutOverlapPerPitch() {
        createTournament();
        AgeGroup group = createAgeGroup("U13", 6, 2);

        generator.startQualification(StartQualificationDTO.fullRoundRobin());

        List<ScheduleItem> planned = itemsOf(group, ScheduledItemType.GAME);
        assertThat(planned).hasSize(15);
        assertThat(planned.getFirst().getStartTime()).isEqualTo(START);
        for (Pitch pitch : pitches.findByAgeGroup(group)) {
            List<ScheduleItem> onPitch = planned.stream()
                    .filter(i -> i.getScheduledPitch().getId().equals(pitch.getId())).toList();
            for (int i = 1; i < onPitch.size(); i++) {
                assertThat(onPitch.get(i).getStartTime())
                        .isEqualTo(onPitch.get(i - 1).getEndTime().plusSeconds(BREAK_SECONDS));
            }
        }
        assertThat(allGames()).extracting(ScheduledGame::getGameNumber).doesNotHaveDuplicates();
    }

    @Test
    void endQualificationSplitsTeamsByRanking() {
        createTournament();
        createAgeGroup("U13", 6, 2);
        generator.startQualification(StartQualificationDTO.fullRoundRobin());
        playAllGamesLowerTeamNumberWins();

        generator.endQualification(3, "Hauptrunde");

        assertThat(teamNamesOfLeague("Liga 1 (U13)"))
                .containsExactlyInAnyOrder("U13 Team 1", "U13 Team 2", "U13 Team 3");
        assertThat(teamNamesOfLeague("Liga 2 (U13)"))
                .containsExactlyInAnyOrder("U13 Team 4", "U13 Team 5", "U13 Team 6");
    }

    @Test
    void qualificationCannotBeStartedTwice() throws Exception {
        createTournament();
        createAgeGroup("U13", 4, 1);
        mvc.perform(post("/turnier/start-qualification")).andExpect(status().isOk());

        mvc.perform(post("/turnier/start-qualification")).andExpect(status().isConflict());

        assertThat(games.count()).isEqualTo(6);
    }

    @Test
    void qualificationWithEndTimeFinishesInTimeAndFairly() {
        createTournament();
        AgeGroup group = createAgeGroup("U13", 22, 2);
        LocalDateTime end = START.plusHours(5);

        PlannedAgeGroupDTO plan = generator.startQualification(new StartQualificationDTO(end, null, null)).getFirst();

        assertThat(itemsOf(group, ScheduledItemType.GAME)).allSatisfy(i -> assertThat(i.getEndTime()).isBeforeOrEqualTo(end));
        assertThat(plan.games()).isEqualTo(40);
        assertThat(plan.minGamesPerTeam()).isEqualTo(3);
        assertThat(plan.maxGamesPerTeam()).isEqualTo(4);
        assertThat(plan.lastEnd()).isBeforeOrEqualTo(end);
    }

    @Test
    void lastGameMayEndExactlyAtTheEndTime() {
        createTournament();
        createAgeGroup("U13", 4, 1);

        var plan = generator.startQualification(
                new StartQualificationDTO(START.plusMinutes(55), null, null)).getFirst();

        assertThat(plan.games()).isEqualTo(4);
        assertThat(plan.lastEnd()).isEqualTo(START.plusMinutes(55));
    }

    @Test
    void reservedBreaksShortenTheQualification() {
        createTournament();
        createAgeGroup("U13", 4, 1);

        var plan = generator.startQualification(
                new StartQualificationDTO(START.plusMinutes(55), 30, null)).getFirst();

        assertThat(plan.games()).isEqualTo(2);
    }

    @Test
    void endTimeThatLeavesTeamsWithoutAGameIsRejected() throws Exception {
        createTournament();
        createAgeGroup("U13", 6, 1);

        mvc.perform(post("/turnier/start-qualification").contentType(MediaType.APPLICATION_JSON)
                .content("{\"endTime\":\"2027-03-20T10:20:00\"}")).andExpect(status().isBadRequest());

        assertThat(rounds.count()).isZero();
        assertThat(games.count()).isZero();
    }

    @Test
    void ageGroupCanStartLaterOnTheCommonSlots() {
        createTournament();
        AgeGroup u13 = createAgeGroup("U13", 6, 1);
        AgeGroup kids = createAgeGroup("Kinder", 4, 1);

        generator.startQualification(new StartQualificationDTO(null, null, Map.of(kids.getId(), START.plusMinutes(40))));

        assertThat(itemsOf(u13, ScheduledItemType.GAME).getFirst().getStartTime()).isEqualTo(START);
        assertThat(itemsOf(kids, ScheduledItemType.GAME).getFirst().getStartTime()).isEqualTo(START.plusMinutes(45));
    }

    @Test
    void ageGroupThatHasNotStartedYetKeepsItsStartInTheFinalStage() {
        createTournament();
        AgeGroup u13 = createAgeGroup("U13", 4, 1);
        AgeGroup kids = createAgeGroup("Kinder", 4, 1);
        generator.startQualification(new StartQualificationDTO(null, null, Map.of(kids.getId(), START.plusHours(3))));
        ScheduledGame first = allGames().getFirst();
        scoreService.updateGameScoreByUuid(first.getId(), 2, 1);

        generator.endQualification(4, "Hauptrunde");

        assertThat(scheduledStarts(u13).getFirst()).isEqualTo(START.plusMinutes(15));
        assertThat(scheduledStarts(kids).getFirst()).isEqualTo(START.plusHours(3));
    }

    @Test
    void finalStageStartsAtTheRequestedTime() throws Exception {
        createTournament();
        AgeGroup group = createAgeGroup("U13", 4, 1);
        generator.startQualification(StartQualificationDTO.fullRoundRobin());
        scoreService.updateGameScoreByUuid(allGames().getFirst().getId(), 2, 1);

        mvc.perform(post("/turnier/end-qualification-detailed").contentType(MediaType.APPLICATION_JSON).content("""
                {"maxTeamsPerLeaguePerAgeGroup":{"%s":4},"playTimeInSeconds":300,"breakTimeInSeconds":60,
                 "roundName":"Hauptrunde","startTime":"2027-03-20T14:00:00"}
                """.formatted(group.getId()))).andExpect(status().isOk());

        assertThat(scheduledStarts(group).getFirst()).isEqualTo(LocalDateTime.of(2027, 3, 20, 14, 0));
        assertThat(scheduledStarts(group).get(1)).isEqualTo(LocalDateTime.of(2027, 3, 20, 14, 6));
    }

    @Test
    void failedRoundChangeKeepsTheQualificationPlan() throws Exception {
        createTournament();
        AgeGroup configured = createAgeGroup("U13", 4, 1);
        createAgeGroup("U17", 4, 1);
        generator.startQualification(StartQualificationDTO.fullRoundRobin());
        long before = games.count();

        // Für U17 fehlt die Ligagröße
        mvc.perform(post("/turnier/end-qualification-detailed").contentType(MediaType.APPLICATION_JSON).content("""
                {"maxTeamsPerLeaguePerAgeGroup":{"%s":2},"playTimeInSeconds":300,"breakTimeInSeconds":60,"roundName":"Hauptrunde"}
                """.formatted(configured.getId()))).andExpect(status().isBadRequest());

        assertThat(games.count()).isEqualTo(before);
        assertThat(rounds.findAll()).extracting(Round::getRoundType).containsExactly(RoundType.QUALIFICATION);
        assertThat(tournaments.findAll().getFirst().getPlayTimeInSeconds()).isEqualTo(PLAY_SECONDS);
    }

    @Test
    void deletingGamesFromATimeKeepsGamesWithResults() {
        createTournament();
        createAgeGroup("U13", 4, 1);
        generator.startQualification(StartQualificationDTO.fullRoundRobin());
        ScheduledGame scored = allGames().get(1);
        scoreService.updateGameScoreByUuid(scored.getId(), 7, 2);

        generator.cancelGamesFromTime(START);

        assertThat(games.findAll()).extracting(ScheduledGame::getId).containsExactly(scored.getId());
    }

    @Test
    void seedingUsesTheSameOrderAsTheDisplayedTable() {
        createTournament();
        createAgeGroup("U13", 12, 2);
        generator.startQualification(StartQualificationDTO.fullRoundRobin());
        // Alles unentschieden: Reihenfolge entscheidet allein der letzte Vergleich
        allGames().forEach(g -> scoreService.updateGameScoreByUuid(g.getId(), 1, 1));

        List<String> table = statsService.getStatsForTournament().leagueTables().getFirst().teams().stream()
                .map(TeamScoreStatsDTO::teamName).toList();
        List<String> seeding = tx.execute(s ->
                generator.rankTeamsByPerformance(leagues.findAll().getFirst()).stream().map(Team::getName).toList());

        assertThat(seeding).isEqualTo(table);
    }

    @Test
    void seedingMatchesTheTableWhenSomeTeamsHaveNotPlayedYet() {
        createTournament();
        createAgeGroup("U13", 9, 2);
        generator.startQualification(StartQualificationDTO.fullRoundRobin());
        // Nur ein Teil ist gespielt: manche Mannschaften haben mehrere Spiele, manche keines
        List<ScheduledGame> played = allGames().stream()
                .filter(g -> !g.getTeamA().getName().endsWith("9") && !g.getTeamB().getName().endsWith("9")).limit(7).toList();
        for (int i = 0; i < played.size(); i++) {
            scoreService.updateGameScoreByUuid(played.get(i).getId(), i % 3, 1);
        }

        List<String> table = statsService.getStatsForTournament().leagueTables().getFirst().teams().stream()
                .map(TeamScoreStatsDTO::teamName).toList();
        List<String> seeding = tx.execute(s ->
                generator.rankTeamsByPerformance(leagues.findAll().getFirst()).stream().map(Team::getName).toList());

        assertThat(seeding).isEqualTo(table);
    }

    @ParameterizedTest
    @CsvSource({"5,3", "4,4", "14,3", "22,4", "7,5"})
    void qualificationWithEndTimeNeverPlansATeamTwiceAtTheSameTime(int teamCount, int pitchCount) {
        createTournament();
        createAgeGroup("U13", teamCount, pitchCount);
        LocalDateTime end = START.plusHours(2);

        PlannedAgeGroupDTO plan = generator.startQualification(new StartQualificationDTO(end, null, null)).getFirst();

        PlanAssertions.assertPlayable(items.findAll(), games.findAll());
        assertThat(plan.lastEnd()).isBeforeOrEqualTo(end);
        assertThat(plan.minGamesPerTeam()).isPositive();
        assertThat(plan.maxGamesPerTeam() - plan.minGamesPerTeam()).isLessThanOrEqualTo(1);
    }

    private List<LocalDateTime> scheduledStarts(AgeGroup group) {
        return itemsOf(group, ScheduledItemType.GAME).stream().filter(i -> i.getStatus() == GameStatus.SCHEDULED)
                .map(ScheduleItem::getStartTime).toList();
    }

    private void playAllGamesLowerTeamNumberWins() {
        for (ScheduledGame game : allGames()) {
            boolean aWins = game.getTeamA().getName().compareTo(game.getTeamB().getName()) < 0;
            scoreService.updateGameScoreByUuid(game.getId(), aWins ? 10 : 5, aWins ? 5 : 10);
        }
    }

    private List<String> teamNamesOfLeague(String name) {
        return tx.execute(s -> leagues.findAll().stream().filter(l -> l.getName().equals(name))
                .flatMap(l -> l.getTeams().stream()).map(Team::getName).toList());
    }
}
