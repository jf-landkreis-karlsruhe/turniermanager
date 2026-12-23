package de.jf.karlsruhe.service;

import de.jf.karlsruhe.IntegrationTest;
import de.jf.karlsruhe.PlanAssertions;
import de.jf.karlsruhe.model.base.*;
import de.jf.karlsruhe.model.dto.*;
import de.jf.karlsruhe.model.enums.GameStatus;
import de.jf.karlsruhe.model.enums.ScheduledItemType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Was passiert, wenn der Plan geändert wird, während das Turnier läuft. */
class RunningTournamentTest extends IntegrationTest {

    private static final Duration PLAY = Duration.ofSeconds(PLAY_SECONDS);

    @Autowired GameTimingService timing;
    @Autowired ScheduleEditService schedule;
    @Autowired BreakScheduleService breakService;
    @Autowired GameScoreService scoreService;
    @Autowired GamePlanService gamePlanService;
    private AgeGroup u13;
    private AgeGroup u17;

    @BeforeEach
    void plan() {
        createTournament();
        u13 = createAgeGroup("U13", 4, 1);
        u17 = createAgeGroup("U17", 4, 1);
        generator.startQualification(StartQualificationDTO.fullRoundRobin());
    }

    // --- Verschieben und Beenden ---

    @Test
    void shiftedSlotCanBeStartedAndFinishedAtItsNewTime() {
        schedule.shift(START, 20, null);

        timing.startSlot(START.plusMinutes(20));
        timing.finishAllItemsAtTime(START.plusMinutes(20), START.plusMinutes(30));

        assertThat(starts(u13)).startsWith(START.plusMinutes(20), START.plusMinutes(35));
        assertThat(openSlots()).first().isEqualTo(START.plusMinutes(35));
    }

    @Test
    void shiftAndDelayAddUp() {
        schedule.shift(slot(2), 30, null);

        finish(slot(0), 4);
        assertThat(starts(u13)).startsWith(slot(0), slot(1).plusMinutes(4), slot(2).plusMinutes(34));

        // Vor dem verschobenen Block sind jetzt 30 Minuten Luft, weitere Verspätung geht darin auf
        finish(slot(1).plusMinutes(4), 10);
        assertThat(starts(u13)).startsWith(slot(0), slot(1).plusMinutes(4), slot(2).plusMinutes(34));
    }

    @Test
    void delayLargerThanTheGapPushesOnlyTheRest() {
        schedule.shift(slot(1), 20, null);

        finish(slot(0), 27);

        // Ende 10:37 plus 5 Minuten Pause
        assertThat(starts(u13).get(1)).isEqualTo(slot(0).plusMinutes(42));
        assertPlayable();
    }

    @Test
    void earlyFinishPullsThePlanForwardButNotBeforeAFixedStart() {
        finish(slot(0), -3);
        assertThat(starts(u13).get(1)).isEqualTo(slot(1).minusMinutes(3));

        schedule.shift(slot(2).minusMinutes(3), 60, null);
        LocalDateTime fixed = starts(u13).get(2);
        finish(slot(1).minusMinutes(3), -3);
        assertThat(starts(u13).get(2)).isEqualTo(fixed);
    }

    @Test
    void secondsOfTheRealEndNeverMakeSlotsOverlap() {
        Tournament tournament = tournaments.findAll().getFirst();
        LocalDateTime end = START.plus(PLAY).plusSeconds(61);

        timing.finishAllItemsAtTime(START, end);

        LocalDateTime next = starts(u13).get(1);
        assertThat(next).isEqualTo(slot(1).plusMinutes(2));
        assertThat(Duration.between(end, next).getSeconds()).isGreaterThanOrEqualTo(tournament.getBreakTimeInSeconds() - 60);
        assertThat(starts(u13)).allMatch(start -> start.getSecond() == 0);
    }

