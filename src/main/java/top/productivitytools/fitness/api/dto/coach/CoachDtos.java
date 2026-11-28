package top.productivitytools.fitness.api.dto.coach;

import java.math.BigDecimal;
import java.util.List;

public final class CoachDtos {
    private CoachDtos() {}

    public record CoachProfileDto(
            String goal,
            String weeklySchedule,
            String equipmentNotes,
            String injuriesNotes,
            Integer preferredDurationMinutes,
            String customInstructions
    ) {}

    public record PlanWorkoutRequest(
            String prompt,
            Integer durationMinutes,
            Integer lookbackDays
    ) {}

    public record PlannedSetDto(
            BigDecimal weightKg,
            Integer reps,
            Integer durationSeconds
    ) {}

    public record PlannedExerciseDto(
            Long exerciseId,
            String exerciseName,
            String targetMuscle,
            String equipmentCategory,
            String notes,
            Integer restTimerSeconds,
            List<PlannedSetDto> sets
    ) {}

    public record PlannedWorkoutDto(
            String title,
            String coachSummary,
            String workoutNotes,
            List<PlannedExerciseDto> exercises
    ) {}

    public record ChatMessageDto(
            String role,
            String content
    ) {}

    public record CoachChatRequest(
            String message,
            List<ChatMessageDto> history,
            Integer lookbackDays
    ) {}

    public record CoachChatResponse(
            String reply,
            String model
    ) {}

    public record CoachStatusDto(
            boolean configured,
            String model
    ) {}
}
