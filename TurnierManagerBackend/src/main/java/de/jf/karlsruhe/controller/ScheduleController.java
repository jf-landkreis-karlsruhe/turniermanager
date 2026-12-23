package de.jf.karlsruhe.controller;

import de.jf.karlsruhe.model.dto.*;
import de.jf.karlsruhe.service.ScheduleEditService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.*;

@CrossOrigin(origins = "*")
@RestController
@RequestMapping("/schedule")
@RequiredArgsConstructor
public class ScheduleController {

    private final ScheduleEditService scheduleEditService;

    @GetMapping
    public List<ScheduleEntryDTO> getSchedule() {
        return scheduleEditService.getSchedule();
    }

    @DeleteMapping("/{id}")
    public void delete(@PathVariable UUID id) {
        scheduleEditService.delete(id);
    }

    @DeleteMapping
    public Map<String, Integer> deleteFrom(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam(required = false) UUID ageGroupId) {
        return Map.of("changed", scheduleEditService.deleteFrom(from, ageGroupId));
    }

    @PostMapping("/{id}/move")
    public void move(@PathVariable UUID id, @RequestBody ScheduleMoveRequest request) {
        scheduleEditService.move(id, request.startTime(), request.pitchId());
    }

    @PostMapping("/swap")
    public void swap(@RequestBody SwapRequest request) {
        scheduleEditService.swap(request.idA(), request.idB());
    }

    @PostMapping("/shift")
    public Map<String, Integer> shift(@RequestBody ScheduleShiftRequest request) {
        return Map.of("changed", scheduleEditService.shift(request.from(), request.minutes(), request.ageGroupId()));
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