    @Test
    void slotsWithHalfMinutesKeepTheirDistanceAfterADelay() {
        tx.executeWithoutResult(s -> {
            for (ScheduleItem item : items.findAll()) {
                long index = Duration.between(START, item.getStartTime()).toMinutes() / 15;
                item.setStartTime(START.plusSeconds(index * 450));
                item.setEndTime(START.plusSeconds(index * 450 + 450));
            }
            tournaments.findAll().getFirst().setBreakTimeInSeconds(0);
        });

        timing.finishAllItemsAtTime(START, START.plusSeconds(450 + 70));

        List<LocalDateTime> open = openSlots();
        for (int i = 1; i < open.size(); i++) {
            assertThat(Duration.between(open.get(i - 1), open.get(i)).getSeconds()).isEqualTo(450);
        }
        assertPlayable();
    }

    @Test
    void finishingTwiceMovesThePlanOnlyOnce() throws Exception {
        finish(slot(0), 5);
        List<LocalDateTime> afterFirst = starts(u13);

        mvc.perform(post("/games/refresh-timings").contentType(MediaType.APPLICATION_JSON)
                .content("{\"plannedStartTime\":\"" + slot(0) + "\"}")).andExpect(status().isNotFound());

        assertThat(starts(u13)).isEqualTo(afterFirst);
    }

    // --- Laufende Spiele ---

    @Test
    void runningGamesCannotBeMovedSwappedOrDeleted() {
        timing.startSlot(slot(0));
        UUID running = itemsOf(u13, ScheduledItemType.GAME).get(0).getId();
        UUID next = itemsOf(u13, ScheduledItemType.GAME).get(1).getId();
        UUID pitch = pitches.findAll().getFirst().getId();

        assertThatThrownBy(() -> schedule.move(running, slot(20), pitch)).hasMessageContaining("läuft gerade");
        assertThatThrownBy(() -> schedule.swap(running, next)).hasMessageContaining("läuft gerade");
        assertThatThrownBy(() -> schedule.swap(next, running)).hasMessageContaining("läuft gerade");
        assertThatThrownBy(() -> schedule.delete(running)).hasMessageContaining("läuft gerade");
        assertThat(schedule.deleteFrom(slot(0), null)).isEqualTo(10);
        assertThat(allGames()).hasSize(2);
    }

    @Test
    void changesDuringARunningSlotLeaveItFinishable() {
        timing.startSlot(slot(0));

        schedule.shift(slot(0), 10, null);
        breakService.setBreakForAllAgeGroups(new BreakGlobalCreationDTO(slot(0).plusMinutes(3), 1, "Regen"));

        assertThat(openSlots()).first().isEqualTo(slot(0));
        finish(slot(0), 2);
        assertThat(itemsOf(u13, ScheduledItemType.GAME).getFirst().getStatus()).isEqualTo(GameStatus.COMPLETED);
        assertThat(itemsOf(u13, ScheduledItemType.BREAK)).hasSize(1);
        assertPlayable();
    }

    @Test
    void pullingThePlanForwardStopsAtTheRunningSlot() {
        timing.startSlot(slot(0));

        assertThatThrownBy(() -> schedule.shift(slot(1), -10, null)).isInstanceOf(IllegalStateException.class);

        assertThat(starts(u13).get(1)).isEqualTo(slot(1));
    }

    @Test
    void runningGamesStayOnTopOfTheRefereeListAndInThePlan() {
        timing.startSlot(slot(1));

        List<GameScheduleDateTimeDTO> list = scoreService.getActiveGamesSortedDateTimeList();
        assertThat(list.getFirst().startTime()).isEqualTo(slot(1));
        assertThat(list.getFirst().games()).extracting(GameDTO::status).containsOnly("IN_PROGRESS");
        assertThat(list).hasSize(6);
        assertThat(gamePlanService.getGamePlanByAgeGroup(u13.getId()).leagues().getFirst().entries()).hasSize(6);
    }

