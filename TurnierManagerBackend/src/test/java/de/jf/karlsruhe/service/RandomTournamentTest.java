package de.jf.karlsruhe.service;

import de.jf.karlsruhe.IntegrationTest;
import de.jf.karlsruhe.PlanAssertions;
import de.jf.karlsruhe.model.base.*;
import de.jf.karlsruhe.model.dto.*;
import de.jf.karlsruhe.model.enums.GameStatus;
import de.jf.karlsruhe.model.enums.ScheduledItemType;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spielt ganze Turniere durch und greift dabei zufällig in den Plan ein. Nach jedem Schritt müssen die
 * Grundregeln gelten. Der Startwert steht im Testnamen, ein Fehler lässt sich damit genau wiederholen.
 */
class RandomTournamentTest extends IntegrationTest {

    private static final int[] SHIFTS = {-30, -15, -7, 5, 10, 15, 20, 45};

    @Autowired GameTimingService timing;
    @Autowired ScheduleEditService schedule;
    @Autowired BreakScheduleService breakService;
    @Autowired GameScoreService scoreService;
    @Autowired ExportService exportService;

    private final List<String> history = new ArrayList<>();
    private Random random;
    private int accepted;

    /** Zustand eines gespielten Spiels. Nichts davon darf sich später noch ändern. */
    private record Played(LocalDateTime start, LocalDateTime end, UUID pitch, UUID teamA, UUID teamB) {
    }

