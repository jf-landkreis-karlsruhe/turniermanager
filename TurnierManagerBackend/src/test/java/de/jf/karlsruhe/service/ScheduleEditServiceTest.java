package de.jf.karlsruhe.service;

import de.jf.karlsruhe.IntegrationTest;
import de.jf.karlsruhe.model.base.*;
import de.jf.karlsruhe.model.dto.BreakSingleCreationDTO;
import de.jf.karlsruhe.model.dto.StartQualificationDTO;
import de.jf.karlsruhe.model.enums.ScheduledItemType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ScheduleEditServiceTest extends IntegrationTest {

    private static final LocalDateTime FREE = START.plusHours(5);

    @Autowired ScheduleEditService service;
    @Autowired GameScoreService scoreService;
    @Autowired BreakScheduleService breakService;
    private AgeGroup u13;
    private AgeGroup u17;

    @BeforeEach
    void plan() {
        createTournament();
        u13 = createAgeGroup("U13", 4, 2);
        u17 = createAgeGroup("U17", 4, 1);
        generator.startQualification(StartQualificationDTO.fullRoundRobin());
    }

    @Test
    void movesAGameToAnotherPitchOfAnyAgeGroup() {
        ScheduleItem game = first(u13);
        Pitch target = pitches.findByAgeGroup(u17).getFirst();

        service.move(game.getId(), FREE, target.getId());

        ScheduleItem moved = reload(game);
        assertThat(moved.getStartTime()).isEqualTo(FREE);
        assertThat(moved.getEndTime()).isEqualTo(FREE.plusSeconds(PLAY_SECONDS));
        assertThat(moved.getScheduledPitch().getId()).isEqualTo(target.getId());
    }

    @Test
    void rejectsAnOccupiedPitchAndKeepsThePlan() throws Exception {
        ScheduleItem game = first(u13);
        ScheduleItem occupied = first(u17);

        mvc.perform(post("/schedule/{id}/move", game.getId()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"startTime\":\"%s\",\"pitchId\":\"%s\"}".formatted(
                                occupied.getStartTime().plusMinutes(5), occupied.getScheduledPitch().getId())))
                .andExpect(status().isConflict())
                .andExpect(content().string(containsString("schon belegt")));

        assertThat(reload(game).getStartTime()).isEqualTo(game.getStartTime());
    }

    @Test
    void rejectsATeamPlayingTwiceAtTheSameTime() {
        // Vier Mannschaften auf zwei Feldern: Jede spielt in jedem Zeitfenster
        ScheduleItem firstGame = first(u13);
        LocalDateTime secondSlot = START.plusSeconds(PLAY_SECONDS + BREAK_SECONDS);
        ScheduleItem other = itemsOf(u13, ScheduledItemType.GAME).stream()
                .filter(i -> i.getStartTime().equals(secondSlot)).findFirst().orElseThrow();
        Pitch free = pitches.save(Pitch.builder().name("Feld 9").ageGroup(u13).build());

        assertThatIllegalStateException()
                .isThrownBy(() -> service.move(firstGame.getId(), other.getStartTime(), free.getId()))
                .withMessageContaining("spielt um 10:15 Uhr schon");
    }

    @Test
    void swapsTimes() {
        ScheduleItem a = itemsOf(u17, ScheduledItemType.GAME).get(0);
        ScheduleItem b = itemsOf(u17, ScheduledItemType.GAME).get(3);

        service.swap(a.getId(), b.getId());

        assertThat(reload(a).getStartTime()).isEqualTo(b.getStartTime());
        assertThat(reload(b).getStartTime()).isEqualTo(a.getStartTime());
    }

    @Test
    void swapsPitches() {
        ScheduleItem a = itemsOf(u13, ScheduledItemType.GAME).get(0);
        ScheduleItem b = itemsOf(u13, ScheduledItemType.GAME).get(1);

        service.swap(a.getId(), b.getId());

        assertThat(reload(a).getScheduledPitch().getId()).isEqualTo(b.getScheduledPitch().getId());
        assertThat(reload(b).getScheduledPitch().getId()).isEqualTo(a.getScheduledPitch().getId());
    }

    @Test
    void shiftsOnlyTheChosenAgeGroup() {
        LocalDateTime u17Last = itemsOf(u17, ScheduledItemType.GAME).getLast().getStartTime();

        assertThat(service.shift(START.plusMinutes(1), 10, u13.getId())).isEqualTo(4);

        assertThat(first(u13).getStartTime()).isEqualTo(START);
        assertThat(itemsOf(u13, ScheduledItemType.GAME).get(2).getStartTime()).isEqualTo(START.plusMinutes(25));
        assertThat(itemsOf(u17, ScheduledItemType.GAME).getLast().getStartTime()).isEqualTo(u17Last);
    }

    @Test
    void rejectsAShiftIntoEarlierGames() {
        assertThatIllegalStateException().isThrownBy(() -> service.shift(START.plusMinutes(1), -10, null));
        assertThat(itemsOf(u17, ScheduledItemType.GAME).get(1).getStartTime()).isEqualTo(START.plusMinutes(15));
    }

    @Test
    void deletesOpenGamesFromATimeOfOneAgeGroup() throws Exception {
        mvc.perform(delete("/schedule").param("from", "2027-03-20T10:15").param("ageGroupId", u17.getId().toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.changed").value(5));

        assertThat(itemsOf(u17, ScheduledItemType.GAME)).hasSize(1);
        assertThat(itemsOf(u13, ScheduledItemType.GAME)).hasSize(6);
        assertThat(games.count()).isEqualTo(7);
    }

    @Test
    void deletesASingleBreak() {
        breakService.setBreakForAgeGroup(new BreakSingleCreationDTO(START, 1, u17.getId(), "Pause"));

        service.delete(itemsOf(u17, ScheduledItemType.BREAK).getFirst().getId());

        assertThat(breaks.count()).isZero();
        assertThat(itemsOf(u17, ScheduledItemType.BREAK)).isEmpty();
    }

    @Test
    void playedGamesCannotBeChanged() {
        ScheduledGame played = allGames().getFirst();
        scoreService.updateGameScoreByUuid(played.getId(), 3, 1);
        UUID id = played.getScheduleItem().getId();

        assertThatIllegalStateException().isThrownBy(() -> service.delete(id));
        assertThatIllegalStateException().isThrownBy(() ->
                service.move(id, FREE, played.getScheduleItem().getScheduledPitch().getId()));
        service.deleteFrom(START, null);
        assertThat(games.findAll()).extracting(ScheduledGame::getId).containsExactly(played.getId());
    }

    @Test
    void listsGamesAndBreaks() throws Exception {
        breakService.setBreakForAgeGroup(new BreakSingleCreationDTO(START, 1, u17.getId(), "Essen"));

        mvc.perform(get("/schedule")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(13))
                .andExpect(jsonPath("$[?(@.type=='BREAK')].message").value("Essen"))
                .andExpect(jsonPath("$[0].teamA").isNotEmpty());
        mvc.perform(delete("/schedule/{id}", UUID.randomUUID())).andExpect(status().isNotFound());
    }

    private ScheduleItem first(AgeGroup group) {
        return itemsOf(group, ScheduledItemType.GAME).getFirst();
    }

    private ScheduleItem reload(ScheduleItem item) {
        return items.findById(item.getId()).orElseThrow();
    }
}
