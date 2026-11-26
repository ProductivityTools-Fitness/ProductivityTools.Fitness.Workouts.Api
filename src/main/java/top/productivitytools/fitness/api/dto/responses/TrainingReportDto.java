package top.productivitytools.fitness.api.dto.responses;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

public record TrainingReportDto(
        int days,
        OffsetDateTime fromDate,
        OffsetDateTime toDate,
        SummaryDto summary,
        List<MuscleVolumeDto> muscleVolume,
        List<ExerciseProgressDto> exerciseProgress,
        List<WorkoutLogDto> recentWorkouts,
        String aiMarkdown) {

    public record SummaryDto(
            int totalWorkouts,
            double workoutsPerWeek,
            int totalCompletedSets,
            double totalVolumeKg,
            double averageDurationMinutes) {
    }

    public record MuscleVolumeDto(
            String muscle,
            String bodyCategory,
            int totalSets,
            double setsPerWeek,
            double totalVolumeKg,
            long daysSinceLastTrained) {
    }

    public record ExerciseProgressDto(
            Long exerciseId,
            String name,
            String targetMuscle,
            String equipmentCategory,
            String trackingType,
            int sessions,
            Double bestWeightKg,
            Integer bestReps,
            Double bestEstimated1RmKg,
            Double latestWeightKg,
            Integer latestReps,
            Double latestEstimated1RmKg,
            Integer bestDurationSeconds,
            Integer latestDurationSeconds,
            String trend,
            OffsetDateTime lastTrainedAt) {
    }

    public record WorkoutLogDto(
            Long workoutId,
            Integer workoutNumber,
            String title,
            OffsetDateTime startTime,
            Integer durationMinutes,
            String status,
            String notes,
            List<WorkoutExerciseLogDto> exercises) {
    }

    public record WorkoutExerciseLogDto(
            String exerciseName,
            String targetMuscle,
            String equipmentCategory,
            String trackingType,
            String notes,
            List<SetLogDto> sets) {
    }

    public record SetLogDto(
            Integer setNumber,
            BigDecimal weightKg,
            Integer reps,
            Integer durationSeconds,
            BigDecimal distanceMeters,
            Boolean isCompleted) {
    }
}