    @Test
    void runningGamesAreLiveOnTheWebsiteUntilTheyEnd() throws Exception {
        String body = "{\"plannedStartTime\":\"" + slot(0) + "\"}";
        mvc.perform(post("/games/start-slot").contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk());
        mvc.perform(get("/export/agegroup/u13")).andExpect(jsonPath("$.matches[0].status").value("live"));

        mvc.perform(post("/games/reset-slot").contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk());
        mvc.perform(get("/export/agegroup/u13")).andExpect(jsonPath("$.matches[0].status").value("scheduled"));

        finish(slot(0), 0);
        mvc.perform(get("/export/agegroup/u13")).andExpect(jsonPath("$.matches[0].status").value("completed"));
    }

    @Test
    void startingASlotThatWasMovedAwayIsReported() throws Exception {
        schedule.shift(START, 10, null);

        mvc.perform(post("/games/start-slot").contentType(MediaType.APPLICATION_JSON)
                .content("{\"plannedStartTime\":\"" + slot(0) + "\"}")).andExpect(status().isNotFound());
        assertThat(items.findAll()).allMatch(item -> item.getStatus() == GameStatus.SCHEDULED);
    }

    // --- Gespielte Spiele ---

    @Test
    void playedGamesKeepTimeAndResultWhateverHappensToThePlan() {
        finish(slot(0), 0);
        ScheduledGame played = allGames().getFirst();
        scoreService.updateGameScoreByUuid(played.getId(), 12, 7);
        LocalDateTime end = played.getScheduleItem().getEndTime();

        schedule.shift(START, 30, null);
        breakService.setBreakForAllAgeGroups(new BreakGlobalCreationDTO(START, 2, "Essen"));
        finish(openSlots().getFirst(), 8);

        ScheduledGame after = games.findById(played.getId()).orElseThrow();
        assertThat(after.getScheduleItem().getStartTime()).isEqualTo(START);
        assertThat(after.getScheduleItem().getEndTime()).isEqualTo(end);
        assertThat(after.getScheduleItem().getStatus()).isEqualTo(GameStatus.COMPLETED_AND_STATED);
        assertThat(after.getTeamAScore()).isEqualTo(12);
    }

    @Test
    void nothingCanBeMovedIntoTimesThatWereAlreadyPlayed() {
        finish(slot(0), 0);
        ScheduleItem next = itemsOf(u13, ScheduledItemType.GAME).get(1);
        UUID pitch = next.getScheduledPitch().getId();

        assertThatThrownBy(() -> schedule.move(next.getId(), slot(0), pitch)).hasMessageContaining("schon gespielt");
        assertThatThrownBy(() -> schedule.shift(slot(1), -15, null)).hasMessageContaining("schon gespielt");
        assertThat(schedule.shift(slot(1), -5, null)).isEqualTo(10);
    }

    @Test
    void resultsOfMovedGamesCountForTheirOwnLeague() {
        ScheduleItem game = itemsOf(u13, ScheduledItemType.GAME).get(5);
        Pitch foreign = pitches.findByAgeGroup(u17).getFirst();
        schedule.move(game.getId(), slot(9), foreign.getId());
        ScheduledGame moved = allGames().stream().filter(g -> g.getScheduleItem().getId().equals(game.getId())).findFirst().orElseThrow();

        finish(slot(9), 0);
        scoreService.updateGameScoreByUuid(moved.getId(), 5, 3);

        tx.executeWithoutResult(s -> {
            for (League league : leagues.findAll()) {
                long played = generator.getTeamStatisticsForLeague(league).stream().mapToLong(TeamStatsDTO::gamesPlayed).sum();
                assertThat(played).isEqualTo(league.getAgeGroup().equals(u13) ? 2 : 0);
            }
        });
    }

    // --- Tauschen ---

    @Test
    void swappingAGameWithALongerBreakKeepsBothDurations() {
        breakService.setBreakForAgeGroup(new BreakSingleCreationDTO(slot(2), 1, u13.getId(), "Essen"));
        ScheduleItem pause = itemsOf(u13, ScheduledItemType.BREAK).getFirst();
        pause.setEndTime(pause.getStartTime().plusMinutes(14));
        items.save(pause);
        ScheduleItem last = itemsOf(u13, ScheduledItemType.GAME).getLast();

        schedule.swap(pause.getId(), last.getId());

        assertThat(duration(pause.getId())).isEqualTo(Duration.ofMinutes(14));
        assertThat(duration(last.getId())).isEqualTo(PLAY);
        assertPlayable();
    }

