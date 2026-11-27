package top.productivitytools.fitness.api.services;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import top.productivitytools.fitness.api.dto.responses.TrainingReportDto;
import top.productivitytools.fitness.api.dto.responses.TrainingReportDto.ExerciseProgressDto;
import top.productivitytools.fitness.api.dto.responses.TrainingReportDto.MuscleVolumeDto;
import top.productivitytools.fitness.api.dto.responses.TrainingReportDto.SetLogDto;
import top.productivitytools.fitness.api.dto.responses.TrainingReportDto.SummaryDto;
import top.productivitytools.fitness.api.dto.responses.TrainingReportDto.WorkoutExerciseLogDto;
import top.productivitytools.fitness.api.dto.responses.TrainingReportDto.WorkoutLogDto;
import top.productivitytools.fitness.api.entities.Exercise;
import top.productivitytools.fitness.api.entities.FitnessUser;
import top.productivitytools.fitness.api.entities.TrackingType;
import top.productivitytools.fitness.api.entities.Workout;
import top.productivitytools.fitness.api.entities.WorkoutExercise;
import top.productivitytools.fitness.api.entities.WorkoutSet;
import top.productivitytools.fitness.api.repositories.WorkoutRepository;
import top.productivitytools.fitness.api.security.UserContext;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class TrainingReportService {

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private final WorkoutRepository workoutRepository;

    @Transactional(readOnly = true)
    public TrainingReportDto buildReport(int requestedDays) {
        FitnessUser user = UserContext.getCurrentUser();
        if (user == null || user.getId() == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User is not authenticated");
        }

        int days = Math.clamp(requestedDays, 7, 730);
        OffsetDateTime now = OffsetDateTime.now();
        OffsetDateTime fromDate = now.minusDays(days);

        List<Workout> workouts = workoutRepository
                .findByUserIdAndStartTimeGreaterThanEqualOrderByStartTimeDesc(user.getId(), fromDate);

        return computeReport(workouts, days, fromDate, now);
    }

    TrainingReportDto computeReport(List<Workout> workouts, int days, OffsetDateTime fromDate, OffsetDateTime now) {
        double weeks = Math.max(days / 7.0, 1.0);

        List<Workout> startedWorkouts = workouts.stream()
                .filter(w -> w.getStartTime() != null && !"PLANNED".equalsIgnoreCase(w.getStatus()))
                .toList();

        int totalWorkouts = startedWorkouts.size();
        int totalCompletedSets = 0;
        double totalVolumeKg = 0.0;
        long totalDurationSeconds = 0L;
        int workoutsWithDuration = 0;

        Map<String, MuscleAccumulator> muscleMap = new LinkedHashMap<>();
        Map<Long, ExerciseAccumulator> exerciseMap = new LinkedHashMap<>();
        List<WorkoutLogDto> recentWorkouts = new ArrayList<>();

        for (Workout workout : startedWorkouts) {
            int durationSec = resolveDurationSeconds(workout);
            if (durationSec > 0) {
                totalDurationSeconds += durationSec;
                workoutsWithDuration++;
            }

            List<WorkoutExerciseLogDto> exerciseLogs = new ArrayList<>();
            List<WorkoutExercise> workoutExercises = workout.getExercises() != null ? workout.getExercises() : List.of();

            for (WorkoutExercise we : workoutExercises) {
                Exercise ex = we.getExercise();
                if (ex == null) {
                    continue;
                }

                List<WorkoutSet> sets = we.getSets() != null ? we.getSets() : List.of();
                List<WorkoutSet> countedSets = selectCountedSets(sets);
                List<SetLogDto> setLogs = new ArrayList<>();

                double exerciseSessionVolume = 0.0;
                double sessionBest1Rm = 0.0;
                Double sessionBestWeight = null;
                Integer sessionBestReps = null;
                Integer sessionBestDuration = null;

                for (WorkoutSet s : sets) {
                    setLogs.add(new SetLogDto(
                            s.getSetNumber(),
                            s.getWeightKg(),
                            s.getReps(),
                            s.getDurationSeconds(),
                            s.getDistanceMeters(),
                            s.getIsCompleted()));
                }

                for (WorkoutSet s : countedSets) {
                    totalCompletedSets++;
                    double w = s.getWeightKg() != null ? s.getWeightKg().doubleValue() : 0.0;
                    int r = s.getReps() != null ? s.getReps() : 0;
                    double setVol = w * r;
                    totalVolumeKg += setVol;
                    exerciseSessionVolume += setVol;

                    if (w > 0 && r > 0) {
                        double e1rm = estimate1Rm(w, r);
                        if (e1rm > sessionBest1Rm) {
                            sessionBest1Rm = e1rm;
                            sessionBestWeight = w;
                            sessionBestReps = r;
                        }
                    } else if (r > 0 && sessionBestReps == null) {
                        sessionBestWeight = w;
                        sessionBestReps = r;
                    }

                    if (s.getDurationSeconds() != null && s.getDurationSeconds() > 0) {
                        if (sessionBestDuration == null || s.getDurationSeconds() > sessionBestDuration) {
                            sessionBestDuration = s.getDurationSeconds();
                        }
                    }
                }

                if (!countedSets.isEmpty()) {
                    String muscleKey = normalizeLabel(ex.getTargetMuscle(), "other");
                    String bodyCategory = normalizeLabel(ex.getBodyCategory(), "other");
                    MuscleAccumulator ma = muscleMap.computeIfAbsent(
                            muscleKey, k -> new MuscleAccumulator(muscleKey, bodyCategory));
                    ma.totalSets += countedSets.size();
                    ma.totalVolumeKg += exerciseSessionVolume;
                    if (ma.lastTrainedAt == null || workout.getStartTime().isAfter(ma.lastTrainedAt)) {
                        ma.lastTrainedAt = workout.getStartTime();
                    }

                    if (ex.getId() != null) {
                        ExerciseAccumulator ea = exerciseMap.computeIfAbsent(ex.getId(), id -> new ExerciseAccumulator(ex));
                        ea.sessions.add(new SessionPerformance(
                                workout.getStartTime(),
                                sessionBestWeight,
                                sessionBestReps,
                                sessionBest1Rm > 0 ? sessionBest1Rm : null,
                                sessionBestDuration));
                    }
                }

                exerciseLogs.add(new WorkoutExerciseLogDto(
                        ex.getName(),
                        ex.getTargetMuscle(),
                        ex.getEquipmentCategory(),
                        ex.getTrackingType() != null ? ex.getTrackingType().name() : TrackingType.WEIGHT_REPS.name(),
                        we.getNotes(),
                        setLogs));
            }

            recentWorkouts.add(new WorkoutLogDto(
                    workout.getId(),
                    workout.getWorkoutNumber(),
                    workout.getTitle(),
                    workout.getStartTime(),
                    durationSec > 0 ? Math.round(durationSec / 60.0f) : null,
                    workout.getStatus(),
                    workout.getNotes(),
                    exerciseLogs));
        }

        SummaryDto summary = new SummaryDto(
                totalWorkouts,
                round1(totalWorkouts / weeks),
                totalCompletedSets,
                round1(totalVolumeKg),
                workoutsWithDuration > 0 ? round1((totalDurationSeconds / 60.0) / workoutsWithDuration) : 0.0);

        List<MuscleVolumeDto> muscleVolume = muscleMap.values().stream()
                .map(ma -> new MuscleVolumeDto(
                        ma.muscle,
                        ma.bodyCategory,
                        ma.totalSets,
                        round1(ma.totalSets / weeks),
                        round1(ma.totalVolumeKg),
                        ma.lastTrainedAt != null ? Math.max(0L, Duration.between(ma.lastTrainedAt, now).toDays()) : days))
                .sorted(Comparator.comparingInt(MuscleVolumeDto::totalSets).reversed()
                        .thenComparing(MuscleVolumeDto::muscle))
                .toList();

        List<ExerciseProgressDto> exerciseProgress = exerciseMap.values().stream()
                .map(ExerciseAccumulator::toDto)
                .sorted(Comparator.comparingInt(ExerciseProgressDto::sessions).reversed()
                        .thenComparing(ExerciseProgressDto::name))
                .toList();

        String markdown = formatMarkdown(days, fromDate, now, summary, muscleVolume, exerciseProgress, recentWorkouts);

        return new TrainingReportDto(
                days,
                fromDate,
                now,
                summary,
                muscleVolume,
                exerciseProgress,
                recentWorkouts,
                markdown);
    }

    /**
     * Counts completed sets, or falls back to all non-empty sets when a workout predates
     * the completion checkbox (e.g. legacy imported workouts).
     */
    private static List<WorkoutSet> selectCountedSets(List<WorkoutSet> sets) {
        List<WorkoutSet> completed = sets.stream()
                .filter(s -> Boolean.TRUE.equals(s.getIsCompleted()))
                .toList();
        if (!completed.isEmpty()) {
            return completed;
        }
        return sets.stream()
                .filter(s -> (s.getReps() != null && s.getReps() > 0)
                        || (s.getDurationSeconds() != null && s.getDurationSeconds() > 0)
                        || (s.getDistanceMeters() != null && s.getDistanceMeters().compareTo(BigDecimal.ZERO) > 0))
                .toList();
    }

    private static int resolveDurationSeconds(Workout workout) {
        if (workout.getDurationSeconds() != null && workout.getDurationSeconds() > 0) {
            return workout.getDurationSeconds();
        }
        if (workout.getStartTime() != null && workout.getEndTime() != null) {
            long diff = Duration.between(workout.getStartTime(), workout.getEndTime()).getSeconds();
            if (diff > 0 && diff < 24 * 3600) {
                return (int) diff;
            }
        }
        return 0;
    }

    /** Epley estimated 1RM formula (capped at 15 reps to avoid distortion on high-rep sets). */
    static double estimate1Rm(double weightKg, int reps) {
        if (reps <= 1) {
            return weightKg;
        }
        int effectiveReps = Math.min(reps, 15);
        return weightKg * (1.0 + effectiveReps / 30.0);
    }

    private static String normalizeLabel(String value, String fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        return value.trim().toLowerCase(Locale.ROOT);
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    private static String formatMarkdown(
            int days,
            OffsetDateTime fromDate,
            OffsetDateTime toDate,
            SummaryDto summary,
            List<MuscleVolumeDto> muscleVolume,
            List<ExerciseProgressDto> exerciseProgress,
            List<WorkoutLogDto> recentWorkouts) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Raport treningowy (ostatnie ").append(days).append(" dni: ")
                .append(DATE_FMT.format(fromDate)).append(" – ").append(DATE_FMT.format(toDate)).append(")\n\n");

        sb.append("## Podsumowanie\n");
        sb.append("- Liczba treningów: **").append(summary.totalWorkouts()).append("** (")
                .append(summary.workoutsPerWeek()).append(" / tydzień)\n");
        sb.append("- Wykonane serie: **").append(summary.totalCompletedSets()).append("**\n");
        sb.append("- Łączna objętość: **").append(summary.totalVolumeKg()).append(" kg**\n");
        if (summary.averageDurationMinutes() > 0) {
            sb.append("- Średni czas treningu: **").append(summary.averageDurationMinutes()).append(" min**\n");
        }
        sb.append("\n");

        if (!muscleVolume.isEmpty()) {
            sb.append("## Objętość na partie mięśniowe\n");
            sb.append("| Mięsień | Partia | Serie (razem) | Serie / tydzień | Objętość (kg) | Dni od ostatniego treningu |\n");
            sb.append("|---|---|---:|---:|---:|---:|\n");
            for (MuscleVolumeDto m : muscleVolume) {
                sb.append("| ").append(m.muscle())
                        .append(" | ").append(m.bodyCategory())
                        .append(" | ").append(m.totalSets())
                        .append(" | ").append(m.setsPerWeek())
                        .append(" | ").append(m.totalVolumeKg())
                        .append(" | ").append(m.daysSinceLastTrained())
                        .append(" |\n");
            }
            sb.append("\n");
        }

        if (!exerciseProgress.isEmpty()) {
            sb.append("## Progresja ćwiczeń\n");
            sb.append("| Ćwiczenie | Mięsień | Sprzęt | Sesje | Najlepszy wynik | Najlepsze 1RM | Ostatni wynik | Trend |\n");
            sb.append("|---|---|---|---:|---|---:|---|---|\n");
            for (ExerciseProgressDto e : exerciseProgress) {
                String bestStr = formatBestResult(e.bestWeightKg(), e.bestReps(), e.bestDurationSeconds());
                String latestStr = formatBestResult(e.latestWeightKg(), e.latestReps(), e.latestDurationSeconds());
                String e1rmStr = e.bestEstimated1RmKg() != null ? e.bestEstimated1RmKg() + " kg" : "—";
                sb.append("| ").append(e.name())
                        .append(" | ").append(e.targetMuscle() != null ? e.targetMuscle() : "—")
                        .append(" | ").append(e.equipmentCategory() != null ? e.equipmentCategory() : "—")
                        .append(" | ").append(e.sessions())
                        .append(" | ").append(bestStr)
                        .append(" | ").append(e1rmStr)
                        .append(" | ").append(latestStr)
                        .append(" | ").append(e.trend())
                        .append(" |\n");
            }
            sb.append("\n");
        }

        if (!recentWorkouts.isEmpty()) {
            sb.append("## Szczegółowy dziennik treningów\n\n");
            for (WorkoutLogDto w : recentWorkouts) {
                sb.append("### ")
                        .append(w.startTime() != null ? DATE_FMT.format(w.startTime()) : "")
                        .append(" — ").append(w.title())
                        .append(w.workoutNumber() != null ? " (#" + w.workoutNumber() + ")" : "");
                if (w.durationMinutes() != null) {
                    sb.append(" [").append(w.durationMinutes()).append(" min]");
                }
                sb.append("\n");
                if (w.notes() != null && !w.notes().isBlank()) {
                    sb.append("_Notatka: ").append(w.notes().trim()).append("_\n");
                }
                for (WorkoutExerciseLogDto ex : w.exercises()) {
                    sb.append("- **").append(ex.exerciseName()).append("**");
                    if (ex.equipmentCategory() != null && !ex.equipmentCategory().isBlank()) {
                        sb.append(" (").append(ex.equipmentCategory()).append(")");
                    }
                    sb.append(": ");
                    List<String> formattedSets = new ArrayList<>();
                    for (SetLogDto s : ex.sets()) {
                        formattedSets.add(formatSet(s));
                    }
                    sb.append(String.join(", ", formattedSets));
                    if (ex.notes() != null && !ex.notes().isBlank()) {
                        sb.append(" — _").append(ex.notes().trim()).append("_");
                    }
                    sb.append("\n");
                }
                sb.append("\n");
            }
        }

        return sb.toString();
    }

    private static String formatBestResult(Double weightKg, Integer reps, Integer durationSec) {
        if (weightKg != null && weightKg > 0 && reps != null && reps > 0) {
            return stripZero(weightKg) + " kg × " + reps;
        }
        if (durationSec != null && durationSec > 0) {
            return durationSec + "s";
        }
        if (reps != null && reps > 0) {
            return reps + " reps";
        }
        return "—";
    }

    private static String formatSet(SetLogDto s) {
        if (s.durationSeconds() != null && s.durationSeconds() > 0) {
            if (s.distanceMeters() != null && s.distanceMeters().compareTo(BigDecimal.ZERO) > 0) {
                return s.distanceMeters().stripTrailingZeros().toPlainString() + "m / " + s.durationSeconds() + "s";
            }
            if (s.weightKg() != null && s.weightKg().compareTo(BigDecimal.ZERO) > 0) {
                return s.weightKg().stripTrailingZeros().toPlainString() + "kg × " + s.durationSeconds() + "s";
            }
            return s.durationSeconds() + "s";
        }
        String weight = s.weightKg() != null ? s.weightKg().stripTrailingZeros().toPlainString() : "0";
        int reps = s.reps() != null ? s.reps() : 0;
        return weight + "kg×" + reps;
    }

    private static String stripZero(double value) {
        return value == Math.floor(value) ? String.valueOf((long) value) : String.valueOf(round1(value));
    }

    private static final class MuscleAccumulator {
        final String muscle;
        final String bodyCategory;
        int totalSets;
        double totalVolumeKg;
        OffsetDateTime lastTrainedAt;

        MuscleAccumulator(String muscle, String bodyCategory) {
            this.muscle = muscle;
            this.bodyCategory = bodyCategory;
        }
    }

    private record SessionPerformance(
            OffsetDateTime startTime,
            Double bestWeightKg,
            Integer bestReps,
            Double best1RmKg,
            Integer bestDurationSeconds) {
    }

    private static final class ExerciseAccumulator {
        final Exercise exercise;
        final List<SessionPerformance> sessions = new ArrayList<>();

        ExerciseAccumulator(Exercise exercise) {
            this.exercise = exercise;
        }

        ExerciseProgressDto toDto() {
            // Sort oldest -> newest so first/last comparisons are deterministic.
            sessions.sort(Comparator.comparing(SessionPerformance::startTime));
            SessionPerformance latest = sessions.get(sessions.size() - 1);

            Double bestWeight = null;
            Integer bestReps = null;
            Double best1Rm = null;
            Integer bestDuration = null;

            for (SessionPerformance sp : sessions) {
                if (sp.best1RmKg() != null && (best1Rm == null || sp.best1RmKg() > best1Rm)) {
                    best1Rm = sp.best1RmKg();
                    bestWeight = sp.bestWeightKg();
                    bestReps = sp.bestReps();
                } else if (best1Rm == null && sp.bestReps() != null
                        && (bestReps == null || sp.bestReps() > bestReps)) {
                    bestReps = sp.bestReps();
                    bestWeight = sp.bestWeightKg();
                }
                if (sp.bestDurationSeconds() != null
                        && (bestDuration == null || sp.bestDurationSeconds() > bestDuration)) {
                    bestDuration = sp.bestDurationSeconds();
                }
            }

            String trend = computeTrend();

            return new ExerciseProgressDto(
                    exercise.getId(),
                    exercise.getName(),
                    exercise.getTargetMuscle(),
                    exercise.getEquipmentCategory(),
                    exercise.getTrackingType() != null ? exercise.getTrackingType().name() : TrackingType.WEIGHT_REPS.name(),
                    sessions.size(),
                    bestWeight != null ? round1(bestWeight) : null,
                    bestReps,
                    best1Rm != null ? round1(best1Rm) : null,
                    latest.bestWeightKg() != null ? round1(latest.bestWeightKg()) : null,
                    latest.bestReps(),
                    latest.best1RmKg() != null ? round1(latest.best1RmKg()) : null,
                    bestDuration,
                    latest.bestDurationSeconds(),
                    trend,
                    latest.startTime());
        }

        private String computeTrend() {
            List<Double> metrics = new ArrayList<>();
            for (SessionPerformance sp : sessions) {
                if (sp.best1RmKg() != null) {
                    metrics.add(sp.best1RmKg());
                } else if (sp.bestDurationSeconds() != null) {
                    metrics.add(sp.bestDurationSeconds().doubleValue());
                } else if (sp.bestReps() != null) {
                    metrics.add(sp.bestReps().doubleValue());
                }
            }
            if (metrics.size() < 2) {
                return "INSUFFICIENT_DATA";
            }
            int mid = metrics.size() / 2;
            double firstHalfAvg = metrics.subList(0, mid).stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
            double secondHalfAvg = metrics.subList(mid, metrics.size()).stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
            if (firstHalfAvg <= 0.0) {
                return "STABLE";
            }
            double deltaRatio = (secondHalfAvg - firstHalfAvg) / firstHalfAvg;
            if (deltaRatio >= 0.03) {
                return "PROGRESSING";
            }
            if (deltaRatio <= -0.03) {
                return "REGRESSING";
            }
            return "STABLE";
        }
    }
}
