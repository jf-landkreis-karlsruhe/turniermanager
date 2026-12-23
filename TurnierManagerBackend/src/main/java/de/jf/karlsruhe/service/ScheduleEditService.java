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
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Änderungen am laufenden Spielplan von Hand. Gespielte Einträge bleiben unberührt, und eine Änderung wird
 * abgelehnt, wenn danach ein Feld doppelt belegt wäre oder eine Mannschaft gleichzeitig zweimal spielen müsste.
 */
@Service
@RequiredArgsConstructor
public class ScheduleEditService {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    private final ScheduledItemRepository itemRepository;
    private final ScheduledGameRepository gameRepository;
    private final ScheduledBreakRepository breakRepository;
    private final PitchRepository pitchRepository;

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
        rejectConflicts(List.of(item));
    }

    /** Tauscht Uhrzeit und Spielfeld zweier Einträge. */
    @Transactional
    public void swap(UUID idA, UUID idB) {
        ScheduleItem a = findOpen(idA);
        ScheduleItem b = findOpen(idB);
        LocalDateTime start = a.getStartTime();
        LocalDateTime end = a.getEndTime();
        Pitch pitch = a.getScheduledPitch();
        a.setStartTime(b.getStartTime());
        a.setEndTime(b.getEndTime());
        a.setScheduledPitch(b.getScheduledPitch());
        b.setStartTime(start);
        b.setEndTime(end);
        b.setScheduledPitch(pitch);
        rejectConflicts(List.of(a, b));
    }

    /** @return Anzahl der verschobenen Spiele und Pausen */
    @Transactional
    public int shift(LocalDateTime from, long minutes, UUID ageGroupId) {
        List<ScheduleItem> items = findOpenFrom(from, ageGroupId);
        items.forEach(item -> item.shiftTime(minutes));
        rejectConflicts(items);
        return items.size();
    }

    private ScheduleItem findOpen(UUID id) {
        ScheduleItem item = itemRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Der Eintrag ist nicht mehr im Spielplan."));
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
                .filter(item -> item.getStatus() == GameStatus.SCHEDULED)
                .filter(item -> ageGroupId == null || item.getAgeGroup().getId().equals(ageGroupId))
                .toList();
    }

    private void deleteItems(List<ScheduleItem> items) {
        breakRepository.deleteAllByScheduleItemIn(items);
        gameRepository.deleteAllByScheduleItemIn(items);
        itemRepository.deleteAll(items);
    }

    /** Wirft bei einer Überschneidung. Die Transaktion wird dadurch zurückgerollt. */
    private void rejectConflicts(List<ScheduleItem> changed) {
        Map<UUID, ScheduledGame> games = gamesByItem();
        List<ScheduleItem> open = itemRepository.findAll().stream()
                .filter(item -> item.getStatus() == GameStatus.SCHEDULED).toList();
        for (ScheduleItem item : changed) {
            for (ScheduleItem other : open) {
                if (item.getId().equals(other.getId()) || !overlaps(item, other)) continue;
                if (item.getScheduledPitch().getId().equals(other.getScheduledPitch().getId())) {
                    throw new IllegalStateException(other.getScheduledPitch().getName() + " ist um "
                            + other.getStartTime().format(TIME) + " Uhr schon belegt ("
                            + describe(games.get(other.getId())) + ").");
                }
                Team shared = sharedTeam(games.get(item.getId()), games.get(other.getId()));
                if (shared != null) {
                    throw new IllegalStateException(shared.getName() + " spielt um "
                            + other.getStartTime().format(TIME) + " Uhr schon auf "
                            + other.getScheduledPitch().getName() + ".");
                }
            }
        }
    }

    private static boolean overlaps(ScheduleItem a, ScheduleItem b) {
        return a.getStartTime().isBefore(b.getEndTime()) && b.getStartTime().isBefore(a.getEndTime());
    }

    private static String describe(ScheduledGame game) {
        return game == null ? "Pause" : "Spiel " + game.getGameNumber();
    }

    private static Team sharedTeam(ScheduledGame a, ScheduledGame b) {
        if (a == null || b == null) return null;
        for (Team team : List.of(a.getTeamA(), a.getTeamB())) {
            if (team.getId().equals(b.getTeamA().getId()) || team.getId().equals(b.getTeamB().getId())) return team;
        }
        return null;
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
