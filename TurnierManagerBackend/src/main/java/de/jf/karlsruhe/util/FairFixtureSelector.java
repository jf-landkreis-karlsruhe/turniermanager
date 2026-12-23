package de.jf.karlsruhe.util;

import de.jf.karlsruhe.model.base.Team;
import de.jf.karlsruhe.util.RoundRobinScheduler.GamePair;

import java.util.*;

/** Kürzt einen Plan "jeder gegen jeden" so, dass alle Mannschaften möglichst gleich viel spielen. */
public final class FairFixtureSelector {

    private FairFixtureSelector() {
    }

    /**
     * Wählt höchstens {@code limit} Paarungen aus. Die Anzahl der Spiele zweier Mannschaften unterscheidet
     * sich danach um höchstens eins. Dafür können einzelne freie Zeitfenster ungenutzt bleiben.
     */
    public static List<GamePair> select(List<Team> teams, int limit) {
        List<GamePair> fixtures = RoundRobinScheduler.generateSortedFixtures(teams);
        if (limit >= fixtures.size()) {
            return fixtures;
        }

        int gamesPerRound = teams.size() / 2;
        Map<UUID, Integer> counts = new HashMap<>();
        teams.forEach(team -> counts.put(team.getId(), 0));

        List<GamePair> selected = new ArrayList<>();
        int fairSize = 0;
        for (int from = 0; from < fixtures.size() && selected.size() < limit; from += gamesPerRound) {
            List<GamePair> round = new ArrayList<>(fixtures.subList(from, from + gamesPerRound));
            // Wer in einer früheren Runde spielfrei war, kommt zuerst dran
            round.sort(Comparator.comparingInt(pair ->
                    Math.min(counts.get(pair.teamA().getId()), counts.get(pair.teamB().getId()))));
            for (GamePair pair : round) {
                if (selected.size() == limit) break;
                selected.add(pair);
                counts.merge(pair.teamA().getId(), 1, Integer::sum);
                counts.merge(pair.teamB().getId(), 1, Integer::sum);
                if (Collections.max(counts.values()) - Collections.min(counts.values()) <= 1) {
                    fairSize = selected.size();
                }
            }
        }
        return new ArrayList<>(selected.subList(0, fairSize));
    }
}
