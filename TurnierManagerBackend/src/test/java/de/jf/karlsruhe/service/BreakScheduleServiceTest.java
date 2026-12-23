package de.jf.karlsruhe.service;

import de.jf.karlsruhe.IntegrationTest;
import de.jf.karlsruhe.model.base.*;
import de.jf.karlsruhe.model.dto.BreakGlobalCreationDTO;
import de.jf.karlsruhe.model.dto.BreakSingleCreationDTO;
import de.jf.karlsruhe.model.dto.StartQualificationDTO;
import de.jf.karlsruhe.model.enums.ScheduledItemType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class BreakScheduleServiceTest extends IntegrationTest {

    private static final int SLOT = PLAY_SECONDS + BREAK_SECONDS;

    @Autowired BreakScheduleService breakService;
    private AgeGroup u13;
    private AgeGroup u17;

    @BeforeEach
    void plan() {
        createTournament();
        u13 = createAgeGroup("U13", 4, 2);
        u17 = createAgeGroup("U17", 6, 1);
        generator.startQualification(StartQualificationDTO.fullRoundRobin());
    }

    @Test
    void breakShiftsOnlyTheGamesOfItsAgeGroup() {
        List<LocalDateTime> u17Before = startTimes(u17);

        breakService.setBreakForAgeGroup(new BreakSingleCreationDTO(slot(1), 2, u13.getId(), "Essen"));

        assertThat(startTimes(u17)).isEqualTo(u17Before);
        assertThat(startTimes(u13)).containsExactly(slot(0), slot(0), slot(3), slot(3), slot(4), slot(4));
        assertThat(itemsOf(u13, ScheduledItemType.BREAK)).hasSize(4);
        assertNoOverlaps();
    }

    @Test
    void breakRequestedDuringARunningGameStartsAtTheNextSlot() {
        breakService.setBreakForAllAgeGroups(new BreakGlobalCreationDTO(slot(1).plusMinutes(3), 1, "Pause"));

        assertThat(itemsOf(u13, ScheduledItemType.BREAK)).extracting(ScheduleItem::getStartTime).containsOnly(slot(2));
        assertNoOverlaps();
    }

    @Test
    void breakCanBeInsertedInsideAnExistingBreak() {
        breakService.setBreakForAgeGroup(new BreakSingleCreationDTO(slot(1), 3, u13.getId(), "Essen"));

        breakService.setBreakForAgeGroup(new BreakSingleCreationDTO(slot(1).plusMinutes(3), 1, u13.getId(), "Siegerehrung"));

        assertThat(itemsOf(u13, ScheduledItemType.BREAK)).hasSize(8);
        assertThat(startTimes(u13)).containsExactly(slot(0), slot(0), slot(5), slot(5), slot(6), slot(6));
        assertNoOverlaps();
    }

    @Test
    void breakInsertedAtTheStartOfAnExistingBreakPushesItBack() {
        breakService.setBreakForAgeGroup(new BreakSingleCreationDTO(slot(1), 1, u13.getId(), "Essen"));
        breakService.setBreakForAgeGroup(new BreakSingleCreationDTO(slot(1), 1, u13.getId(), "Siegerehrung"));

        assertThat(startTimes(u13)).containsExactly(slot(0), slot(0), slot(3), slot(3), slot(4), slot(4));
        assertNoOverlaps();
    }

    @Test
    void breakSnapsToTheCommonSlotsOfAllAgeGroups() {
        // U13 ist nach drei Zeitfenstern fertig, U17 spielt noch weiter
        LocalDateTime requested = slot(3).plusMinutes(3);

        breakService.setBreakForAgeGroup(new BreakSingleCreationDTO(requested, 1, u13.getId(), "Pause"));

        assertThat(itemsOf(u13, ScheduledItemType.BREAK)).extracting(ScheduleItem::getStartTime).containsOnly(slot(4));
    }

    private LocalDateTime slot(int index) {
        return START.plusSeconds((long) index * SLOT);
    }

    private List<LocalDateTime> startTimes(AgeGroup group) {
        return itemsOf(group, ScheduledItemType.GAME).stream().map(ScheduleItem::getStartTime).toList();
    }

    private void assertNoOverlaps() {
        for (Pitch pitch : pitches.findAll()) {
            List<ScheduleItem> onPitch = items.findAll().stream()
                    .filter(i -> i.getScheduledPitch().getId().equals(pitch.getId()))
                    .sorted(Comparator.comparing(ScheduleItem::getStartTime)).toList();
            for (int i = 1; i < onPitch.size(); i++) {
                assertThat(onPitch.get(i).getStartTime())
                        .as("Eintrag %d auf %s", i, pitch.getName())
                        .isAfterOrEqualTo(onPitch.get(i - 1).getEndTime());
            }
        }
    }
}
