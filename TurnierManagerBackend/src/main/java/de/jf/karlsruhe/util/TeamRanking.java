package de.jf.karlsruhe.util;

import java.util.Comparator;
import java.util.function.Function;
import java.util.function.ToDoubleFunction;
import java.util.function.ToIntFunction;
import java.util.function.ToLongFunction;

/** Eine Rangfolge für Tabelle und Einteilung der Hauptrunde, damit beide nie voneinander abweichen. */
public final class TeamRanking {

    private TeamRanking() {
    }

    /**
     * Punkte pro Spiel, Tordifferenz pro Spiel, Punkte, Tordifferenz, Tore, Name. Der Durchschnitt zählt zuerst,
     * weil nicht alle Mannschaften gleich viele Spiele haben müssen.
     */
    public static <T> Comparator<T> of(ToLongFunction<T> games, ToIntFunction<T> points,
                                       ToIntFunction<T> goals, ToIntFunction<T> goalsAgainst, Function<T, String> name) {
        ToIntFunction<T> difference = team -> goals.applyAsInt(team) - goalsAgainst.applyAsInt(team);
        ToDoubleFunction<T> averagePoints = team -> (double) points.applyAsInt(team) / Math.max(1, games.applyAsLong(team));
        ToDoubleFunction<T> averageDifference = team -> (double) difference.applyAsInt(team) / Math.max(1, games.applyAsLong(team));
        return Comparator.comparingDouble(averagePoints).reversed()
                .thenComparing(Comparator.comparingDouble(averageDifference).reversed())
                .thenComparing(Comparator.comparingInt(points).reversed())
                .thenComparing(Comparator.comparingInt(difference).reversed())
                .thenComparing(Comparator.comparingInt(goals).reversed())
                .thenComparing(name);
    }
}
