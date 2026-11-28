package top.productivitytools.fitness.api.controllers;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import top.productivitytools.fitness.api.dto.coach.CoachDtos.CoachChatRequest;
import top.productivitytools.fitness.api.dto.coach.CoachDtos.CoachChatResponse;
import top.productivitytools.fitness.api.dto.coach.CoachDtos.CoachProfileDto;
import top.productivitytools.fitness.api.dto.coach.CoachDtos.CoachStatusDto;
import top.productivitytools.fitness.api.dto.coach.CoachDtos.PlanWorkoutRequest;
import top.productivitytools.fitness.api.dto.coach.CoachDtos.PlannedWorkoutDto;
import top.productivitytools.fitness.api.entities.Workout;
import top.productivitytools.fitness.api.services.CoachService;

import java.util.Map;

@RestController
@RequestMapping({"/api/coach", "/coach"})
@RequiredArgsConstructor
public class CoachController {

    private final CoachService coachService;

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> handleStatusException(ResponseStatusException ex) {
        String reason = ex.getReason() != null ? ex.getReason() : ex.getMessage();
        return ResponseEntity.status(ex.getStatusCode()).body(Map.of(
                "status", ex.getStatusCode().value(),
                "error", ex.getStatusCode().toString(),
                "message", reason != null ? reason : "Unexpected error"
        ));
    }

    @GetMapping("/status")
    public CoachStatusDto getStatus() {
        return coachService.getStatus();
    }

    @GetMapping("/profile")
    public CoachProfileDto getProfile() {
        return coachService.getProfile();
    }

    @PutMapping("/profile")
    public CoachProfileDto saveProfile(@RequestBody CoachProfileDto profile) {
        return coachService.saveProfile(profile);
    }

    @PostMapping("/plan-workout")
    public PlannedWorkoutDto planWorkout(@RequestBody(required = false) PlanWorkoutRequest request) {
        return coachService.planWorkout(request);
    }

    @PostMapping("/apply-plan")
    public Workout applyPlan(@RequestBody PlannedWorkoutDto plan) {
        return coachService.applyPlan(plan);
    }

    @PostMapping("/chat")
    public CoachChatResponse chat(@RequestBody CoachChatRequest request) {
        return coachService.chat(request);
    }
}
