package de.jf.karlsruhe;

import de.jf.karlsruhe.model.base.ScheduleItem;
import de.jf.karlsruhe.model.base.ScheduledGame;

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/** Regeln, die in jedem Zustand des Turniers gelten müssen. */
public final class PlanAssertions {

    private PlanAssertions() {
    }

    /** Kein Feld ist doppelt belegt und keine Mannschaft spielt gleichzeitig zweimal. */
    public static void assertPlayable(List<ScheduleItem> items, List<ScheduledGame> games) {
        Map<UUID, ScheduledGame> gameByItem = new HashMap<>();
        games.forEach(game -> gameByItem.put(game.getScheduleItem().getId(), game));
        List<ScheduleItem> open = items.stream().filter(item -> item.getStatus().isOpen())
                .sorted(Comparator.comparing(ScheduleItem::getStartTime)).toList();
        for (int i = 0; i < open.size(); i++) {
            for (int j = i + 1; j < open.size(); j++) {
                ScheduleItem a = open.get(i);
                ScheduleItem b = open.get(j);
                if (!b.getStartTime().isBefore(a.getEndTime())) continue;
                assertThat(a.getScheduledPitch().getId()).as("Feld um %s doppelt belegt", b.getStartTime())
                        .isNotEqualTo(b.getScheduledPitch().getId());
                assertThat(Collections.disjoint(teams(gameByItem.get(a.getId())), teams(gameByItem.get(b.getId()))))
                        .as("Mannschaft um %s doppelt eingeplant", b.getStartTime()).isTrue();
            }
        }
    }

    private static Set<UUID> teams(ScheduledGame game) {
        return game == null ? Set.of() : Set.of(game.getTeamA().getId(), game.getTeamB().getId());
    }
}
