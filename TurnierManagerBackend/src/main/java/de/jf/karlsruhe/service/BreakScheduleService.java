package de.jf.karlsruhe.service;

import de.jf.karlsruhe.model.base.*;
import de.jf.karlsruhe.model.dto.BreakGlobalCreationDTO;
import de.jf.karlsruhe.model.dto.BreakSingleCreationDTO;
import de.jf.karlsruhe.model.enums.GameStatus;
import de.jf.karlsruhe.model.enums.ScheduledItemType;
import de.jf.karlsruhe.model.repos.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class BreakScheduleService {

    private final AgeGroupRepository ageGroupRepository;
    private final ScheduledItemRepository scheduledItemRepository;
    private final ScheduledBreakRepository scheduledBreakRepository;
    private final PitchRepository pitchRepository;
    private final TournamentRepository tournamentRepository;
    private final ScheduleConflictChecker conflictChecker;

    @Transactional
    public List<ScheduledBreak> setBreakForAgeGroup(BreakSingleCreationDTO dto) {
        AgeGroup ageGroup = ageGroupRepository.findById(dto.ageGroupName())
                .orElseThrow(() -> new IllegalArgumentException("Altersgruppe nicht gefunden"));

        return executeBreakCreation(Collections.singletonList(ageGroup), dto.startTime(), dto.amountOfBreaks(), dto.message());
    }

    @Transactional
    public List<ScheduledBreak> setBreakForAllAgeGroups(BreakGlobalCreationDTO dto) {
        return executeBreakCreation(ageGroupRepository.findAll(), dto.startTime(), dto.amountOfBreaks(), dto.message());
    }

    private List<ScheduledBreak> executeBreakCreation(List<AgeGroup> groups, LocalDateTime desiredStart, int count, String msg) {
        if (count < 1) {
            throw new IllegalArgumentException("Es muss mindestens eine Pause angelegt werden.");
        }
        Tournament t = tournamentRepository.findAll().getFirst();
        Duration length = Duration.ofSeconds(count * (long) (t.getPlayTimeInSeconds() + t.getBreakTimeInSeconds()));

        // 1. Den exakten Slot finden (Sync über alle Plätze + Raster-Einrastung)
        LocalDateTime actualStart = calculateActualStart(desiredStart, length);

        // 2. Platz schaffen in den betroffenen Gruppen und auf ihren Plätzen
        shiftFutureItems(actualStart, length, groups);

        // 3. Pausen-Entitäten für die betroffenen Gruppen anlegen
        List<ScheduledBreak> createdBreaks = new ArrayList<>();
        for (AgeGroup group : groups) {
            List<Pitch> groupPitches = pitchRepository.findByAgeGroup(group);
            createdBreaks.addAll(createBreakItems(groupPitches, actualStart, count, msg, group, t));
        }
        conflictChecker.rejectConflicts(createdBreaks.stream().map(ScheduledBreak::getScheduleItem).toList());
        return createdBreaks;
    }

    /**
     * Frühester Beginn ab der gewünschten Zeit, zu dem auf keinem Platz gespielt wird. Folgt innerhalb der
     * Pausenlänge das nächste Zeitfenster, beginnt die Pause genau dort und bleibt damit im gemeinsamen Raster.
     */
    private LocalDateTime calculateActualStart(LocalDateTime desiredStart, Duration length) {
        LocalDateTime start = conflictChecker.latestPlayedEnd()
                .filter(playedUntil -> playedUntil.isAfter(desiredStart)).orElse(desiredStart);
        List<ScheduleItem> openByStart = scheduledItemRepository.findAll().stream()
                .filter(item -> item.getStatus().isOpen())
                .sorted(Comparator.comparing(ScheduleItem::getStartTime)).toList();

        for (ScheduleItem item : openByStart) {
            if (item.getStartTime().isBefore(start) && item.getEndTime().isAfter(start)) {
                start = item.getEndTime();
            }
        }
        LocalDateTime earliest = start;
        return openByStart.stream().map(ScheduleItem::getStartTime)
                .filter(next -> !next.isBefore(earliest) && next.isBefore(earliest.plus(length)))
                .findFirst().orElse(earliest);
    }

    private void shiftFutureItems(LocalDateTime start, Duration length, List<AgeGroup> groups) {
        // Auf den Plätzen der Gruppen können auch Spiele stehen, die von anderen Gruppen dorthin verschoben wurden
        Set<UUID> affectedPitches = groups.stream().flatMap(group -> pitchRepository.findByAgeGroup(group).stream())
                .map(Pitch::getId).collect(Collectors.toSet());
        List<ScheduleItem> affected = scheduledItemRepository.findItemsStartingAtOrAfter(start).stream()
                .filter(item -> item.getStatus() == GameStatus.SCHEDULED)
                .filter(item -> groups.contains(item.getAgeGroup()) || affectedPitches.contains(item.getScheduledPitch().getId()))
                .toList();
        // Die Pause passt in eine Lücke im Plan
        if (affected.stream().noneMatch(item -> item.getStartTime().isBefore(start.plus(length)))) return;

        affected.forEach(item -> {
            item.setStartTime(item.getStartTime().plus(length));
            item.setEndTime(item.getEndTime().plus(length));
        });
        conflictChecker.rejectConflictsWithOthers(affected);
    }

    private List<ScheduledBreak> createBreakItems(List<Pitch> pitches, LocalDateTime start, int count, String msg, AgeGroup group, Tournament t) {
        List<ScheduledBreak> result = new ArrayList<>();
        long slotTotal = t.getPlayTimeInSeconds() + t.getBreakTimeInSeconds();

        for (Pitch pitch : pitches) {
            for (int i = 0; i < count; i++) {
                LocalDateTime pStart = start.plusSeconds(i * slotTotal);
                ScheduleItem item = scheduledItemRepository.save(ScheduleItem.builder()
                        .startTime(pStart).endTime(pStart.plusSeconds(t.getPlayTimeInSeconds()))
                        .itemType(ScheduledItemType.BREAK).scheduledPitch(pitch).ageGroup(group)
                        .status(GameStatus.SCHEDULED).build());

                result.add(scheduledBreakRepository.save(new ScheduledBreak(null, msg, item)));
            }
        }
        return result;
    }

    @Transactional
    public void deleteBreak(UUID breakId) {
        ScheduledBreak b = scheduledBreakRepository.findById(breakId).orElseThrow();
        ScheduleItem item = b.getScheduleItem();

        scheduledBreakRepository.delete(b);
        if (item != null) scheduledItemRepository.delete(item);
    }
}