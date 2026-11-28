package top.productivitytools.fitness.api.services;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;
import top.productivitytools.fitness.api.dto.coach.CoachDtos.*;
import top.productivitytools.fitness.api.dto.responses.TrainingReportDto;
import top.productivitytools.fitness.api.entities.CoachProfile;
import top.productivitytools.fitness.api.entities.Exercise;
import top.productivitytools.fitness.api.entities.FitnessUser;
import top.productivitytools.fitness.api.entities.Workout;
import top.productivitytools.fitness.api.repositories.CoachProfileRepository;
import top.productivitytools.fitness.api.repositories.ExerciseRepository;
import top.productivitytools.fitness.api.repositories.WorkoutRepository;
import top.productivitytools.fitness.api.security.UserContext;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CoachServiceTest {

    @Mock
    private CoachProfileRepository coachProfileRepository;
    @Mock
    private ExerciseRepository exerciseRepository;
    @Mock
    private WorkoutRepository workoutRepository;
    @Mock
    private WorkoutService workoutService;
    @Mock
    private TrainingReportService trainingReportService;
    @Mock
    private GeminiClient geminiClient;

    private CoachService coachService;
    private FitnessUser user;

    @BeforeEach
    void setUp() {
        coachService = new CoachService(
                coachProfileRepository,
                exerciseRepository,
                workoutRepository,
                workoutService,
                trainingReportService,
                geminiClient,
                new ObjectMapper()
        );

        user = new FitnessUser();
        user.setId(1L);
        user.setEmail("pwujczyk@gmail.com");
        user.setDefaultRestTimerSeconds(90);
        UserContext.setCurrentUser(user);
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void saveProfile_CreatesAndPersistsProfile() {
        when(coachProfileRepository.findByUserId(1L)).thenReturn(Optional.empty());
        when(coachProfileRepository.save(any(CoachProfile.class))).thenAnswer(inv -> inv.getArgument(0));

        CoachProfileDto saved = coachService.saveProfile(new CoachProfileDto(
                "Masa mięśniowa",
                "Czw/Sob siłownia, Nd bieg 14km",
                "Klatka treningowa",
                "Ból dolnych pleców",
                45,
                "Podwójna progresja"
        ));

        assertEquals("Masa mięśniowa", saved.goal());
        assertEquals(45, saved.preferredDurationMinutes());
        verify(coachProfileRepository).save(any(CoachProfile.class));
    }

    @Test
    void planWorkout_ParsesGeminiJsonAndMatchesLibraryExercises() {
        Exercise ohp = new Exercise();
        ohp.setId(11L);
        ohp.setName("barbell military press");
        ohp.setTargetMuscle("delts");
        ohp.setEquipmentCategory("barbell");

        when(coachProfileRepository.findByUserId(1L)).thenReturn(Optional.empty());
        when(trainingReportService.buildReport(90)).thenReturn(new TrainingReportDto(
                90, OffsetDateTime.now().minusDays(90), OffsetDateTime.now(),
                new TrainingReportDto.SummaryDto(10, 1.0, 100, 10000.0, 40.0),
                List.of(), List.of(), List.of(), "# Raport"
        ));
        when(exerciseRepository.findAvailableExercisesForUser(1L)).thenReturn(List.of(ohp));
        when(geminiClient.getModel()).thenReturn("gemini-3.8-flash");
        when(geminiClient.generateContentDetailed(anyString(), anyList(), eq(true))).thenReturn(
                new GeminiClient.GeminiResult("""
                ```json
                {
                  "title": "Fundament — Sobota",
                  "coachSummary": "Dokładamy 2.5 kg na OHP.",
                  "workoutNotes": "Klatka 45 min",
                  "exercises": [
                    {
                      "exerciseId": 11,
                      "notes": "3x6-8, RIR 1-2",
                      "restTimerSeconds": 120,
                      "sets": [
                        { "weightKg": 32.5, "reps": 8 },
                        { "weightKg": 32.5, "reps": 7 }
                      ]
                    },
                    {
                      "exerciseId": 9999,
                      "notes": "Non-existent exercise should be filtered out",
                      "sets": [{ "weightKg": 10, "reps": 10 }]
                    }
                  ]
                }
                ```
                """, 420L, 1200, 180, 1380));

        PlannedWorkoutDto plan = coachService.planWorkout(new PlanWorkoutRequest("Sobota w klatce", 45, 90, true));

        assertEquals("Fundament — Sobota", plan.title());
        assertEquals("Dokładamy 2.5 kg na OHP.", plan.coachSummary());
        assertEquals(1, plan.exercises().size());
        assertEquals(11L, plan.exercises().get(0).exerciseId());
        assertEquals("barbell military press", plan.exercises().get(0).exerciseName());
        assertEquals(2, plan.exercises().get(0).sets().size());
        assertEquals(0, plan.exercises().get(0).sets().get(0).weightKg().compareTo(new BigDecimal("32.5")));
        assertNotNull(plan.debug());
        assertEquals(1380, plan.debug().totalTokenCount());
        assertEquals(1, plan.debug().sentMessages().size());
    }

    @Test
    void applyPlan_CreatesPlannedWorkoutWithExercisesAndSets() {
        Exercise ohp = new Exercise();
        ohp.setId(11L);
        ohp.setName("barbell military press");

        when(workoutRepository.findMaxWorkoutNumberByUserId(1L)).thenReturn(182);
        when(exerciseRepository.findById(11L)).thenReturn(Optional.of(ohp));
        when(workoutRepository.save(any(Workout.class))).thenAnswer(inv -> {
            Workout w = inv.getArgument(0);
            w.setId(500L);
            return w;
        });

        PlannedWorkoutDto plan = new PlannedWorkoutDto(
                "Fundament — Sobota",
                "Progresja ciężarów",
                "Klatka 45 min",
                List.of(new PlannedExerciseDto(
                        11L, "barbell military press", "delts", "barbell",
                        "3x6-8", 120,
                        List.of(
                                new PlannedSetDto(new BigDecimal("32.5"), 8, null),
                                new PlannedSetDto(new BigDecimal("32.5"), 8, null)
                        )
                )),
                null
        );

        Workout saved = coachService.applyPlan(plan);

        assertEquals(500L, saved.getId());
        assertEquals("PLANNED", saved.getStatus());
        assertNull(saved.getStartTime());
        assertEquals(183, saved.getWorkoutNumber());
        assertEquals("Fundament — Sobota", saved.getTitle());
        assertEquals(1, saved.getExercises().size());
        assertEquals(2, saved.getExercises().get(0).getSets().size());
        assertEquals(120, saved.getExercises().get(0).getRestTimerSeconds());
        verify(workoutService).populatePreviousSetStats(saved);
    }

    @Test
    void chat_SendsContextAndReturnsReply() {
        when(coachProfileRepository.findByUserId(1L)).thenReturn(Optional.empty());
        when(trainingReportService.buildReport(90)).thenReturn(new TrainingReportDto(
                90, OffsetDateTime.now().minusDays(90), OffsetDateTime.now(),
                new TrainingReportDto.SummaryDto(5, 1.0, 50, 5000.0, 35.0),
                List.of(), List.of(), List.of(), "# Raport"
        ));
        when(geminiClient.generateContentDetailed(anyString(), anyList(), eq(false)))
                .thenReturn(new GeminiClient.GeminiResult("Świetny progres!", 310L, 900, 50, 950));
        when(geminiClient.getModel()).thenReturn("gemini-3.8-flash");

        CoachChatResponse resp = coachService.chat(new CoachChatRequest("Jak mój progres?", List.of(), 90, true));

        assertEquals("Świetny progres!", resp.reply());
        assertEquals("gemini-3.8-flash", resp.model());
        assertNotNull(resp.debug());
        assertEquals("Świetny progres!", resp.debug().rawResponse());
    }
}
