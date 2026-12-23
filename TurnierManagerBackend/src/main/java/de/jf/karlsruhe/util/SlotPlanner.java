package de.jf.karlsruhe.util;

import de.jf.karlsruhe.model.base.Pitch;
import de.jf.karlsruhe.model.base.ScheduleItem;
import de.jf.karlsruhe.model.base.Team;
import de.jf.karlsruhe.util.RoundRobinScheduler.GamePair;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Verteilt Paarungen auf die gemeinsamen Zeitfenster. Eine Mannschaft spielt in jedem Zeitfenster höchstens
 * einmal, dafür bleibt ein Feld notfalls frei. Schon belegte Zeiten (etwa Pausen) werden umgangen.
 */
public final class SlotPlanner {

    /** Feld 2 vor Feld 10 */
    private static final Comparator<Pitch> PITCH_ORDER =
            Comparator.comparingInt((Pitch pitch) -> pitch.getName().length()).thenComparing(Pitch::getName);

    private final LocalDateTime firstStart;
    private final Duration playTime;
    private final Duration breakTime;
    private final List<Pitch> pitches;
    private final List<ScheduleItem> occupied;

    /** @param occupied Einträge, die schon im Spielplan stehen. Nur solche auf {@code pitches} zählen. */
    public SlotPlanner(LocalDateTime firstStart, Duration playTime, Duration breakTime,
                       List<Pitch> pitches, List<ScheduleItem> occupied) {
        if (playTime.isZero() || playTime.isNegative() || breakTime.isNegative()) {
            throw new IllegalArgumentException("Die Spielzeit muss größer als null sein, die Pausenzeit mindestens null.");
        }
        this.firstStart = firstStart;
        this.playTime = playTime;
        this.breakTime = breakTime;
        this.pitches = pitches.stream().sorted(PITCH_ORDER).toList();
        this.occupied = occupied;
    }

    public record PlannedGame(GamePair pair, Pitch pitch, LocalDateTime start, LocalDateTime end) {
    }

    /** @return die Spiele in zeitlicher Reihenfolge */
    public List<PlannedGame> plan(List<GamePair> pairs) {
        if (!pairs.isEmpty() && pitches.isEmpty()) {
            throw new IllegalArgumentException("Es sind keine Spielfelder angelegt.");
        }
        List<GamePair> waiting = new LinkedList<>(pairs);
        List<PlannedGame> planned = new ArrayList<>();
        for (LocalDateTime start = firstStart; !waiting.isEmpty(); start = start.plus(playTime).plus(breakTime)) {
            Set<UUID> playing = new HashSet<>();
            for (Pitch pitch : pitches) {
                if (!isFree(pitch, start)) continue;
                GamePair next = takeNext(waiting, playing);
                if (next == null) break;
                playing.add(next.teamA().getId());
                playing.add(next.teamB().getId());
                planned.add(new PlannedGame(next, pitch, start, start.plus(playTime)));
            }
        }
        return planned;
    }

    /** Obergrenze für die Anzahl der Spiele, die bis zu einem Zeitpunkt beendet sein können. */
    public int countGamesUntil(LocalDateTime latestEnd) {
        int games = 0;
        for (LocalDateTime start = firstStart; !start.plus(playTime).isAfter(latestEnd); start = start.plus(playTime).plus(breakTime)) {
            for (Pitch pitch : pitches) {
                if (isFree(pitch, start)) games++;
            }
        }
        return games;
    }

    private boolean isFree(Pitch pitch, LocalDateTime start) {
        return occupied.stream().noneMatch(item -> item.getScheduledPitch().getId().equals(pitch.getId())
                && item.overlaps(start, start.plus(playTime)));
    }

    private static GamePair takeNext(List<GamePair> waiting, Set<UUID> playing) {
        Iterator<GamePair> iterator = waiting.iterator();
        while (iterator.hasNext()) {
            GamePair pair = iterator.next();
            Team a = pair.teamA();
            Team b = pair.teamB();
            if (!playing.contains(a.getId()) && !playing.contains(b.getId())) {
                iterator.remove();
                return pair;
            }
        }
        return null;
    }
}
