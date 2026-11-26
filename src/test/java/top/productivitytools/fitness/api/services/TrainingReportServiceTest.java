package top.productivitytools.fitness.api.services;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import top.productivitytools.fitness.api.dto.responses.TrainingReportDto;
import top.productivitytools.fitness.api.entities.Exercise;
import top.productivitytools.fitness.api.entities.FitnessUser;
import top.productivitytools.fitness.api.entities.TrackingType;
import top.productivitytools.fitness.api.entities.Workout;
import top.productivitytools.fitness.api.entities.WorkoutExercise;
import top.productivitytools.fitness.api.entities.WorkoutSet;
import top.productivitytools.fitness.api.repositories.WorkoutRepository;
import top.productivitytools.fitness.api.security.UserContext;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TrainingReportServiceTest {

    @Mock
    private WorkoutRepository workoutRepository;

    @InjectMocks
    private TrainingReportService service;

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void buildReport_CalculatesVolumeProgressTrendAndMarkdown() {
        FitnessUser user = new FitnessUser();
        user.setId(1L);
        user.setEmail("pwujczyk@gmail.com");
        UserContext.setCurrentUser(user);

        Exercise bench = new Exercise();
        bench.setId(10L);
        bench.setName("bench press");
        bench.setBodyCategory("chest");
        bench.setTargetMuscle("pectorals");
        bench.setEquipmentCategory("barbell");
        bench.setTrackingType(TrackingType.WEIGHT_REPS);

        OffsetDateTime olderTime = OffsetDateTime.of(2026, 11, 1, 10, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime newerTime = OffsetDateTime.of(2026, 11, 15, 10, 0, 0, 0, ZoneOffset.UTC);

        Workout older = workout(1L, 1, "Push A", olderTime, 3600, bench, new BigDecimal("80"), 8);
        Workout newer = workout(2L, 2, "Push B", newerTime, 4200, bench, new BigDecimal("90"), 8);

        when(workoutRepository.findByUserIdAndStartTimeGreaterThanEqualOrderByStartTimeDesc(eq(1L), any()))
                .thenReturn(List.of(newer, older));

        TrainingReportDto report = service.buildReport(30);

        assertEquals(2, report.summary().totalWorkouts());
        assertEquals(4, report.summary().totalCompletedSets());
        assertEquals(2720.0, report.summary().totalVolumeKg());
        assertEquals(65.0, report.summary().averageDurationMinutes());

        assertEquals(1, report.muscleVolume().size());
        assertEquals("pectorals", report.muscleVolume().get(0).muscle());
        assertEquals(4, report.muscleVolume().get(0).totalSets());

        assertEquals(1, report.exerciseProgress().size());
        TrainingReportDto.ExerciseProgressDto prog = report.exerciseProgress().get(0);
        assertEquals("bench press", prog.name());
        assertEquals(2, prog.sessions());
        assertEquals(90.0, prog.bestWeightKg());
        assertEquals(114.0, prog.bestEstimated1RmKg());
        assertEquals("PROGRESSING", prog.trend());

        assertTrue(report.aiMarkdown().contains("# Raport treningowy"));
        assertTrue(report.aiMarkdown().contains("bench press"));
        assertTrue(report.aiMarkdown().contains("90kg×8"));
    }

    private static Workout workout(
            Long id, int number, String title, OffsetDateTime startTime, int durationSec,
            Exercise ex, BigDecimal weight, int reps) {
        Workout w = new Workout();
        w.setId(id);
        w.setWorkoutNumber(number);
        w.setTitle(title);
        w.setStartTime(startTime);
        w.setDurationSeconds(durationSec);
        w.setStatus("COMPLETED");

        WorkoutExercise we = new WorkoutExercise();
        we.setWorkout(w);
        we.setExercise(ex);
        we.setOrderIndex(1);

        for (int i = 1; i <= 2; i++) {
            WorkoutSet s = new WorkoutSet();
            s.setWorkoutExercise(we);
            s.setSetNumber(i);
            s.setWeightKg(weight);
            s.setReps(reps);
            s.setIsCompleted(true);
            we.getSets().add(s);
        }
        w.setExercises(List.of(we));
        return w;
    }
}
