package de.jf.karlsruhe.service;

import de.jf.karlsruhe.IntegrationTest;
import de.jf.karlsruhe.model.base.Pitch;
import de.jf.karlsruhe.model.base.ScheduledGame;
import de.jf.karlsruhe.model.dto.StartQualificationDTO;
import de.jf.karlsruhe.model.enums.GameStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ExportServiceTest extends IntegrationTest {

    @Autowired GameScoreService scoreService;

    @Test
    void withoutTournamentThereIsNothingToExport() throws Exception {
        mvc.perform(get("/export/tournament")).andExpect(status().isNotFound());
    }

    @Test
    void finishedGameWithoutResultHasNoScore() throws Exception {
        createTournament();
        createAgeGroup("U13", 2, 1);
        generator.startQualification(StartQualificationDTO.fullRoundRobin());
        ScheduledGame game = allGames().getFirst();
        setStatus(game, GameStatus.COMPLETED);

        mvc.perform(get("/export/agegroup/u13")).andExpect(status().isOk())
                .andExpect(jsonPath("$.matches[0].status").value("completed"))
                .andExpect(jsonPath("$.matches[0].scoreA").value(nullValue()))
                .andExpect(jsonPath("$.matches[0].scoreB").value(nullValue()));

        scoreService.updateGameScoreByUuid(game.getId(), 12, 0);

        mvc.perform(get("/export/agegroup/u13"))
                .andExpect(jsonPath("$.matches[0].scoreA").value(12))
                .andExpect(jsonPath("$.matches[0].scoreB").value(0));
    }

    @Test
    void tablesFollowTheRanking() throws Exception {
        createTournament();
        createAgeGroup("U13", 2, 1);
        generator.startQualification(StartQualificationDTO.fullRoundRobin());
        ScheduledGame game = allGames().getFirst();
        scoreService.updateGameScoreByUuid(game.getId(), 3, 8);

        mvc.perform(get("/export/agegroup/u13"))
                .andExpect(jsonPath("$.tables.length()").value(1))
                .andExpect(jsonPath("$.tables[0].league").value("Liga: U13"))
                .andExpect(jsonPath("$.tables[0].rows[0].rank").value(1))
                .andExpect(jsonPath("$.tables[0].rows[0].team").value(game.getTeamB().getName()))
                .andExpect(jsonPath("$.tables[0].rows[0].points").value(3))
                .andExpect(jsonPath("$.tables[0].rows[0].goalsFor").value(8))
                .andExpect(jsonPath("$.tables[0].rows[1].defeats").value(1));
    }

    @ParameterizedTest
    @CsvSource({"Feld 3,3", "Platz 12,12", "2,2", "Bis 13 Feld 1,Bis 13 Feld 1", "Halle A,Halle A"})
    void fieldNeverShowsANumberFromElsewhereInTheName(String pitchName, String expected) {
        assertThat(ExportService.pitchToField(Pitch.builder().name(pitchName).build())).hasToString(expected);
    }

    @Test
    void fileNamesAreSafeForUrlsAndFtp() throws Exception {
        createTournament();
        createAgeGroup("Über 13/14 Jahre", 2, 1);
        generator.startQualification(StartQualificationDTO.fullRoundRobin());

        mvc.perform(get("/export/tournament"))
                .andExpect(jsonPath("$.ageGroups[0].label").value("Über 13/14 Jahre"))
                .andExpect(jsonPath("$.ageGroups[0].id").value("ueber-13-14-jahre"))
                .andExpect(jsonPath("$.ageGroups[0].file").value("data/ueber-13-14-jahre.json"));
        mvc.perform(get("/export/agegroup/ueber-13-14-jahre")).andExpect(status().isOk())
                .andExpect(jsonPath("$.matches.length()").value(1));
    }
}