    @ParameterizedTest(name = "Startwert {0}")
    @ValueSource(longs = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12})
    void planStaysPlayableUntilTheLastGame(long seed) {
        random = new Random(seed);
        createTournament();
        createAgeGroup("bis 13", 4 + random.nextInt(4), 1 + random.nextInt(3));
        createAgeGroup("ab 13", 3 + random.nextInt(4), 1 + random.nextInt(2));
        createAgeGroup("Kinder", 3, 1);
        generator.startQualification(StartQualificationDTO.fullRoundRobin());
        checkEverything();

        playRound(8);
        enterMissingScores();
        startFinalStage();
        checkEverything();
        playRound(Integer.MAX_VALUE);

        assertThat(items.findAll()).as(history()).noneMatch(item -> item.getStatus().isOpen());
        assertThat(accepted).as("Eingriffe, die angenommen wurden").isGreaterThan(10);
    }

    private void playRound(int maxSlots) {
        for (int played = 0; played < maxSlots && !slots().isEmpty(); played++) {
            for (int i = random.nextInt(4); i > 0; i--) intervene();
            if (slots().isEmpty()) return;

            LocalDateTime slot = slots().getFirst().startTime();
            step("Start " + slot, () -> timing.startSlot(slot));
            for (int i = random.nextInt(3); i > 0; i--) intervene();
            assertThat(slots().getFirst().startTime()).as(history()).isEqualTo(slot);

            LocalDateTime end = slot.plusSeconds(slots().getFirst().playTimeInSeconds() - 120 + random.nextInt(600));
            step("Ende " + slot + " um " + end, () -> timing.finishAllItemsAtTime(slot, end));
            if (random.nextInt(3) > 0) enterMissingScores();
        }
    }

    /** Ein zufälliger Eingriff. Wird er abgelehnt, muss der Plan genau so bleiben wie vorher. */
    private void intervene() {
        List<ScheduleEntryDTO> before = schedule.getSchedule();
        List<ScheduleEntryDTO> open = before.stream().filter(entry -> entry.status().isOpen()).toList();
        if (open.isEmpty()) return;
        ScheduleEntryDTO entry = pick(open);
        ScheduleEntryDTO other = pick(open);
        UUID group = random.nextBoolean() ? null : entry.ageGroupId();
        int minutes = SHIFTS[random.nextInt(SHIFTS.length)];

        try {
            switch (random.nextInt(14)) {
                case 0, 1, 2 -> step("Verschiebe ab " + entry.startTime() + " um " + minutes + " (" + group + ")",
                        () -> schedule.shift(entry.startTime(), minutes, group));
                case 3, 4, 5 -> step("Tausche " + entry + " mit " + other, () -> schedule.swap(entry.id(), other.id()));
                case 6, 7, 8 -> {
                    Pitch pitch = pick(pitches.findAll());
                    LocalDateTime start = random.nextBoolean() ? other.startTime() : other.startTime().plusMinutes(minutes);
                    step("Lege " + entry + " auf " + start + " " + pitch.getName(), () -> schedule.move(entry.id(), start, pitch.getId()));
                }
                case 9 -> step("Lösche " + entry, () -> schedule.delete(entry.id()));
                case 10 -> step("Pause für alle " + entry.startTime().plusMinutes(minutes), () -> breakService.setBreakForAllAgeGroups(
                        new BreakGlobalCreationDTO(entry.startTime().plusMinutes(minutes), 1, "Pause")));
                case 11, 12 -> step("Pause " + entry.ageGroup() + " " + entry.startTime(), () -> breakService.setBreakForAgeGroup(
                        new BreakSingleCreationDTO(entry.startTime(), 1 + random.nextInt(2), entry.ageGroupId(), "Pause")));
                default -> breaks.findAll().stream().filter(b -> b.getScheduleItem().getStatus() == GameStatus.SCHEDULED)
                        .findFirst().ifPresent(b -> step("Lösche Pause", () -> breakService.deleteBreak(b.getId())));
            }
            accepted++;
        } catch (IllegalStateException rejected) {
            assertThat(rejected.getMessage()).as(history()).isNotBlank();
            assertThat(schedule.getSchedule()).as(history()).isEqualTo(before);
        }
    }

    private void step(String description, Runnable action) {
        history.add(description);
        Map<UUID, Played> playedBefore = playedGames();
        Map<UUID, LocalDateTime> runningBefore = items.findAll().stream()
                .filter(item -> item.getStatus() == GameStatus.IN_PROGRESS)
                .collect(Collectors.toMap(ScheduleItem::getId, ScheduleItem::getStartTime));

        action.run();

        assertThat(playedGames()).as(history()).containsAllEntriesOf(playedBefore);
        Map<UUID, LocalDateTime> starts = items.findAll().stream()
                .collect(Collectors.toMap(ScheduleItem::getId, ScheduleItem::getStartTime));
        assertThat(starts).as(history()).containsAllEntriesOf(runningBefore);
        checkEverything();
    }

    private void checkEverything() {
        List<ScheduleItem> allItems = items.findAll();
        List<ScheduledGame> allGames = games.findAll();
        try {
            PlanAssertions.assertPlayable(allItems, allGames);
        } catch (AssertionError e) {
            throw new AssertionError(history() + "\n" + e.getMessage(), e);
        }

        // Die Schiedsrichteransicht zeigt genau die offenen Einträge
        long listed = slots().stream().mapToLong(slot -> slot.games().size()).sum();
        assertThat(listed).as(history()).isEqualTo(allItems.stream().filter(item -> item.getStatus().isOpen()).count());

        // Die Website zeigt jedes Spiel und jede Pause genau einmal, Ergebnisse nur wenn sie eingetragen sind
        List<ExportAgeGroupDTO> exported = exportService.exportTournament().getAgeGroups().stream()
                .map(ref -> exportService.exportAgeGroup(ref.getId())).toList();
        Map<Integer, ScheduledGame> byNumber = allGames.stream().collect(Collectors.toMap(ScheduledGame::getGameNumber, Function.identity()));
        List<ExportMatchDTO> matches = exported.stream().flatMap(group -> group.getMatches().stream()).toList();
        assertThat(matches).as(history()).extracting(match -> (int) match.getId()).containsExactlyInAnyOrderElementsOf(byNumber.keySet());
        for (ExportMatchDTO match : matches) {
            GameStatus status = byNumber.get((int) match.getId()).getScheduleItem().getStatus();
            assertThat(match.getScoreA() != null).as(history()).isEqualTo(status == GameStatus.COMPLETED_AND_STATED);
        }
        assertThat(exported.stream().mapToInt(group -> group.getPauseTimes().size()).sum()).as(history())
                .isEqualTo((int) allItems.stream().filter(item -> item.getItemType() == ScheduledItemType.BREAK).count());
    }

    private void enterMissingScores() {
        for (ScheduledGame game : allGames()) {
            if (game.getScheduleItem().getStatus() == GameStatus.COMPLETED) {
                scoreService.updateGameScoreByUuid(game.getId(), random.nextInt(15), random.nextInt(15));
            }
        }
    }

    private void startFinalStage() {
        HashMap<UUID, Integer> leagueSizes = new HashMap<>();
        ageGroups.findAll().forEach(group -> leagueSizes.put(group.getId(), 2 + random.nextInt(3)));
        int playSeconds = random.nextBoolean() ? PLAY_SECONDS : 480;
        step("Hauptrunde mit " + playSeconds + " Sekunden Spielzeit", () -> generator.endQualificationDetailed(
                new EndQualificationRoundDetailedDTO(leagueSizes, playSeconds, BREAK_SECONDS, "Hauptrunde", null)));
        // Jede Mannschaft ist in genau einer Liga der Hauptrunde
        tx.executeWithoutResult(s -> {
            List<UUID> placed = rounds.findAll().stream().max(Comparator.comparingInt(Round::getOrderIndex)).orElseThrow()
                    .getLeagues().stream().flatMap(league -> league.getTeams().stream()).map(Team::getId).toList();
            assertThat(placed).containsExactlyInAnyOrderElementsOf(teams.findAll().stream().map(Team::getId).toList());
        });
    }

    private Map<UUID, Played> playedGames() {
        return games.findAll().stream()
                .filter(game -> game.getScheduleItem().getStatus() == GameStatus.COMPLETED_AND_STATED)
                .collect(Collectors.toMap(ScheduledGame::getId, game -> new Played(
                        game.getScheduleItem().getStartTime(), game.getScheduleItem().getEndTime(),
                        game.getScheduleItem().getScheduledPitch().getId(), game.getTeamA().getId(), game.getTeamB().getId())));
    }

    private List<GameScheduleDateTimeDTO> slots() {
        return scoreService.getActiveGamesSortedDateTimeList();
    }

    private <T> T pick(List<T> list) {
        return list.get(random.nextInt(list.size()));
    }

    private String history() {
        return "Letzte Schritte:\n" + String.join("\n", history.subList(Math.max(0, history.size() - 8), history.size()));
    }
}
