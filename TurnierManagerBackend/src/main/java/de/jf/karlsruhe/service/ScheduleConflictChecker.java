package de.jf.karlsruhe.service;

import de.jf.karlsruhe.model.base.ScheduleItem;
import de.jf.karlsruhe.model.base.ScheduledGame;
import de.jf.karlsruhe.model.base.Team;
import de.jf.karlsruhe.model.repos.ScheduledGameRepository;
import de.jf.karlsruhe.model.repos.ScheduledItemRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Prüft Änderungen am Spielplan. Jede Methode wirft bei einem Konflikt eine {@link IllegalStateException} mit
 * einer Meldung für die Turnierleitung. Die Transaktion der Änderung wird dadurch zurückgerollt.
 */
@Component
@RequiredArgsConstructor
public class ScheduleConflictChecker {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    private final ScheduledItemRepository itemRepository;
    private final ScheduledGameRepository gameRepository;

    /** Für einzeln geänderte Einträge: Jeder wird mit allen anderen offenen Einträgen verglichen. */
    public void rejectConflicts(Collection<ScheduleItem> changed) {
        rejectConflicts(changed, Set.of());
    }

    /**
     * Für Einträge, die gemeinsam um dieselbe Zeit verschoben wurden. Untereinander kann dabei kein neuer
     * Konflikt entstehen, deshalb wird nur mit den übrigen offenen Einträgen verglichen.
     */
    public void rejectConflictsWithOthers(Collection<ScheduleItem> shifted) {
        rejectConflicts(shifted, shifted.stream().map(ScheduleItem::getId).collect(Collectors.toSet()));
    }

    /** Ein Eintrag vor dem zuletzt gespielten Spiel würde beim Beenden den ganzen Plan verschieben. */
    public void rejectStartInThePast(Collection<ScheduleItem> changed) {
        latestPlayedEnd().ifPresent(playedUntil -> {
            if (changed.stream().anyMatch(item -> item.getStartTime().isBefore(playedUntil))) {
                throw new IllegalStateException("Bis " + playedUntil.format(TIME)
                        + " Uhr wurde schon gespielt. Bitte eine spätere Uhrzeit wählen.");
            }
        });
    }

    public Optional<LocalDateTime> latestPlayedEnd() {
        return itemRepository.findAll().stream()
                .filter(item -> item.getStatus().isPlayed())
                .map(ScheduleItem::getEndTime)
                .max(Comparator.naturalOrder());
    }

    private void rejectConflicts(Collection<ScheduleItem> changed, Set<UUID> ignored) {
        Map<UUID, ScheduledGame> games = gameRepository.findAll().stream()
                .collect(Collectors.toMap(game -> game.getScheduleItem().getId(), game -> game));
        List<ScheduleItem> open = itemRepository.findAll().stream()
                .filter(item -> item.getStatus().isOpen() && !ignored.contains(item.getId())).toList();
        for (ScheduleItem item : changed) {
            for (ScheduleItem other : open) {
                if (item.getId().equals(other.getId()) || !item.overlaps(other.getStartTime(), other.getEndTime())) continue;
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
}
