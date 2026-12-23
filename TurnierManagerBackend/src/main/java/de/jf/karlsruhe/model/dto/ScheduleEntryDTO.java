package de.jf.karlsruhe.model.dto;

import de.jf.karlsruhe.model.enums.GameStatus;
import de.jf.karlsruhe.model.enums.ScheduledItemType;

import java.time.LocalDateTime;
import java.util.UUID;

/** Ein Spiel oder eine Pause im Spielplan. Mannschaften und Spielnummer fehlen bei Pausen, der Text bei Spielen. */
public record ScheduleEntryDTO(
        UUID id,
        ScheduledItemType type,
        GameStatus status,
        LocalDateTime startTime,
        LocalDateTime endTime,
        UUID pitchId,
        String pitch,
        UUID ageGroupId,
        String ageGroup,
        Integer gameNumber,
        String teamA,
        String teamB,
        String message
) {}
