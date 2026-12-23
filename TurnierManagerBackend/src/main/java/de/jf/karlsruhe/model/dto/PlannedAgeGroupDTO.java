package de.jf.karlsruhe.model.dto;

import java.time.LocalDateTime;

/** Zusammenfassung des erzeugten Plans einer Altersgruppe. Zeiten sind leer, wenn keine Spiele geplant wurden. */
public record PlannedAgeGroupDTO(
        String ageGroup,
        int games,
        int minGamesPerTeam,
        int maxGamesPerTeam,
        LocalDateTime firstStart,
        LocalDateTime lastEnd
) {}
