package de.jf.karlsruhe.service;

import de.jf.karlsruhe.model.base.ScheduleItem;
import de.jf.karlsruhe.model.enums.GameStatus;
import de.jf.karlsruhe.model.repos.ScheduledItemRepository;
import de.jf.karlsruhe.model.repos.TournamentRepository;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.NoSuchElementException;

/** Start und Ende der Zeitfenster während des Turniers. */
@Service
@RequiredArgsConstructor
public class GameTimingService {

    private final ScheduledItemRepository scheduledItemRepository;
    private final TournamentRepository tournamentRepository;

    /** Markiert ein Zeitfenster als laufend. Solange es läuft, kann es nicht verschoben oder gelöscht werden. */
    @Transactional
    public void startSlot(LocalDateTime plannedStartTime) {
        findOpenSlot(plannedStartTime).forEach(item -> item.setStatus(GameStatus.IN_PROGRESS));
    }

    @Transactional
    public void resetSlot(LocalDateTime plannedStartTime) {
        findOpenSlot(plannedStartTime).forEach(item -> item.setStatus(GameStatus.SCHEDULED));
    }

    /** Beendet ein Zeitfenster und schiebt den restlichen Plan um die Verspätung (oder den Vorsprung) mit. */
    @Transactional
    public void finishAllItemsAtTime(LocalDateTime plannedStartTime, LocalDateTime actualEndTime) {
        List<ScheduleItem> slot = findOpenSlot(plannedStartTime);
        LocalDateTime plannedEnd = slot.stream().map(ScheduleItem::getEndTime).max(Comparator.naturalOrder()).orElseThrow();
        for (ScheduleItem item : slot) {
            item.setStatus(GameStatus.COMPLETED);
            item.setEndTime(actualEndTime);
        }
        shiftRemainingPlan(plannedEnd, actualEndTime);
    }

    private List<ScheduleItem> findOpenSlot(LocalDateTime plannedStartTime) {
        if (plannedStartTime == null) {
            throw new IllegalArgumentException("Geplante Startzeit darf nicht leer sein.");
        }
        List<ScheduleItem> slot = scheduledItemRepository.findAll().stream()
                .filter(item -> item.getStatus().isOpen())
                .filter(item -> Duration.between(item.getStartTime(), plannedStartTime).abs().getSeconds() <= 1)
                .toList();
        if (slot.isEmpty()) {
            throw new NoSuchElementException("Zu dieser Uhrzeit gibt es keine offenen Spiele oder Pausen mehr.");
        }
        return slot;
    }

    /** Verschiebt alle geplanten Einträge gleich weit, damit sie zueinander im selben Raster bleiben. */
    private void shiftRemainingPlan(LocalDateTime plannedEnd, LocalDateTime actualEnd) {
        List<ScheduleItem> upcoming = scheduledItemRepository.findAll().stream()
                .filter(item -> item.getStatus() == GameStatus.SCHEDULED)
                .toList();
        if (upcoming.isEmpty()) return;

        Duration shift = roundUpToMinutes(Duration.between(plannedEnd, actualEnd));

        // Liegt vor dem nächsten Eintrag Luft (etwa bis zu einer festen Startzeit der Hauptrunde), fängt sie
        // die Verspätung auf, und ein früheres Ende zieht den nächsten Eintrag nicht vor.
        Duration breakTime = Duration.ofSeconds(tournamentRepository.findAll().getFirst().getBreakTimeInSeconds());
        LocalDateTime nextStart = upcoming.stream().map(ScheduleItem::getStartTime).min(Comparator.naturalOrder()).orElseThrow();
        if (nextStart.isAfter(plannedEnd.plus(breakTime))) {
            shift = roundUpToMinutes(Duration.between(nextStart, actualEnd.plus(breakTime)));
            if (shift.isNegative()) return;
        }

        for (ScheduleItem item : upcoming) {
            item.setStartTime(item.getStartTime().plus(shift));
            item.setEndTime(item.getEndTime().plus(shift));
        }
    }

    private static Duration roundUpToMinutes(Duration duration) {
        return Duration.ofMinutes(Math.ceilDiv(duration.getSeconds(), 60L));
    }
}
