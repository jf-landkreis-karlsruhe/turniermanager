package de.jf.karlsruhe.model.dto;

import java.time.LocalDateTime;
import java.util.UUID;

public record ScheduleMoveRequest(LocalDateTime startTime, UUID pitchId) {}
