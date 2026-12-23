package de.jf.karlsruhe.model.dto;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * @param minutes    Verschiebung, negativ für früher
 * @param ageGroupId Nur diese Altersgruppe verschieben, {@code null} für alle
 */
public record ScheduleShiftRequest(LocalDateTime from, long minutes, UUID ageGroupId) {}
