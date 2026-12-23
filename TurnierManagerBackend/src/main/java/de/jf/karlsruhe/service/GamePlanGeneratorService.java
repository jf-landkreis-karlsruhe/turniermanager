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
import de.jf.karlsruhe.util.RoundRobinScheduler.GamePair;
import de.jf.karlsruhe.util.SlotPlanner;
import de.jf.karlsruhe.util.SlotPlanner.PlannedGame;
import de.jf.karlsruhe.util.TeamRanking;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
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
    private final ScheduleConflictChecker conflictChecker;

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

    private SlotPlanner createSlotPlanner(AgeGroup ageGroup, LocalDateTime roundStart, Tournament tournament) {
        return new SlotPlanner(
                earliestStart(ageGroup, roundStart, tournament),
                Duration.ofSeconds(tournament.getPlayTimeInSeconds()),
                Duration.ofSeconds(tournament.getBreakTimeInSeconds()),
                pitchRepository.findByAgeGroup(ageGroup),
                scheduledItemRepository.findAll());
    }

    /** Plant die Ligen einer Altersgruppe gemeinsam, abwechselnd ein Spiel je Liga. */
    private void generateScheduleForLeagues(List<League> leagues, Tournament tournament, LocalDateTime roundStart) {
        Map<UUID, League> leagueByTeam = new HashMap<>();
        leagues.forEach(league -> league.getTeams().forEach(team -> leagueByTeam.put(team.getId(), league)));

        List<GamePair> pairs = interleave(leagues.stream()
                .map(league -> RoundRobinScheduler.generateSortedFixtures(league.getTeams())).toList());
        save(createSlotPlanner(leagues.getFirst().getAgeGroup(), roundStart, tournament).plan(pairs), leagueByTeam);
    }

    private static List<GamePair> interleave(List<List<GamePair>> pairsPerLeague) {
        List<GamePair> interleaved = new ArrayList<>();
        int longest = pairsPerLeague.stream().mapToInt(List::size).max().orElse(0);
        for (int i = 0; i < longest; i++) {
            for (List<GamePair> pairs : pairsPerLeague) {
                if (i < pairs.size()) interleaved.add(pairs.get(i));
            }
        }
        return interleaved;
    }

    private void save(List<PlannedGame> plan, Map<UUID, League> leagueByTeam) {
        int nextNumber = getNextGameNumber();
        for (PlannedGame planned : plan) {
            League league = leagueByTeam.get(planned.pair().teamA().getId());
            ScheduleItem item = scheduledItemRepository.save(ScheduleItem.builder()
                    .ageGroup(league.getAgeGroup())
                    .itemType(ScheduledItemType.GAME)
                    .startTime(planned.start())
                    .endTime(planned.end())
                    .scheduledPitch(planned.pitch())
                    .status(GameStatus.SCHEDULED)
                    .league(league)
                    .build());
            scheduledGameRepository.save(ScheduledGame.builder()
                    .teamA(planned.pair().teamA())
                    .teamB(planned.pair().teamB())
                    .gameNumber(nextNumber++)
                    .scheduleItem(item)
                    .build());
        }
    }

    /**
     * Plant die Spiele einer Liga.
     *
     * @param latestEnd Alle Spiele müssen bis dahin beendet sein, {@code null} für jeder gegen jeden.
     */
    private PlannedAgeGroupDTO generateScheduleForSingleLeague(League league, Tournament tournament, LocalDateTime latestEnd) {
        SlotPlanner planner = createSlotPlanner(league.getAgeGroup(), tournament.getStartTime(), tournament);
        List<PlannedGame> plan = latestEnd == null
                ? planner.plan(RoundRobinScheduler.generateSortedFixtures(league.getTeams()))
                : planUntil(latestEnd, planner, league.getTeams());

        Map<UUID, League> leagueByTeam = new HashMap<>();
        Map<UUID, Integer> gamesPerTeam = new HashMap<>();
        league.getTeams().forEach(team -> {
            leagueByTeam.put(team.getId(), league);
            gamesPerTeam.put(team.getId(), 0);
        });
        save(plan, leagueByTeam);
        for (PlannedGame planned : plan) {
            gamesPerTeam.merge(planned.pair().teamA().getId(), 1, Integer::sum);
            gamesPerTeam.merge(planned.pair().teamB().getId(), 1, Integer::sum);
        }

        IntSummaryStatistics perTeam = gamesPerTeam.values().stream().mapToInt(Integer::intValue).summaryStatistics();
        return new PlannedAgeGroupDTO(league.getAgeGroup().getName(), plan.size(),
                gamesPerTeam.isEmpty() ? 0 : perTeam.getMin(), gamesPerTeam.isEmpty() ? 0 : perTeam.getMax(),
                plan.stream().map(PlannedGame::start).min(Comparator.naturalOrder()).orElse(null),
                plan.stream().map(PlannedGame::end).max(Comparator.naturalOrder()).orElse(null));
    }

    /**
     * Größter fairer Plan, der bis zur Endzeit fertig ist. Weil keine Mannschaft gleichzeitig zweimal spielt,
     * können Felder frei bleiben und weniger Spiele möglich sein, als es freie Plätze gibt.
     */
    private static List<PlannedGame> planUntil(LocalDateTime latestEnd, SlotPlanner planner, List<Team> teams) {
        int limit = planner.countGamesUntil(latestEnd);
        while (limit > 0) {
            List<PlannedGame> plan = planner.plan(FairFixtureSelector.select(teams, limit));
            if (plan.stream().noneMatch(game -> game.end().isAfter(latestEnd))) {
                return plan;
            }
            limit = Math.min(limit, plan.size()) - 1;
        }
        return List.of();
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

        statsList.sort(TeamRanking.of(TeamStatsDTO::gamesPlayed, TeamStatsDTO::pointsScored,
                TeamStatsDTO::goalsScored, TeamStatsDTO::goalsAgainst, stats -> stats.team().getName()));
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
        if (scheduledItemRepository.findAll().stream().anyMatch(item -> item.getStatus() == GameStatus.IN_PROGRESS)) {
            throw new IllegalStateException("Es laufen noch Spiele. Bitte zuerst beenden oder zurücksetzen.");
        }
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
            generateScheduleForLeagues(equalLeagues, tournament, roundStart);
        }
    }

    /** Zeitfenster nach dem letzten verbliebenen Spiel, damit alle Altersgruppen gemeinsam in die Hauptrunde starten. */
    private LocalDateTime nextFreeSlot(Tournament tournament) {
        return scheduledItemRepository.findAll().stream()
                .filter(item -> item.getItemType() == ScheduledItemType.GAME)
                .map(ScheduleItem::getEndTime)
                .max(Comparator.naturalOrder())
                .map(end -> end.plusSeconds(tournament.getBreakTimeInSeconds()))
                .map(GamePlanGeneratorService::roundUpToMinute)
                .orElse(tournament.getStartTime());
    }

    /** Das tatsächliche Ende eines Spiels hat Sekunden, der Plan soll zu vollen Minuten beginnen. */
    private static LocalDateTime roundUpToMinute(LocalDateTime time) {
        LocalDateTime minute = time.truncatedTo(ChronoUnit.MINUTES);
        return minute.equals(time) ? time : minute.plusMinutes(1);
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

        scheduledGame = scheduledGameRepository.save(scheduledGame);
        conflictChecker.rejectStartInThePast(List.of(scheduleItem));
        conflictChecker.rejectConflicts(List.of(scheduleItem));
        return scheduledGame;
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