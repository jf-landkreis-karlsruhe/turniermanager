package de.jf.karlsruhe.service;

import de.jf.karlsruhe.model.base.*;
import de.jf.karlsruhe.model.dto.EmergencyGameInsertationDTO;
import de.jf.karlsruhe.model.dto.EndQualificationRoundDetailedDTO;
import de.jf.karlsruhe.model.dto.PlannedAgeGroupDTO;
import de.jf.karlsruhe.model.dto.StartQualificationDTO;
import de.jf.karlsruhe.model.dto.TeamStatsDTO;
import de.jf.karlsruhe.model.enums.GameStatus;
import de.jf.karlsruhe.model.enums.RoundType;
import de.jf.karlsruhe.model.enums.ScheduledItemType;
import de.jf.karlsruhe.model.repos.*;
import de.jf.karlsruhe.util.FairFixtureSelector;
import de.jf.karlsruhe.util.RoundRobinScheduler;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class GamePlanGeneratorService {

    private final ScheduledItemRepository scheduledItemRepository;
    private final ScheduledGameRepository scheduledGameRepository;
    private final PitchRepository pitchRepository;
    private final LeagueRepository leagueRepository;
    private final RoundRepository roundRepository;
    private final TournamentRepository tournamentRepository;
    private final TeamRepository teamRepository;
    private final AgeGroupRepository ageGroupRepository;
    private final ScheduledBreakRepository scheduledBreakRepository;

    /**
     * Sammelt die nächstverfügbare Startzeit für alle Pitches einer Altersgruppe,
     * unter Berücksichtigung der Break Time.
     *
     * @param earliestStart Vor diesem Zeitpunkt wird kein Spiel geplant.
     */
    public Map<Pitch, LocalDateTime> getNextAvailableTimePerPitch(
            AgeGroup ageGroup, LocalDateTime earliestStart, int initialBreakSeconds) {

        Map<Pitch, LocalDateTime> pitchNextAvailableTimes = new HashMap<>();
        for (Pitch pitch : pitchRepository.findByAgeGroup(ageGroup)) {
            LocalDateTime nextAvailableTime = scheduledItemRepository.findLatestEndTimeByPitchId(pitch.getId())
                    .map(time -> time.plusSeconds(initialBreakSeconds))
                    .filter(time -> time.isAfter(earliestStart))
                    .orElse(earliestStart);
            pitchNextAvailableTimes.put(pitch, nextAvailableTime);
        }
        return pitchNextAvailableTimes;
    }

    /**
     * Frühester Beginn einer Altersgruppe. Eine eigene Startzeit wird auf das nächste gemeinsame Zeitfenster
     * gelegt, damit die Spiele aller Gruppen weiterhin gleichzeitig angepfiffen werden.
     */
    private LocalDateTime earliestStart(AgeGroup ageGroup, LocalDateTime roundStart, Tournament tournament) {
        LocalDateTime ownStart = ageGroup.getStartTime();
        if (ownStart == null || !ownStart.isAfter(roundStart)) {
            return roundStart;
        }
        long slot = tournament.getPlayTimeInSeconds() + tournament.getBreakTimeInSeconds();
        long slots = Math.ceilDiv(Duration.between(roundStart, ownStart).getSeconds(), slot);
        return roundStart.plusSeconds(slots * slot);
    }

    /**
     * Findet den Pitch, der am frühesten verfügbar ist, basierend auf der aktuellen Map.
     *
     * @param pitchNextAvailableTimes Die Map der Pitches und ihrer nächsten freien Zeitpunkte.
     * @return Der Pitch, der am frühesten frei wird.
     */
    public Pitch findBestAvailablePitch(Map<Pitch, LocalDateTime> pitchNextAvailableTimes) {
        if (pitchNextAvailableTimes.isEmpty()) {
            throw new IllegalStateException("Keine Pitches zur Planung verfügbar.");
        }

        return pitchNextAvailableTimes.entrySet().stream()
                .min(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .orElseThrow(() -> new IllegalStateException("Interner Fehler: Konnte keinen besten Pitch finden."));
    }


    public record GameSchedulingTask(
            ScheduledGame game,
            League league,
            AgeGroup ageGroup
    ) {
    }

    @Transactional
    public void generateScheduleForMultipleLeague(List<League> leagues, Tournament tournament, LocalDateTime roundStart) {
        List<List<GameSchedulingTask>> tasksPerLeague = new ArrayList<>();

        for (League league : leagues) {
            List<GameSchedulingTask> tasks = prepareTasksForLeague(league);
            tasksPerLeague.add(tasks);
        }

        Queue<GameSchedulingTask> queuedTasks = mergeTasksRoundRobin(tasksPerLeague);

        Map<AgeGroup, Map<Pitch, LocalDateTime>> ageGroupPitchMaps = new HashMap<>();

        int playTimeSeconds = tournament.getPlayTimeInSeconds();
        int breakTimeSeconds = tournament.getBreakTimeInSeconds();
        Duration gameDuration = Duration.ofSeconds(playTimeSeconds);
        int nextNumber = getNextGameNumber();

        while (!queuedTasks.isEmpty()) {
            GameSchedulingTask task = queuedTasks.poll();
            ScheduledGame game = task.game();
            AgeGroup ageGroup = task.ageGroup();

            Map<Pitch, LocalDateTime> pitchNextAvailableTimes = ageGroupPitchMaps.computeIfAbsent(ageGroup,
                    ag -> getNextAvailableTimePerPitch(ag, earliestStart(ag, roundStart, tournament), breakTimeSeconds));

            Pitch bestPitch = findBestAvailablePitch(pitchNextAvailableTimes);
            LocalDateTime startTime = pitchNextAvailableTimes.get(bestPitch);
            LocalDateTime endTime = startTime.plus(gameDuration);

            // 1. ScheduleItem erstellen & speichern
            ScheduleItem gameItem = scheduledItemRepository.save(ScheduleItem.builder()
                    .ageGroup(ageGroup)
                    .itemType(ScheduledItemType.GAME)
                    .startTime(startTime)
                    .endTime(endTime)
                    .scheduledPitch(bestPitch)
                    .status(GameStatus.SCHEDULED)
                    .league(task.league()) // Hier haben wir Zugriff auf die Liga!
                    .build());

            // 2. Game verknüpfen & speichern
            game.setScheduleItem(gameItem);
            game.setGameNumber(nextNumber++);
            scheduledGameRepository.save(game);

            // 3. Nächste freie Zeit auf diesem Platz aktualisieren
            pitchNextAvailableTimes.put(bestPitch, endTime.plusSeconds(breakTimeSeconds));
        }
    }

    // Hilfsmethode: Erzeugt die Tasks
    public List<GameSchedulingTask> prepareTasksForLeague(League league) {
        List<RoundRobinScheduler.GamePair> allFixtures = RoundRobinScheduler.generateSortedFixtures(league.getTeams());

        return allFixtures.stream().map(pairing -> {
            ScheduledGame game = ScheduledGame.builder()
                    .teamA(pairing.teamA())
                    .teamB(pairing.teamB())
                    .build();
            return new GameSchedulingTask(game, league, league.getAgeGroup());
        }).collect(Collectors.toList());
    }

    // Hilfsmethode: Das Round-Robin-Merging für Tasks
    public Queue<GameSchedulingTask> mergeTasksRoundRobin(List<List<GameSchedulingTask>> tasksPerLeague) {
        Queue<GameSchedulingTask> interleavedQueue = new LinkedList<>();
        boolean itemsRemaining = true;
        int index = 0;

        while (itemsRemaining) {
            itemsRemaining = false;
            for (List<GameSchedulingTask> leagueTasks : tasksPerLeague) {
                if (index < leagueTasks.size()) {
                    interleavedQueue.add(leagueTasks.get(index));
                    itemsRemaining = true;
                }
            }
            index++;
        }
        return interleavedQueue;
    }


    /**
     * Plant die Spiele einer Liga.
     *
     * @param latestEnd Alle Spiele müssen bis dahin beendet sein, {@code null} für jeder gegen jeden.
     */
    private PlannedAgeGroupDTO generateScheduleForSingleLeague(League league, Tournament tournament, LocalDateTime latestEnd) {
        AgeGroup ageGroup = league.getAgeGroup();
        int breakTimeSeconds = tournament.getBreakTimeInSeconds();
        Duration gameDuration = Duration.ofSeconds(tournament.getPlayTimeInSeconds());
        Map<Pitch, LocalDateTime> pitchNextAvailableTimes = getNextAvailableTimePerPitch(
                ageGroup, earliestStart(ageGroup, tournament.getStartTime(), tournament), breakTimeSeconds);

        int maxGames = latestEnd == null
                ? Integer.MAX_VALUE
                : countGamesUntil(latestEnd, pitchNextAvailableTimes.values(), gameDuration, breakTimeSeconds);
        List<RoundRobinScheduler.GamePair> fixtures = FairFixtureSelector.select(league.getTeams(), maxGames);

        Map<UUID, Integer> gamesPerTeam = new HashMap<>();
        league.getTeams().forEach(team -> gamesPerTeam.put(team.getId(), 0));
        LocalDateTime firstStart = null;
        LocalDateTime lastEnd = null;

        int nextNumber = getNextGameNumber();
        for (RoundRobinScheduler.GamePair pairing : fixtures) {

            Pitch bestPitch = findBestAvailablePitch(pitchNextAvailableTimes);
            LocalDateTime startTime = pitchNextAvailableTimes.get(bestPitch);
            LocalDateTime endTime = startTime.plus(gameDuration);

            ScheduleItem gameItem = scheduledItemRepository.save(ScheduleItem.builder()
                    .ageGroup(ageGroup)
                    .itemType(ScheduledItemType.GAME)
                    .startTime(startTime)
                    .endTime(endTime)
                    .scheduledPitch(bestPitch)
                    .status(GameStatus.SCHEDULED)
                    .league(league)
                    .build());

            scheduledGameRepository.save(ScheduledGame.builder()
                    .teamA(pairing.teamA())
                    .teamB(pairing.teamB())
                    .gameNumber(nextNumber++)
                    .scheduleItem(gameItem)
                    .build());

            pitchNextAvailableTimes.put(bestPitch, endTime.plusSeconds(breakTimeSeconds));
            gamesPerTeam.merge(pairing.teamA().getId(), 1, Integer::sum);
            gamesPerTeam.merge(pairing.teamB().getId(), 1, Integer::sum);
            if (firstStart == null || startTime.isBefore(firstStart)) firstStart = startTime;
            if (lastEnd == null || endTime.isAfter(lastEnd)) lastEnd = endTime;
        }

        IntSummaryStatistics perTeam = gamesPerTeam.values().stream().mapToInt(Integer::intValue).summaryStatistics();
        return new PlannedAgeGroupDTO(ageGroup.getName(), fixtures.size(),
                gamesPerTeam.isEmpty() ? 0 : perTeam.getMin(), gamesPerTeam.isEmpty() ? 0 : perTeam.getMax(),
                firstStart, lastEnd);
    }

    private int countGamesUntil(LocalDateTime latestEnd, Collection<LocalDateTime> pitchStartTimes, Duration gameDuration, int breakTimeSeconds) {
        long slot = gameDuration.getSeconds() + breakTimeSeconds;
        long games = 0;
        for (LocalDateTime start : pitchStartTimes) {
            // Nach dem letzten Spiel ist keine Pause mehr nötig
            long available = Duration.between(start, latestEnd).getSeconds() + breakTimeSeconds;
            games += Math.max(0, available / slot);
        }
        return (int) games;
    }

    /**
     * Auswertung der einzelnen Games
     */
    public List<TeamStatsDTO> getTeamStatisticsForLeague(League league) {

        List<Team> teams = league.getTeams();
        List<ScheduledGame> finishedGames = scheduledGameRepository.findFinishedGamesByLeague(
                league.getId(),
                GameStatus.COMPLETED_AND_STATED
        );

        Map<Team, TeamStatsDTO> statsMap = new HashMap<>();

        // Initialisieren aller Teams der Liga in der Map
        for (Team team : teams) {
            statsMap.put(team, new TeamStatsDTO(team, 0, 0, 0, 0, 0));
        }

        // Iteration über abgeschlossene Spiele, um Statistiken zu aggregieren
        for (ScheduledGame game : finishedGames) {

            Team teamA = game.getTeamA();
            Team teamB = game.getTeamB();
            int scoreA = game.getTeamAScore();
            int scoreB = game.getTeamBScore();

            // Punktevergabe-Logik (z.B. 3 Punkte für Sieg, 1 für Unentschieden, 0 für Niederlage)
            int pointsA = (scoreA > scoreB) ? 3 : (scoreA == scoreB) ? 1 : 0;
            int pointsB = (scoreB > scoreA) ? 3 : (scoreB == scoreA) ? 1 : 0;

            // Aktualisiere Team A Stats
            statsMap.computeIfPresent(teamA, (t, oldStats) -> new TeamStatsDTO(
                    t,
                    oldStats.gamesPlayed() + 1,
                    oldStats.pointsScored() + pointsA,
                    oldStats.pointsAgainst() + pointsB,
                    oldStats.goalsScored() + scoreA,
                    oldStats.goalsAgainst() + scoreB
            ));

            // Aktualisiere Team B Stats
            statsMap.computeIfPresent(teamB, (t, oldStats) -> new TeamStatsDTO(
                    t,
                    oldStats.gamesPlayed() + 1,
                    oldStats.pointsScored() + pointsB,
                    oldStats.pointsAgainst() + pointsA,
                    oldStats.goalsScored() + scoreB,
                    oldStats.goalsAgainst() + scoreA
            ));
        }

        return new ArrayList<>(statsMap.values());
    }

    /**
     * Ranking der Teams nach Performance
     */
    @Transactional
    public List<Team> rankTeamsByPerformance(League league) {

        List<TeamStatsDTO> statsList = getTeamStatisticsForLeague(league);

        Comparator<TeamStatsDTO> rankingComparator = (t1, t2) -> {
            // Durchschnittspunkte
            double avgPoints1 = t1.gamesPlayed() > 0 ? (double) t1.pointsScored() / t1.gamesPlayed() : 0.0;
            double avgPoints2 = t2.gamesPlayed() > 0 ? (double) t2.pointsScored() / t2.gamesPlayed() : 0.0;
            int avgPointsComp = Double.compare(avgPoints2, avgPoints1);
            if (avgPointsComp != 0) return avgPointsComp;

            // Durchschnittliche Tordifferenz
            double avgDiff1 = t1.gamesPlayed() > 0 ? (double) (t1.goalsScored() - t1.goalsAgainst()) / t1.gamesPlayed() : 0.0;
            double avgDiff2 = t2.gamesPlayed() > 0 ? (double) (t2.goalsScored() - t2.goalsAgainst()) / t2.gamesPlayed() : 0.0;
            int avgGoalDiffComp = Double.compare(avgDiff2, avgDiff1);
            if (avgGoalDiffComp != 0) return avgGoalDiffComp;

            // Gesamtpunkte
            int pointsComp = Integer.compare(t2.pointsScored(), t1.pointsScored());
            if (pointsComp != 0) return pointsComp;

            // Tordifferenz
            int diff1 = t1.goalsScored() - t1.goalsAgainst();
            int diff2 = t2.goalsScored() - t2.goalsAgainst();
            int diffComp = Integer.compare(diff2, diff1);
            if (diffComp != 0) return diffComp;

            // Erzielte Tore
            int diffGoalsScored = Integer.compare(t2.goalsScored(), t1.goalsScored());
            if (diffGoalsScored != 0) return diffGoalsScored;

            // Wenn alles gleich ist, hash vergleichen (stabiler Sortieralgorithmus)
            return Integer.compare(t1.hashCode(), t2.hashCode());
        };

        statsList.sort(rankingComparator);
        return statsList.stream()
                .map(TeamStatsDTO::team)
                .collect(Collectors.toList());
    }


    private List<League> createEqualLeagues(AgeGroup ageGroup, int maxTeamsPerLeague, Tournament tournament, Round round, List<Team> teamsToDivide) {
        int totalTeams = teamsToDivide.size();
        int numberOfLeagues = (int) Math.ceil((double) totalTeams / maxTeamsPerLeague);

        List<League> leagues = new ArrayList<>();
        for (int i = 0; i < numberOfLeagues; i++) {
            League league = League.builder()
                    .name(String.format("Liga %d (%s)", (i + 1), ageGroup.getName()))
                    .tournament(tournament)
                    .ageGroup(ageGroup)
                    .round(round)
                    .teams(new ArrayList<>())
                    .build();
            // Speichern, damit die ID für die ScheduleItems vorhanden ist
            leagues.add(league);
        }

        int leagueIndex = 0;
        HashMap<League, Integer> numberOfTeamsPerLeague = new LinkedHashMap<>();
        for (Team team : teamsToDivide) {
            League currentLeague = leagues.get(leagueIndex);
            numberOfTeamsPerLeague.put(currentLeague, numberOfTeamsPerLeague.getOrDefault(currentLeague, 0) + 1);
            leagueIndex = (leagueIndex + 1) % leagues.size();
        }

        Queue<Team> teamsQueue = new LinkedList<>(teamsToDivide);
        for (League league : numberOfTeamsPerLeague.keySet()) {
            int i = numberOfTeamsPerLeague.get(league);
            for (int j = 0; j < i; j++) {
                Team poll = teamsQueue.poll();
                league.getTeams().add(poll);
            }
        }

        List<League> returnLeagues = leagueRepository.saveAll(numberOfTeamsPerLeague.keySet());
        round.setLeagues(returnLeagues);
        tournament.getRounds().add(round);
        return returnLeagues;
    }

    /**
     * Beendet die Qualifikation und plant die Hauptrunde. Läuft als eine Transaktion: Schlägt die
     * Planung fehl, bleibt der bisherige Spielplan vollständig erhalten.
     */
    @Transactional
    public void endQualification(int maxTeamsPerLeague, String roundName) {
        Map<UUID, Integer> maxTeams = ageGroupRepository.findAll().stream()
                .collect(Collectors.toMap(AgeGroup::getId, ageGroup -> maxTeamsPerLeague));
        startFinalStage(maxTeams, roundName, null);
    }

    /**
     * Wie {@link #endQualification(int, String)}, aber mit Ligagröße je Altersgruppe und neuen Spielzeiten.
     */
    @Transactional
    public void endQualificationDetailed(EndQualificationRoundDetailedDTO dto) {
        Tournament tournament = tournamentRepository.findAll().getFirst();
        tournament.setPlayTimeInSeconds(dto.playTimeInSeconds());
        tournament.setBreakTimeInSeconds(dto.breakTimeInSeconds());
        startFinalStage(dto.maxTeamsPerLeaguePerAgeGroup(), dto.roundName(), dto.startTime());
    }

    private void startFinalStage(Map<UUID, Integer> maxTeamsPerAgeGroup, String roundName, LocalDateTime startTime) {
        List<League> qualificationLeagues = leagueRepository.findAll();
        validateLeagueSizes(qualificationLeagues, maxTeamsPerAgeGroup);

        cancelCurrentGames();

        Tournament tournament = tournamentRepository.findAll().getFirst();
        LocalDateTime roundStart = startTime != null ? startTime : nextFreeSlot(tournament);
        Round finalPhase = roundRepository.save(Round.builder().name(roundName).orderIndex(2).roundType(RoundType.FINAL_STAGE).tournament(tournament).build());
        for (League league : qualificationLeagues) {
            if (league.getTeams().isEmpty()) continue;
            AgeGroup ageGroup = league.getAgeGroup();
            List<League> equalLeagues = createEqualLeagues(ageGroup, maxTeamsPerAgeGroup.get(ageGroup.getId()), tournament, finalPhase, rankTeamsByPerformance(league));
            generateScheduleForMultipleLeague(equalLeagues, tournament, roundStart);
        }
    }

    /** Zeitfenster nach dem letzten verbliebenen Spiel, damit alle Altersgruppen gemeinsam in die Hauptrunde starten. */
    private LocalDateTime nextFreeSlot(Tournament tournament) {
        return scheduledItemRepository.findAll().stream()
                .filter(item -> item.getItemType() == ScheduledItemType.GAME)
                .map(ScheduleItem::getEndTime)
                .max(Comparator.naturalOrder())
                .map(end -> end.plusSeconds(tournament.getBreakTimeInSeconds()))
                .orElse(tournament.getStartTime());
    }

    private void validateLeagueSizes(List<League> leagues, Map<UUID, Integer> maxTeamsPerAgeGroup) {
        for (League league : leagues) {
            if (league.getTeams().isEmpty()) continue;
            Integer maxTeams = maxTeamsPerAgeGroup.get(league.getAgeGroup().getId());
            if (maxTeams == null || maxTeams < 2) {
                throw new IllegalArgumentException("Für die Altersgruppe " + league.getAgeGroup().getName()
                        + " fehlt eine gültige Ligagröße (mindestens 2 Mannschaften).");
            }
        }
    }


    @Transactional
    public ScheduledGame insertEmergencyGame(EmergencyGameInsertationDTO dto) {
        Tournament tournament = tournamentRepository.findAll().getFirst();
        // 1. Validierung und Laden der Entitäten
        Team teamA = teamRepository.findById(dto.teamAId())
                .orElseThrow(() -> new IllegalArgumentException("Team A nicht gefunden: " + dto.teamAId()));
        Team teamB = teamRepository.findById(dto.teamBId())
                .orElseThrow(() -> new IllegalArgumentException("Team B nicht gefunden: " + dto.teamBId()));
        AgeGroup ageGroup = ageGroupRepository.findById(dto.ageGroupId())
                .orElseThrow(() -> new IllegalArgumentException("Altersgruppe nicht gefunden: " + dto.ageGroupId()));
        Pitch pitch = pitchRepository.findById(dto.pitchId())
                .orElseThrow(() -> new IllegalArgumentException("Spielfeld nicht gefunden: " + dto.pitchId()));
        League league = leagueRepository.findById(dto.leagueId()).orElseThrow(() -> new IllegalArgumentException("League nicht gefunden: " + dto.leagueId()));

        // 2. Spielzeit ermitteln
        Duration playTime = Duration.ofSeconds(tournament.getPlayTimeInSeconds());
        LocalDateTime endTime = dto.startTime().plus(playTime);

        // 3. Game Number ermitteln
        int nextGameNumber = getNextGameNumber();

        // 4. ScheduleItem erstellen (Header)
        ScheduleItem scheduleItem = ScheduleItem.builder()
                .startTime(dto.startTime())
                .endTime(endTime)
                .ageGroup(ageGroup)
                .scheduledPitch(pitch)
                .status(GameStatus.SCHEDULED)
                .itemType(ScheduledItemType.GAME)
                .league(league)
                .build();
        scheduleItem = scheduledItemRepository.save(scheduleItem);

        // 5. ScheduledGame erstellen (Detail)
        ScheduledGame scheduledGame = ScheduledGame.builder()
                .gameNumber(nextGameNumber)
                .teamA(teamA)
                .teamB(teamB)
                .teamAScore(0)
                .teamBScore(0)
                //.status(GameStatus.SCHEDULED)
                .scheduleItem(scheduleItem)
                .build();

        return scheduledGameRepository.save(scheduledGame);
    }


    private int getNextGameNumber() {
        return scheduledGameRepository.findMaxGameNumber().orElse(0) + 1;
    }

    /**
     * Startet die Qualifikation mit einer Liga je Altersgruppe.
     *
     * @return Zusammenfassung des Plans je Altersgruppe
     */
    @Transactional
    public List<PlannedAgeGroupDTO> startQualification(StartQualificationDTO options) {
        if (roundRepository.count() > 0) {
            throw new IllegalStateException("Es wurde bereits eine Runde gestartet.");
        }
        Tournament tournament = tournamentRepository.findAll().stream().findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Es wurde noch kein Turnier angelegt."));

        LocalDateTime latestEnd = options.endTime();
        if (latestEnd != null && options.reservedBreakMinutes() != null) {
            latestEnd = latestEnd.minusMinutes(options.reservedBreakMinutes());
        }

        Round round = roundRepository.save(Round.builder()
                .name("Qualifikation")
                .orderIndex(1)
                .roundType(RoundType.QUALIFICATION)
                .tournament(tournament)
                .build());

        List<PlannedAgeGroupDTO> plan = new ArrayList<>();
        for (AgeGroup ageGroup : ageGroupRepository.findAll()) {
            if (options.startTimePerAgeGroup() != null) {
                ageGroup.setStartTime(options.startTimePerAgeGroup().get(ageGroup.getId()));
            }

            List<Team> teamsInGroup = teamRepository.findByAgeGroup(ageGroup);
            League league = leagueRepository.save(League.builder()
                    .name("Liga: " + ageGroup.getName())
                    .tournament(tournament)
                    .ageGroup(ageGroup)
                    .round(round)
                    .teams(teamsInGroup)
                    .build());

            PlannedAgeGroupDTO planned = generateScheduleForSingleLeague(league, tournament, latestEnd);
            if (latestEnd != null && teamsInGroup.size() > 1 && planned.minGamesPerTeam() == 0) {
                throw new IllegalArgumentException("Bis zur Endzeit kann in der Altersgruppe " + ageGroup.getName()
                        + " nicht jede Mannschaft mindestens einmal spielen.");
            }
            plan.add(planned);
        }
        return plan;
    }

    @Transactional
    public void cancelCurrentGames() {
        List<ScheduleItem> gamesToCancel = scheduledItemRepository.findAll().stream().filter(item -> item.getItemType() == ScheduledItemType.GAME).filter(item -> item.getStatus() != GameStatus.COMPLETED_AND_STATED).toList();
        cancelGames(gamesToCancel);
    }

    /**
     * Löscht alle noch nicht gespielten Spiele und Pausen ab einem Zeitpunkt. Bereits gespielte Spiele
     * (mit oder ohne eingetragenes Ergebnis) bleiben erhalten.
     */
    @Transactional
    public void cancelGamesFromTime(LocalDateTime cancelTime) {
        List<ScheduleItem> items = scheduledItemRepository.findByStartTimeIsAfter(cancelTime.minusSeconds(1)).stream()
                .filter(item -> item.getStatus() == GameStatus.SCHEDULED)
                .toList();
        cancelGames(items);
    }

    @Transactional
    public void cancelGames(List<ScheduleItem> gamesToCancel) {
        scheduledBreakRepository.deleteAllByScheduleItemIn(gamesToCancel);
        scheduledGameRepository.deleteAllByScheduleItemIn(gamesToCancel);
        scheduledItemRepository.deleteAll(gamesToCancel);
    }

}