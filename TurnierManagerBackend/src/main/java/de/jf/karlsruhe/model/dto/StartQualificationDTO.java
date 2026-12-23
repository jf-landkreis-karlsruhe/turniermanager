package de.jf.karlsruhe.model.dto;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

/**
 * Optionen für den Start der Qualifikation. Alle Angaben sind optional.
 *
 * @param endTime              Spätestes Ende der Qualifikation. Ohne Angabe spielt jeder gegen jeden.
 * @param reservedBreakMinutes Zeit, die bis zum Ende für später eingefügte Pausen frei bleibt.
 * @param startTimePerAgeGroup Abweichende Startzeit je Altersgruppe, ohne Eintrag gilt die Turnierstartzeit.
 */
public record StartQualificationDTO(
        LocalDateTime endTime,
        Integer reservedBreakMinutes,
        Map<UUID, LocalDateTime> startTimePerAgeGroup
) {
    public static StartQualificationDTO fullRoundRobin() {
        return new StartQualificationDTO(null, null, null);
    }
}
