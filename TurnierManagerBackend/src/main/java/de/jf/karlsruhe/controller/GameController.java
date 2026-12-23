package de.jf.karlsruhe.controller;

import de.jf.karlsruhe.model.base.ScheduledGame;
import de.jf.karlsruhe.model.dto.*;
import de.jf.karlsruhe.model.repos.AgeGroupRepository;
import de.jf.karlsruhe.service.GamePlanGeneratorService;
import de.jf.karlsruhe.service.GameScoreService;
import de.jf.karlsruhe.service.GameTimingService;
import de.jf.karlsruhe.service.ScheduleEditService;
import lombok.AllArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.NoSuchElementException;
import java.util.UUID;

@CrossOrigin(origins = "*")
@RestController
@RequestMapping("/games")
@AllArgsConstructor
public class GameController {

    private GamePlanGeneratorService gamePlanGeneratorService;
    private GameScoreService gameScoreService;
    private GameTimingService gameTimingService;
    private ScheduleEditService scheduleEditService;
    private final AgeGroupRepository ageGroupRepository;

    @PostMapping("/score")
    public ResponseEntity<ScheduledGame> updateScore(@RequestBody GameScoreUpdateDTO dto) {
        try {
            ScheduledGame updatedGame = gameScoreService.updateGameScore(dto);
            return ResponseEntity.ok(updatedGame);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.notFound().build();
        }
    }

    @PostMapping("/score-by-id")
    public ResponseEntity<ScheduledGame> updateScoreByUuid(@RequestBody GameScoreUUIDUpdateDTO dto) {
        try {
            ScheduledGame updatedGame = gameScoreService.updateGameScoreByUuid(
                    dto.gameId(),
                    dto.teamAScore(),
                    dto.teamBScore());
            return ResponseEntity.ok(updatedGame);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.notFound().build();
        }
    }

    @PostMapping("/emergency-game")
    public ResponseEntity<ScheduledGame> insertEmergencyGame(@RequestBody EmergencyGameInsertationDTO dto) {
        return new ResponseEntity<>(gamePlanGeneratorService.insertEmergencyGame(dto), HttpStatus.CREATED);
    }

    /** Markiert alle Spiele und Pausen eines Zeitfensters als laufend. */
    @PostMapping("/start-slot")
    public ResponseEntity<String> startSlot(@RequestBody TimingRefreshRequestDTO request) {
        gameTimingService.startSlot(request.plannedStartTime());
        return ResponseEntity.ok("Zeitfenster gestartet.");
    }

    /** Nimmt den Start eines Zeitfensters zurück. */
    @PostMapping("/reset-slot")
    public ResponseEntity<String> resetSlot(@RequestBody TimingRefreshRequestDTO request) {
        gameTimingService.resetSlot(request.plannedStartTime());
        return ResponseEntity.ok("Zeitfenster zurückgesetzt.");
    }

    /** Synchronisiert, damit ein doppelter Klick auf "Beenden" den Plan nicht zweimal verschiebt. */
    @PostMapping("/refresh-timings")
    public synchronized ResponseEntity<String> finishSlot(@RequestBody TimingRefreshRequestDTO request) {
        // Wir nutzen die aktuelle Zeit als Referenz für den Abschluss
        LocalDateTime now = LocalDateTime.now();
        gameTimingService.finishAllItemsAtTime(request.plannedStartTime(), now);
        return ResponseEntity.ok(String.format(
                "Slot %s wurde erfolgreich beendet. Folgetermine wurden basierend auf %s aktualisiert.",
                request.plannedStartTime().toLocalTime(),
                now.toLocalTime()
        ));
    }

    @PostMapping("/shift/local/after")
    public ResponseEntity<String> shiftAfter(@RequestBody AgeGroupShiftRequest request) {
        scheduleEditService.shift(request.threshold(), request.minutes(), requireAgeGroup(request.ageGroupId()));
        return ResponseEntity.ok("Plan der Altersgruppe verschoben.");
    }

    @PostMapping("/shift/local/before")
    public ResponseEntity<String> shiftBefore(@RequestBody AgeGroupShiftRequest request) {
        scheduleEditService.shiftBefore(request.threshold(), request.minutes(), requireAgeGroup(request.ageGroupId()));
        return ResponseEntity.ok("Plan der Altersgruppe verschoben.");
    }

    // --- GLOBAL ---

    @PostMapping("/shift/global/after")
    public ResponseEntity<String> shiftGlobalAfter(@RequestBody GlobalShiftRequest request) {
        scheduleEditService.shift(request.threshold(), request.minutes(), null);
        return ResponseEntity.ok("Globaler Plan nach " + request.threshold() + " verschoben.");
    }

    @PostMapping("/shift/global/before")
    public ResponseEntity<String> shiftGlobalBefore(@RequestBody GlobalShiftRequest request) {
        scheduleEditService.shiftBefore(request.threshold(), request.minutes(), null);
        return ResponseEntity.ok("Globaler Plan vor " + request.threshold() + " verschoben.");
    }

    // --- TAUSCH ---

    @PostMapping("/swap")
    public ResponseEntity<String> swapTimes(@RequestBody SwapRequest request) {
        scheduleEditService.swap(request.idA(), request.idB());
        return ResponseEntity.ok("Zeiten zwischen den Items getauscht.");
    }

    @PostMapping("/cancel-all-after-time")
    public ResponseEntity<String> cancelGames(@RequestBody LocalDateTime cancelTime) {
        try {
            gamePlanGeneratorService.cancelGamesFromTime(cancelTime);
            return ResponseEntity.ok("Spiele ab " + cancelTime + " wurden erfolgreich storniert.");
        } catch (Exception e) {
            return ResponseEntity.internalServerError()
                    .body("Fehler beim Stornieren der Spiele: " + e.getMessage());
        }
    }

    /** Ohne diese Prüfung würde eine fehlende Altersgruppe den Plan aller Gruppen verschieben. */
    private UUID requireAgeGroup(UUID ageGroupId) {
        if (ageGroupId == null || !ageGroupRepository.existsById(ageGroupId)) {
            throw new IllegalArgumentException("Altersgruppe nicht gefunden");
        }
        return ageGroupId;
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<String> handleInvalidInput(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(e.getMessage());
    }

    @ExceptionHandler(NoSuchElementException.class)
    public ResponseEntity<String> handleMissing(NoSuchElementException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(e.getMessage());
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<String> handleConflict(IllegalStateException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(e.getMessage());
    }
}
