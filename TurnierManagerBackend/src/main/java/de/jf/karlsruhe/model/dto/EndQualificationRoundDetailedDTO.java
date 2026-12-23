package de.jf.karlsruhe.model.dto;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.UUID;

public record EndQualificationRoundDetailedDTO(
        HashMap<UUID, Integer> maxTeamsPerLeaguePerAgeGroup,
        int playTimeInSeconds,
        int breakTimeInSeconds,
        String roundName,
        /** Frühester Beginn der neuen Runde, optional. */
        LocalDateTime startTime
) {}