    @Test
    void swappingTwiceRestoresThePlan() {
        List<ScheduleEntryDTO> before = schedule.getSchedule();
        List<ScheduleItem> own = itemsOf(u13, ScheduledItemType.GAME);

        schedule.swap(own.get(1).getId(), own.get(4).getId());
        schedule.swap(own.get(4).getId(), own.get(1).getId());

        assertThat(schedule.getSchedule()).isEqualTo(before);
    }

    // --- Pausen ---

    @Test
    void breakPushesGuestGamesOnItsPitchToo() {
        ScheduleItem guest = itemsOf(u17, ScheduledItemType.GAME).getLast();
        schedule.move(guest.getId(), slot(6), pitches.findByAgeGroup(u13).getFirst().getId());

        breakService.setBreakForAgeGroup(new BreakSingleCreationDTO(slot(6), 1, u13.getId(), "Siegerehrung"));

        assertThat(items.findById(guest.getId()).orElseThrow().getStartTime()).isEqualTo(slot(7));
        assertPlayable();
    }

    @Test
    void breakThatWouldCollideOnAForeignPitchIsRejectedCompletely() throws Exception {
        // U13 spielt zuletzt auf dem Platz der U17, direkt vor deren letztem Spiel
        ScheduleItem u13Last = itemsOf(u13, ScheduledItemType.GAME).get(5);
        ScheduleItem u17Item = itemsOf(u17, ScheduledItemType.GAME).get(4);
        Pitch u17Pitch = u17Item.getScheduledPitch();
        schedule.move(u17Item.getId(), slot(8), u17Pitch.getId());
        schedule.move(u13Last.getId(), slot(7), u17Pitch.getId());
        List<ScheduleEntryDTO> before = schedule.getSchedule();

        mvc.perform(post("/breaks/createBreak").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"startTime\":\"" + slot(1) + "\",\"amountOfBreaks\":1,\"ageGroupName\":\"" + u13.getId() + "\",\"message\":\"Essen\"}"))
                .andExpect(status().isConflict());

