package de.jf.karlsruhe.service;

import de.jf.karlsruhe.model.base.*;
import de.jf.karlsruhe.model.dto.*;
import de.jf.karlsruhe.model.enums.GameStatus;
import de.jf.karlsruhe.model.enums.ScheduledItemType;
import de.jf.karlsruhe.model.repos.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ExportService {

    private final TournamentRepository tournamentRepository;
    private final AgeGroupRepository ageGroupRepository;
    private final ScheduledGameRepository scheduledGameRepository;
    private final ScheduledItemRepository scheduledItemRepository;
    private final ScheduledBreakRepository scheduledBreakRepository;
    private final RoundRepository roundRepository;
    private final RoundStatsService roundStatsService;

    private static final ZoneId ZONE = ZoneId.of("Europe/Berlin");
    private static final DateTimeFormatter ISO_FORMATTER = DateTimeFormatter.ISO_OFFSET_DATE_TIME;
    private static final Pattern PITCH_PREFIX = Pattern.compile("^(?:Spielfeld|Feld|Platz)\\s+", Pattern.CASE_INSENSITIVE);

    @Transactional(readOnly = true)
    public ExportTournamentDTO exportTournament() {
        List<Tournament> tournaments = tournamentRepository.findAll();
        if (tournaments.isEmpty()) {
            return null;
        }

        Tournament tournament = tournaments.getFirst();
        List<AgeGroup> ageGroups = ageGroupRepository.findAll();

        List<ExportAgeGroupRefDTO> ageGroupRefs = ageGroups.stream()
                .map(ag -> new ExportAgeGroupRefDTO(
                        toSlug(ag.getName()),
                        ag.getName(),
                        "data/" + toSlug(ag.getName()) + ".json"
                ))
                .toList();

        return new ExportTournamentDTO(
                tournament.getName(),
                formatNow(),
                ageGroupRefs
        );
    }

    @Transactional(readOnly = true)
    public ExportAgeGroupDTO exportAgeGroup(String slug) {
        AgeGroup ageGroup = ageGroupRepository.findAll().stream()
                .filter(ag -> toSlug(ag.getName()).equals(slug))
                .findFirst()
                .orElse(null);

        if (ageGroup == null) {
            return null;
        }

        // Alle ScheduleItems fuer diese Altersgruppe
        List<ScheduleItem> items = scheduledItemRepository.findByAgeGroupOrderByStartTimeAsc(ageGroup);

        if (items.isEmpty()) {
            return new ExportAgeGroupDTO(ageGroup.getName(), formatNow(), List.of(), List.of(), List.of());
        }

        // Spiel-Items filtern
        List<ScheduleItem> gameItems = items.stream()
                .filter(si -> si.getItemType() == ScheduledItemType.GAME)
                .toList();

        // ScheduledGames fuer die Spiel-Items laden
        List<ScheduledGame> games = scheduledGameRepository.findByScheduleItemIn(gameItems);

        // Nach Startzeit sortieren
        games.sort(Comparator.comparing(g -> g.getScheduleItem().getStartTime()));

        List<ExportMatchDTO> matches = games.stream()
                .map(this::mapGameToMatch)
                .toList();

        // Pausen erkennen (Break-Items)
        List<ScheduleItem> breakItems = items.stream()
                .filter(si -> si.getItemType() == ScheduledItemType.BREAK)
                .toList();

        List<ExportPauseDTO> pauses = mapBreaks(breakItems);

        return new ExportAgeGroupDTO(ageGroup.getName(), formatNow(), matches, pauses, mapTables(ageGroup));
    }

    // ---- Interne Hilfsmethoden ----

    private ExportMatchDTO mapGameToMatch(ScheduledGame game) {
        ScheduleItem item = game.getScheduleItem();
        String status = deriveStatus(item);
        // Nur eingetragene Ergebnisse ausgeben, sonst erscheint ein beendetes Spiel als 0:0
        boolean hasResult = item.getStatus() == GameStatus.COMPLETED_AND_STATED;
        Integer scoreA = hasResult ? game.getTeamAScore() : null;
        Integer scoreB = hasResult ? game.getTeamBScore() : null;

        return new ExportMatchDTO(
                game.getGameNumber(),
                formatLocalDateTime(item.getStartTime()),
                pitchToField(item.getScheduledPitch()),
                game.getTeamA() != null ? game.getTeamA().getName() : "???",
                game.getTeamB() != null ? game.getTeamB().getName() : "???",
                status,
                scoreA,
                scoreB
        );
    }

    private List<ExportTableDTO> mapTables(AgeGroup ageGroup) {
        // Pausen können schon vor der ersten Runde angelegt sein
        if (roundRepository.count() == 0) return List.of();
        return roundStatsService.getStatsByAgeGroup(ageGroup.getId()).leagueTables().stream()
                .map(table -> new ExportTableDTO(table.leagueName(), mapTableRows(table.teams())))
                .toList();
    }

    private List<ExportTableDTO.Row> mapTableRows(List<TeamScoreStatsDTO> teams) {
        List<ExportTableDTO.Row> rows = new ArrayList<>();
        for (TeamScoreStatsDTO team : teams) {
            rows.add(new ExportTableDTO.Row(
                    rows.size() + 1,
                    team.teamName(),
                    team.victories() + team.draws() + team.defeats(),
                    team.victories(),
                    team.draws(),
                    team.defeats(),
                    team.ownScoredGoals(),
                    team.enemyScoredGoals(),
                    team.totalPoints()
            ));
        }
        return rows;
    }

    /** Macht aus dem Namen einer Altersgruppe einen Dateinamen, der in URLs und per FTP funktioniert. */
    static String toSlug(String name) {
        String ascii = name.toLowerCase(Locale.GERMAN)
                .replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss");
        return Normalizer.normalize(ascii, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-|-$", "");
    }

    private String deriveStatus(ScheduleItem item) {
        GameStatus gs = item.getStatus();
        if (gs == null) {
            return "scheduled";
        }
        return switch (gs) {
            case COMPLETED, COMPLETED_AND_STATED -> "completed";
            case IN_PROGRESS -> "live";
            case CANCELED -> "canceled";
            default -> "scheduled";
        };
    }

    private List<ExportPauseDTO> mapBreaks(List<ScheduleItem> breakItems) {
        List<ExportPauseDTO> pauses = new ArrayList<>();
        long pauseId = 1;

        for (ScheduleItem item : breakItems) {
            // Pausen-Nachricht aus ScheduledBreak laden
            String message = scheduledBreakRepository.findByScheduleItem(item)
                    .map(ScheduledBreak::getMessage)
                    .orElse("Pause");

            pauses.add(new ExportPauseDTO(
                    pauseId++,
                    formatLocalDateTime(item.getStartTime()),
                    formatLocalDateTime(item.getEndTime()),
                    pitchToField(item.getScheduledPitch()),
                    message
            ));
        }

        pauses.sort(Comparator.comparing(ExportPauseDTO::getStartTime));
        return pauses;
    }

    /** Der Live-Ticker schreibt selbst "Feld" davor, deshalb wird nur der Rest des Namens ausgegeben. */
    static Object pitchToField(Pitch pitch) {
        if (pitch == null) return null;
        String field = PITCH_PREFIX.matcher(pitch.getName().trim()).replaceFirst("");
        return field.matches("\\d{1,9}") ? Integer.valueOf(field) : field;
    }

    private String formatLocalDateTime(LocalDateTime ldt) {
        if (ldt == null) return null;
        return ldt.atZone(ZONE).format(ISO_FORMATTER);
    }

    private String formatNow() {
        return OffsetDateTime.now(ZONE).format(ISO_FORMATTER);
    }
}
