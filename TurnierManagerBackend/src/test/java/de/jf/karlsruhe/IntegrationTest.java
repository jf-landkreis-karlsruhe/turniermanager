package de.jf.karlsruhe;

import de.jf.karlsruhe.model.base.*;
import de.jf.karlsruhe.model.enums.GameStatus;
import de.jf.karlsruhe.model.enums.ScheduledItemType;
import de.jf.karlsruhe.model.repos.*;
import de.jf.karlsruhe.service.GamePlanGeneratorService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Basis für Tests gegen den kompletten Spring-Kontext. Die Tests laufen bewusst nicht in einer
 * umschließenden Transaktion, damit Rollbacks sich wie im echten Betrieb verhalten.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public abstract class IntegrationTest {

    protected static final LocalDateTime START = LocalDateTime.of(2027, 3, 20, 10, 0);
    protected static final int PLAY_SECONDS = 600;
    protected static final int BREAK_SECONDS = 300;

    @Autowired protected MockMvc mvc;
    @Autowired protected TransactionTemplate tx;
    @Autowired protected EntityManager em;
    @Autowired protected TournamentRepository tournaments;
    @Autowired protected AgeGroupRepository ageGroups;
    @Autowired protected PitchRepository pitches;
    @Autowired protected TeamRepository teams;
    @Autowired protected RoundRepository rounds;
    @Autowired protected LeagueRepository leagues;
    @Autowired protected ScheduledItemRepository items;
    @Autowired protected ScheduledGameRepository games;
    @Autowired protected ScheduledBreakRepository breaks;
    @Autowired protected GamePlanGeneratorService generator;

    @BeforeEach
    void emptyDatabase() {
        tx.executeWithoutResult(s -> {
            breaks.deleteAllInBatch();
            games.deleteAllInBatch();
            items.deleteAllInBatch();
            em.createNativeQuery("DELETE FROM league_team").executeUpdate();
            leagues.deleteAllInBatch();
            rounds.deleteAllInBatch();
            teams.deleteAllInBatch();
            pitches.deleteAllInBatch();
            ageGroups.deleteAllInBatch();
            tournaments.deleteAllInBatch();
        });
    }

    protected Tournament createTournament() {
        return tournaments.save(Tournament.builder().name("Testturnier").startTime(START)
                .playTimeInSeconds(PLAY_SECONDS).breakTimeInSeconds(BREAK_SECONDS).build());
    }

    protected AgeGroup createAgeGroup(String name, int teamCount, int pitchCount) {
        AgeGroup group = ageGroups.save(AgeGroup.builder().name(name).build());
        for (int i = 1; i <= teamCount; i++) {
            teams.save(Team.builder().name(name + " Team " + i).ageGroup(group).build());
        }
        for (int i = 1; i <= pitchCount; i++) {
            pitches.save(Pitch.builder().name(name + " Platz " + (char) ('A' + i - 1)).ageGroup(group).build());
        }
        return group;
    }

    /** Alle Spiele, chronologisch und bei Gleichstand nach Spielnummer sortiert. */
    protected List<ScheduledGame> allGames() {
        List<ScheduledGame> all = new ArrayList<>(games.findAll());
        all.sort(Comparator.comparing((ScheduledGame g) -> g.getScheduleItem().getStartTime())
                .thenComparing(ScheduledGame::getGameNumber));
        return all;
    }

    protected List<ScheduleItem> itemsOf(AgeGroup group, ScheduledItemType type) {
        return items.findByAgeGroupOrderByStartTimeAsc(group).stream()
                .filter(i -> i.getItemType() == type).toList();
    }

    protected void setStatus(ScheduledGame game, GameStatus status) {
        ScheduleItem item = game.getScheduleItem();
        item.setStatus(status);
        items.save(item);
    }
}
