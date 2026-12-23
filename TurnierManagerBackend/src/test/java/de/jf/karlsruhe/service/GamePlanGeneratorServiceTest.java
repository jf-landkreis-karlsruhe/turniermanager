package de.jf.karlsruhe.service;

import de.jf.karlsruhe.IntegrationTest;
import de.jf.karlsruhe.model.base.*;
import de.jf.karlsruhe.model.dto.TeamScoreStatsDTO;
import de.jf.karlsruhe.model.enums.GameStatus;
import de.jf.karlsruhe.model.enums.RoundType;
import de.jf.karlsruhe.model.enums.ScheduledItemType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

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

        generator.startQualification();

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
        generator.startQualification();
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
    void failedRoundChangeKeepsTheQualificationPlan() throws Exception {
        createTournament();
        AgeGroup configured = createAgeGroup("U13", 4, 1);
        createAgeGroup("U17", 4, 1);
        generator.startQualification();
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
        generator.startQualification();
        ScheduledGame scored = allGames().get(1);
        scoreService.updateGameScoreByUuid(scored.getId(), 7, 2);

        generator.cancelGamesFromTime(START);

        assertThat(games.findAll()).extracting(ScheduledGame::getId).containsExactly(scored.getId());
    }

    @Test
    void seedingUsesTheSameOrderAsTheDisplayedTable() {
        createTournament();
        createAgeGroup("U13", 12, 2);
        generator.startQualification();
        // Alles unentschieden: Reihenfolge entscheidet allein der letzte Vergleich
        allGames().forEach(g -> scoreService.updateGameScoreByUuid(g.getId(), 1, 1));

        List<String> table = statsService.getStatsForTournament().leagueTables().getFirst().teams().stream()
                .map(TeamScoreStatsDTO::teamName).toList();
        List<String> seeding = tx.execute(s ->
                generator.rankTeamsByPerformance(leagues.findAll().getFirst()).stream().map(Team::getName).toList());

        assertThat(seeding).isEqualTo(table);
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