        assertThat(schedule.getSchedule()).isEqualTo(before);
    }

    @Test
    void breakInAGapDoesNotMoveTheGamesAfterIt() {
        schedule.shift(slot(2), 60, null);
        List<LocalDateTime> before = starts(u13);

        breakService.setBreakForAllAgeGroups(new BreakGlobalCreationDTO(slot(3), 1, "Mittagessen"));

        assertThat(itemsOf(u13, ScheduledItemType.BREAK)).extracting(ScheduleItem::getStartTime).containsExactly(slot(3));
        assertThat(starts(u13)).isEqualTo(before);
    }

    @Test
    void breakRequestedInThePastStartsAtTheNextSlot() {
        finish(slot(0), 0);
        finish(slot(1), 0);

        breakService.setBreakForAllAgeGroups(new BreakGlobalCreationDTO(slot(0), 1, "Pause"));

        assertThat(itemsOf(u13, ScheduledItemType.BREAK)).extracting(ScheduleItem::getStartTime).containsExactly(slot(2));
        assertThat(starts(u13)).startsWith(slot(0), slot(1), slot(3));
    }

    @Test
    void deletedBreakLeavesAGapThatAbsorbsTheDelay() {
        breakService.setBreakForAllAgeGroups(new BreakGlobalCreationDTO(slot(1), 1, "Pause"));
        breaks.findAll().forEach(b -> breakService.deleteBreak(b.getId()));

        finish(slot(0), 9);

        assertThat(starts(u13).get(1)).isEqualTo(slot(2));
    }

    @Test
    void breakCanBeFinishedLikeASlot() {
        breakService.setBreakForAllAgeGroups(new BreakGlobalCreationDTO(slot(0), 1, "Begrüßung"));

        finish(slot(0), 6);

        assertThat(starts(u13).getFirst()).isEqualTo(slot(1).plusMinutes(6));
    }

    // --- Löschen ---

    @Test
    void planGoesOnAfterDeletingAWholeSlot() {
        schedule.getSchedule().stream().filter(e -> e.startTime().equals(slot(1))).forEach(e -> schedule.delete(e.id()));

        finish(slot(0), 3);

        assertThat(openSlots()).first().isEqualTo(slot(2));
        assertThat(openSlots()).hasSize(4);
    }

    // --- Rundenwechsel ---

    @Test
    void roundChangeWaitsForRunningGames() throws Exception {
        timing.startSlot(slot(0));

        mvc.perform(endQualification(null)).andExpect(status().isConflict());
        assertThat(rounds.count()).isEqualTo(1);

        finish(slot(0), 0);
        mvc.perform(endQualification(null)).andExpect(status().isOk());
        assertThat(rounds.count()).isEqualTo(2);
    }

    @Test
    void finalStageAfterShiftsAndDelaysStartsOnAFullMinuteAfterTheLastGame() throws Exception {
        schedule.shift(slot(1), 10, null);
        for (int i = 0; i < 6; i++) {
            LocalDateTime next = openSlots().getFirst();
            timing.finishAllItemsAtTime(next, next.plus(PLAY).plusSeconds(37 * i));
        }
        allGames().forEach(g -> scoreService.updateGameScoreByUuid(g.getId(), 4, 2));
        LocalDateTime lastEnd = items.findAll().stream().map(ScheduleItem::getEndTime).max(Comparator.naturalOrder()).orElseThrow();

        mvc.perform(endQualification(null)).andExpect(status().isOk());

        LocalDateTime first = openSlots().getFirst();
        assertThat(first).isAfterOrEqualTo(lastEnd.plusSeconds(BREAK_SECONDS)).isBefore(lastEnd.plusSeconds(BREAK_SECONDS + 60));
        assertThat(first.getSecond()).isZero();
        assertPlayable();
    }

    @Test
    void leftoverBreakDoesNotDelayTheFinalStage() throws Exception {
        breakService.setBreakForAllAgeGroups(new BreakGlobalCreationDTO(slot(5), 1, "Mittagessen"));
        finish(slot(0), 0);

        mvc.perform(endQualification(slot(4))).andExpect(status().isOk());

        // Das Mittagessen bleibt um slot(5), davor und danach wird gespielt
        assertThat(openSlots()).startsWith(slot(4), slot(5), slot(6));
        assertThat(itemsOf(u13, ScheduledItemType.GAME)).filteredOn(i -> i.getStatus() == GameStatus.SCHEDULED)
                .extracting(ScheduleItem::getStartTime).contains(slot(4), slot(6)).doesNotContain(slot(5));
        assertPlayable();
    }

    @Test
    void fixedStartOfTheFinalStageSurvivesALateBreak() throws Exception {
        finish(slot(0), 0);
        mvc.perform(endQualification(slot(8))).andExpect(status().isOk());
        breakService.setBreakForAllAgeGroups(new BreakGlobalCreationDTO(slot(3), 1, "Mittagessen"));

        finish(slot(3), 20);

        assertThat(openSlots()).first().isEqualTo(slot(8));
    }

    // --- Ausfallende Endpunkte der alten Oberfläche ---

    @Test
    void oldShiftAndSwapEndpointsFollowTheSameRules() throws Exception {
        finish(slot(0), 0);
        String request = "{\"threshold\":\"%s\",\"minutes\":%d}";

        mvc.perform(post("/games/shift/global/after").contentType(MediaType.APPLICATION_JSON)
                .content(request.formatted(slot(1), -15))).andExpect(status().isConflict());
        mvc.perform(post("/games/shift/global/after").contentType(MediaType.APPLICATION_JSON)
                .content(request.formatted(slot(0), 5))).andExpect(status().isOk());
        assertThat(starts(u13)).startsWith(slot(0), slot(1).plusMinutes(5));

        mvc.perform(post("/games/shift/global/before").contentType(MediaType.APPLICATION_JSON)
                .content(request.formatted(slot(2), 60))).andExpect(status().isConflict());
        mvc.perform(post("/games/shift/local/after").contentType(MediaType.APPLICATION_JSON)
                .content(request.formatted(slot(1), 5))).andExpect(status().isBadRequest());

        List<ScheduleItem> own = itemsOf(u13, ScheduledItemType.GAME);
        mvc.perform(post("/games/swap").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idA\":\"" + own.get(0).getId() + "\",\"idB\":\"" + own.get(1).getId() + "\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void emergencyGameNeedsAFreePitchAndFreeTeams() throws Exception {
        ScheduledGame first = allGames().stream().filter(g -> g.getScheduleItem().getAgeGroup().equals(u13)).findFirst().orElseThrow();
        ScheduleItem item = first.getScheduleItem();
        String body = "{\"teamAId\":\"" + first.getTeamA().getId() + "\",\"teamBId\":\"" + first.getTeamB().getId()
                + "\",\"ageGroupId\":\"" + u13.getId() + "\",\"pitchId\":\"" + item.getScheduledPitch().getId()
                + "\",\"leagueId\":\"" + item.getLeague().getId() + "\",\"startTime\":\"%s\"}";

        mvc.perform(post("/games/emergency-game").contentType(MediaType.APPLICATION_JSON)
                .content(body.formatted(slot(1)))).andExpect(status().isConflict());
        assertThat(games.count()).isEqualTo(12);
        mvc.perform(post("/games/emergency-game").contentType(MediaType.APPLICATION_JSON)
                .content(body.formatted(slot(6)))).andExpect(status().isCreated());
        assertThat(games.count()).isEqualTo(13);
    }

    @Test
    void breakBeforeTheFirstRoundIsExportedWithoutTables() throws Exception {
        tx.executeWithoutResult(s -> generator.cancelGames(items.findAll()));
        tx.executeWithoutResult(s -> {
            em.createNativeQuery("DELETE FROM league_team").executeUpdate();
            leagues.deleteAllInBatch();
            rounds.deleteAllInBatch();
        });
        breakService.setBreakForAllAgeGroups(new BreakGlobalCreationDTO(START, 1, "Begrüßung"));

        mvc.perform(get("/export/agegroup/u13")).andExpect(status().isOk())
                .andExpect(jsonPath("$.pauseTimes.length()").value(1))
                .andExpect(jsonPath("$.tables.length()").value(0));
    }

    // --- Hilfen ---

    private LocalDateTime slot(int index) {
        return START.plusSeconds((long) index * (PLAY_SECONDS + BREAK_SECONDS));
    }

    private void finish(LocalDateTime plannedStart, int minutesLate) {
        timing.finishAllItemsAtTime(plannedStart, plannedStart.plus(PLAY).plusMinutes(minutesLate));
    }

    private List<LocalDateTime> starts(AgeGroup group) {
        return itemsOf(group, ScheduledItemType.GAME).stream().map(ScheduleItem::getStartTime).toList();
    }

    private List<LocalDateTime> openSlots() {
        return scoreService.getActiveGamesSortedDateTimeList().stream().map(GameScheduleDateTimeDTO::startTime).toList();
    }

    private Duration duration(UUID itemId) {
        ScheduleItem item = items.findById(itemId).orElseThrow();
        return Duration.between(item.getStartTime(), item.getEndTime());
    }

    private void assertPlayable() {
        PlanAssertions.assertPlayable(items.findAll(), games.findAll());
    }

    private MockHttpServletRequestBuilder endQualification(LocalDateTime startTime) {
        return post("/turnier/end-qualification-detailed").contentType(MediaType.APPLICATION_JSON)
                .content("{\"maxTeamsPerLeaguePerAgeGroup\":{\"" + u13.getId() + "\":4,\"" + u17.getId() + "\":4},"
                        + "\"playTimeInSeconds\":600,\"breakTimeInSeconds\":300,\"roundName\":\"Hauptrunde\",\"startTime\":"
                        + (startTime == null ? "null" : "\"" + startTime + "\"") + "}");
    }
}
