package de.jf.karlsruhe.service;

import de.jf.karlsruhe.model.base.*;
import de.jf.karlsruhe.model.dto.ScheduleEntryDTO;
import de.jf.karlsruhe.model.enums.GameStatus;
import de.jf.karlsruhe.model.repos.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Änderungen am laufenden Spielplan von Hand. Gespielte Einträge bleiben unberührt, und eine Änderung wird
 * abgelehnt, wenn danach ein Feld doppelt belegt wäre oder eine Mannschaft gleichzeitig zweimal spielen müsste.
 */
@Service
@RequiredArgsConstructor
public class ScheduleEditService {

    private final ScheduledItemRepository itemRepository;
    private final ScheduledGameRepository gameRepository;
    private final ScheduledBreakRepository breakRepository;
    private final PitchRepository pitchRepository;
    private final ScheduleConflictChecker conflictChecker;

    @Transactional(readOnly = true)
    public List<ScheduleEntryDTO> getSchedule() {
        Map<UUID, ScheduledGame> games = gamesByItem();
        Map<UUID, String> messages = breakRepository.findAll().stream()
                .filter(b -> b.getScheduleItem() != null && b.getMessage() != null)
                .collect(Collectors.toMap(b -> b.getScheduleItem().getId(), ScheduledBreak::getMessage));
        return itemRepository.findAll().stream()
                .map(item -> toEntry(item, games.get(item.getId()), messages.get(item.getId())))
                .sorted(Comparator.comparing(ScheduleEntryDTO::startTime)
                        .thenComparing(ScheduleEntryDTO::pitch, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
    }

    @Transactional
    public void delete(UUID id) {
        deleteItems(List.of(findOpen(id)));
    }

    /** @return Anzahl der gelöschten Spiele und Pausen */
    @Transactional
    public int deleteFrom(LocalDateTime from, UUID ageGroupId) {
        List<ScheduleItem> items = findOpenFrom(from, ageGroupId);
        deleteItems(items);
        return items.size();
    }

    @Transactional
    public void move(UUID id, LocalDateTime startTime, UUID pitchId) {
        if (startTime == null || pitchId == null) {
            throw new IllegalArgumentException("Uhrzeit und Spielfeld müssen angegeben sein.");
        }
        ScheduleItem item = findOpen(id);
        Pitch pitch = pitchRepository.findById(pitchId)
                .orElseThrow(() -> new NoSuchElementException("Das Spielfeld gibt es nicht mehr."));
        Duration duration = Duration.between(item.getStartTime(), item.getEndTime());
        item.setStartTime(startTime);
        item.setEndTime(startTime.plus(duration));
        item.setScheduledPitch(pitch);
        conflictChecker.rejectStartInThePast(List.of(item));
        conflictChecker.rejectConflicts(List.of(item));
    }

    /** Tauscht Uhrzeit und Spielfeld zweier Einträge. Jeder behält seine Dauer. */
    @Transactional
    public void swap(UUID idA, UUID idB) {
        ScheduleItem a = findOpen(idA);
        ScheduleItem b = findOpen(idB);
        Duration durationA = Duration.between(a.getStartTime(), a.getEndTime());
        Duration durationB = Duration.between(b.getStartTime(), b.getEndTime());
        LocalDateTime start = a.getStartTime();
        Pitch pitch = a.getScheduledPitch();
        a.setStartTime(b.getStartTime());
        a.setEndTime(b.getStartTime().plus(durationA));
        a.setScheduledPitch(b.getScheduledPitch());
        b.setStartTime(start);
        b.setEndTime(start.plus(durationB));
        b.setScheduledPitch(pitch);
        conflictChecker.rejectConflicts(List.of(a, b));
    }

    /** @return Anzahl der verschobenen Spiele und Pausen */
    @Transactional
    public int shift(LocalDateTime from, long minutes, UUID ageGroupId) {
        return shift(findOpenFrom(from, ageGroupId), minutes);
    }

    /** Verschiebt alles, was vor einem Zeitpunkt beginnt und noch nicht gespielt ist. */
    @Transactional
    public int shiftBefore(LocalDateTime threshold, long minutes, UUID ageGroupId) {
        return shift(itemRepository.findByStartTimeIsBefore(threshold).stream()
                .filter(item -> isEditable(item, ageGroupId)).toList(), minutes);
    }

    private int shift(List<ScheduleItem> items, long minutes) {
        items.forEach(item -> item.shiftTime(minutes));
        if (minutes < 0) {
            conflictChecker.rejectStartInThePast(items);
        }
        conflictChecker.rejectConflictsWithOthers(items);
        return items.size();
    }

    private ScheduleItem findOpen(UUID id) {
        ScheduleItem item = itemRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Der Eintrag ist nicht mehr im Spielplan."));
        if (item.getStatus() == GameStatus.IN_PROGRESS) {
            throw new IllegalStateException("Der Eintrag läuft gerade und kann erst nach dem Beenden geändert werden.");
        }
        if (item.getStatus() != GameStatus.SCHEDULED) {
            throw new IllegalStateException("Gespielte Spiele und vergangene Pausen können nicht mehr geändert werden.");
        }
        return item;
    }

    private List<ScheduleItem> findOpenFrom(LocalDateTime from, UUID ageGroupId) {
        if (from == null) {
            throw new IllegalArgumentException("Es muss eine Uhrzeit angegeben sein.");
        }
        return itemRepository.findItemsStartingAtOrAfter(from).stream()
                .filter(item -> isEditable(item, ageGroupId))
                .toList();
    }

    private static boolean isEditable(ScheduleItem item, UUID ageGroupId) {
        return item.getStatus() == GameStatus.SCHEDULED
                && (ageGroupId == null || item.getAgeGroup().getId().equals(ageGroupId));
    }

    private void deleteItems(List<ScheduleItem> items) {
        breakRepository.deleteAllByScheduleItemIn(items);
        gameRepository.deleteAllByScheduleItemIn(items);
        itemRepository.deleteAll(items);
    }

    private Map<UUID, ScheduledGame> gamesByItem() {
        return gameRepository.findAll().stream()
                .collect(Collectors.toMap(game -> game.getScheduleItem().getId(), game -> game));
    }

    private static ScheduleEntryDTO toEntry(ScheduleItem item, ScheduledGame game, String message) {
        Pitch pitch = item.getScheduledPitch();
        return new ScheduleEntryDTO(
                item.getId(), item.getItemType(), item.getStatus(), item.getStartTime(), item.getEndTime(),
                pitch == null ? null : pitch.getId(), pitch == null ? null : pitch.getName(),
                item.getAgeGroup().getId(), item.getAgeGroup().getName(),
                game == null ? null : game.getGameNumber(),
                game == null ? null : game.getTeamA().getName(),
                game == null ? null : game.getTeamB().getName(),
                message
        );
    }
}
