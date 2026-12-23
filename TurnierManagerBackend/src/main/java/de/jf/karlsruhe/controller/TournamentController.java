package de.jf.karlsruhe.controller;

import de.jf.karlsruhe.model.base.Round;
import de.jf.karlsruhe.model.dto.EndQualificationRoundDTO;
import de.jf.karlsruhe.model.dto.EndQualificationRoundDetailedDTO;
import de.jf.karlsruhe.model.dto.PlannedAgeGroupDTO;
import de.jf.karlsruhe.model.dto.StartQualificationDTO;
import de.jf.karlsruhe.model.dto.TournamentCreationDTO;
import de.jf.karlsruhe.model.enums.RoundType;
import de.jf.karlsruhe.service.GamePlanGeneratorService;
import de.jf.karlsruhe.service.TournamentManagementService;
import lombok.AllArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@CrossOrigin(origins = "*")
@RestController
@RequestMapping("/turnier")
@AllArgsConstructor
public class TournamentController {

    private final GamePlanGeneratorService gamePlanGeneratorService;
    private final TournamentManagementService tournamentManagementService;

    @PostMapping("/create")
    private void createTournament(@RequestBody TournamentCreationDTO tournamentCreationDTO) {
        tournamentManagementService.createTournament(tournamentCreationDTO);
    }

    @PostMapping("/start-qualification")
    private List<PlannedAgeGroupDTO> startQualification(@RequestBody(required = false) StartQualificationDTO options) {
        return gamePlanGeneratorService.startQualification(
                options != null ? options : StartQualificationDTO.fullRoundRobin());
    }


    @PostMapping("/end-qualification")
    private void endQualificationRound(@RequestBody EndQualificationRoundDTO endQualificationRoundDTO) {
        Round activeRound = tournamentManagementService.getActiveRound();
        if(activeRound.getRoundType() != RoundType.QUALIFICATION ) return;
        gamePlanGeneratorService.endQualification(endQualificationRoundDTO.maxTeamsPerLeague(), endQualificationRoundDTO.roundName());
    }

    @PostMapping("/end-qualification-detailed")
    private void endQualificationRoundDetailed(@RequestBody EndQualificationRoundDetailedDTO endQualificationRoundDetailedDTO) {
        Round activeRound = tournamentManagementService.getActiveRound();
        if(activeRound.getRoundType() != RoundType.QUALIFICATION ) return;
        gamePlanGeneratorService.endQualificationDetailed(endQualificationRoundDetailedDTO);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<String> handleInvalidInput(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(e.getMessage());
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<String> handleConflict(IllegalStateException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(e.getMessage());
    }
}