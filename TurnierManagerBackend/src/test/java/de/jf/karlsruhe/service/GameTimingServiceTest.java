package de.jf.karlsruhe.service;

import de.jf.karlsruhe.IntegrationTest;
import de.jf.karlsruhe.model.base.*;
import de.jf.karlsruhe.model.dto.StartQualificationDTO;
import de.jf.karlsruhe.model.enums.GameStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class GameTimingServiceTest extends IntegrationTest {

    @Autowired GameTimingService timing;

    @BeforeEach
    void plan() {
        createTournament();
        createAgeGroup("U13", 4, 1);
        generator.startQualification(StartQualificationDTO.fullRoundRobin());
    }

    @Test
    void finishingLateMovesTheRemainingPlan() {
        List<LocalDateTime> before = starts();

        timing.finishAllItemsAtTime(START, START.plusSeconds(PLAY_SECONDS).plusMinutes(4));

        assertThat(allGames().getFirst().getScheduleItem().getStatus()).isEqualTo(GameStatus.COMPLETED);
        assertThat(starts().subList(1, 6))
                .isEqualTo(before.subList(1, 6).stream().map(t -> t.plusMinutes(4)).toList());
    }

    @Test
    void finishingOnTimeKeepsThePlan() {
        List<LocalDateTime> before = starts();

        timing.finishAllItemsAtTime(START, START.plusSeconds(PLAY_SECONDS));

        assertThat(starts()).isEqualTo(before);
    }

    @Test
    void finishingAnUnknownSlotChangesNothing() {
        List<LocalDateTime> before = starts();

        timing.finishAllItemsAtTime(START.minusHours(1), START);

        assertThat(starts()).isEqualTo(before);
    }

    @Test
    void swapExchangesTimeAndPitch() {
        ScheduleItem a = allGames().get(0).getScheduleItem();
        ScheduleItem b = allGames().get(3).getScheduleItem();

        timing.swapTimes(a.getId(), b.getId());

        assertThat(items.findById(a.getId()).orElseThrow().getStartTime()).isEqualTo(b.getStartTime());
        assertThat(items.findById(b.getId()).orElseThrow().getStartTime()).isEqualTo(a.getStartTime());
    }

    private List<LocalDateTime> starts() {
        return allGames().stream().map(g -> g.getScheduleItem().getStartTime()).toList();
    }
}
