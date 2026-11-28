package top.productivitytools.fitness.api.services;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import top.productivitytools.fitness.api.dto.coach.CoachDtos.ChatMessageDto;
import top.productivitytools.fitness.api.dto.coach.CoachDtos.CoachChatRequest;
import top.productivitytools.fitness.api.dto.coach.CoachDtos.CoachChatResponse;
import top.productivitytools.fitness.api.dto.coach.CoachDtos.CoachDebugDto;
import top.productivitytools.fitness.api.dto.coach.CoachDtos.CoachProfileDto;
import top.productivitytools.fitness.api.dto.coach.CoachDtos.CoachStatusDto;
import top.productivitytools.fitness.api.dto.coach.CoachDtos.PlanWorkoutRequest;
import top.productivitytools.fitness.api.dto.coach.CoachDtos.PlannedExerciseDto;
import top.productivitytools.fitness.api.dto.coach.CoachDtos.PlannedSetDto;
import top.productivitytools.fitness.api.dto.coach.CoachDtos.PlannedWorkoutDto;
import top.productivitytools.fitness.api.dto.responses.TrainingReportDto;
import top.productivitytools.fitness.api.entities.CoachProfile;
import top.productivitytools.fitness.api.entities.Exercise;
import top.productivitytools.fitness.api.entities.FitnessUser;
import top.productivitytools.fitness.api.entities.Workout;
import top.productivitytools.fitness.api.entities.WorkoutExercise;
import top.productivitytools.fitness.api.entities.WorkoutSet;
import top.productivitytools.fitness.api.repositories.CoachProfileRepository;
import top.productivitytools.fitness.api.repositories.ExerciseRepository;
import top.productivitytools.fitness.api.repositories.WorkoutRepository;
import top.productivitytools.fitness.api.security.UserContext;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class CoachService {

    private final CoachProfileRepository coachProfileRepository;
    private final ExerciseRepository exerciseRepository;
    private final WorkoutRepository workoutRepository;
    private final WorkoutService workoutService;
    private final TrainingReportService trainingReportService;
    private final GeminiClient geminiClient;
    private final ObjectMapper objectMapper;

    public CoachStatusDto getStatus() {
        return new CoachStatusDto(geminiClient.isConfigured(), geminiClient.getModel());
    }

    @Transactional(readOnly = true)
    public CoachProfileDto getProfile() {
        FitnessUser user = requireCurrentUser();
        return coachProfileRepository.findByUserId(user.getId())
                .map(CoachService::toDto)
                .orElse(new CoachProfileDto("", "", "", "", 45, ""));
    }

    @Transactional
    public CoachProfileDto saveProfile(CoachProfileDto dto) {
        FitnessUser user = requireCurrentUser();
        CoachProfile profile = coachProfileRepository.findByUserId(user.getId())
                .orElseGet(() -> {
                    CoachProfile created = new CoachProfile();
                    created.setUser(user);
                    return created;
                });

        profile.setGoal(nullToEmpty(dto.goal()));
        profile.setWeeklySchedule(nullToEmpty(dto.weeklySchedule()));
        profile.setEquipmentNotes(nullToEmpty(dto.equipmentNotes()));
        profile.setInjuriesNotes(nullToEmpty(dto.injuriesNotes()));
        profile.setPreferredDurationMinutes(
                dto.preferredDurationMinutes() != null && dto.preferredDurationMinutes() > 0
                        ? dto.preferredDurationMinutes()
                        : 45
        );
        profile.setCustomInstructions(nullToEmpty(dto.customInstructions()));
        profile.setUpdatedAt(OffsetDateTime.now());

        return toDto(coachProfileRepository.save(profile));
    }

    @Transactional(readOnly = true)
    public PlannedWorkoutDto planWorkout(PlanWorkoutRequest request) {
        FitnessUser user = requireCurrentUser();
        String userPrompt = (request != null && request.prompt() != null && !request.prompt().isBlank())
                ? request.prompt().trim()
                : "Zaplanuj kolejny trening na podstawie mojej historii i profilu.";

        int lookbackDays = (request != null && request.lookbackDays() != null)
                ? Math.clamp(request.lookbackDays(), 14, 365)
                : 90;

        CoachProfileDto profile = getProfile();
        int durationMinutes = (request != null && request.durationMinutes() != null && request.durationMinutes() > 0)
                ? request.durationMinutes()
                : (profile.preferredDurationMinutes() != null ? profile.preferredDurationMinutes() : 45);

        TrainingReportDto report = trainingReportService.buildReport(lookbackDays);
        List<Exercise> availableExercises = exerciseRepository.findAvailableExercisesForUser(user.getId());

        String systemPrompt = buildPlanSystemPrompt(profile, report.aiMarkdown(), availableExercises);
        String promptText = "Prośba użytkownika: " + userPrompt
                + "\nDocelowy czas treningu: ok. " + durationMinutes + " min."
                + "\nZwróć WYŁĄCZNIE poprawny obiekt JSON zgodny ze schematem.";

        List<GeminiClient.Message> sent = List.of(new GeminiClient.Message("user", promptText));
        GeminiClient.GeminiResult result = geminiClient.generateContentDetailed(systemPrompt, sent, true);
        boolean includeDebug = request != null && Boolean.TRUE.equals(request.debug());
        CoachDebugDto debugDto = includeDebug ? buildDebugDto(systemPrompt, sent, result) : null;

        return parseAndValidatePlan(result.text(), availableExercises, debugDto);
    }

    @Transactional
    public Workout applyPlan(PlannedWorkoutDto plan) {
        FitnessUser user = requireCurrentUser();
        if (plan == null || plan.exercises() == null || plan.exercises().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Plan must contain at least one exercise");
        }

        Workout workout = new Workout();
        workout.setUser(user);
        workout.setStatus("PLANNED");
        workout.setStartTime(null);
        workout.setEndTime(null);
        workout.setDurationSeconds(0);

        int nextNumber = workoutRepository.findMaxWorkoutNumberByUserId(user.getId()) + 1;
        workout.setWorkoutNumber(nextNumber);
        String title = (plan.title() != null && !plan.title().isBlank())
                ? plan.title().trim()
                : "Plan AI #" + nextNumber;
        workout.setTitle(title.length() > 150 ? title.substring(0, 150) : title);
        if (plan.workoutNotes() != null && !plan.workoutNotes().isBlank()) {
            workout.setNotes(plan.workoutNotes().trim());
        } else if (plan.coachSummary() != null && !plan.coachSummary().isBlank()) {
            workout.setNotes(plan.coachSummary().trim());
        }

        int defaultRest = user.getDefaultRestTimerSeconds() != null ? user.getDefaultRestTimerSeconds() : 90;
        int orderIndex = 1;

        for (PlannedExerciseDto plannedEx : plan.exercises()) {
            if (plannedEx == null || plannedEx.exerciseId() == null) {
                continue;
            }
            Exercise exercise = exerciseRepository.findById(plannedEx.exerciseId())
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            "Exercise not found with id: " + plannedEx.exerciseId()
                    ));

            WorkoutExercise we = new WorkoutExercise();
            we.setWorkout(workout);
            we.setExercise(exercise);
            we.setOrderIndex(orderIndex++);
            we.setNotes(plannedEx.notes() != null && !plannedEx.notes().isBlank() ? plannedEx.notes().trim() : null);
            we.setRestTimerSeconds(
                    plannedEx.restTimerSeconds() != null && plannedEx.restTimerSeconds() >= 0
                            ? plannedEx.restTimerSeconds()
                            : defaultRest
            );

            List<PlannedSetDto> sets = (plannedEx.sets() != null && !plannedEx.sets().isEmpty())
                    ? plannedEx.sets()
                    : List.of(new PlannedSetDto(BigDecimal.ZERO, 10, null));

            for (PlannedSetDto ps : sets) {
                BigDecimal w = ps.weightKg() != null ? ps.weightKg() : BigDecimal.ZERO;
                int r = ps.reps() != null && ps.reps() >= 0 ? ps.reps() : 0;
                WorkoutSet ws = we.addSet(w, r);
                if (ps.durationSeconds() != null && ps.durationSeconds() > 0) {
                    ws.setDurationSeconds(ps.durationSeconds());
                }
            }

            workout.getExercises().add(we);
        }

        if (workout.getExercises().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No valid exercises in plan");
        }

        Workout saved = workoutRepository.save(workout);
        workoutService.populatePreviousSetStats(saved);
        return saved;
    }

    @Transactional(readOnly = true)
    public CoachChatResponse chat(CoachChatRequest request) {
        requireCurrentUser();
        if (request == null || request.message() == null || request.message().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Message cannot be empty");
        }

        int lookbackDays = request.lookbackDays() != null
                ? Math.clamp(request.lookbackDays(), 14, 365)
                : 90;

        CoachProfileDto profile = getProfile();
        TrainingReportDto report = trainingReportService.buildReport(lookbackDays);

        String systemPrompt = buildChatSystemPrompt(profile, report.aiMarkdown());

        List<GeminiClient.Message> messages = new ArrayList<>();
        if (request.history() != null) {
            int start = Math.max(0, request.history().size() - 16);
            for (int i = start; i < request.history().size(); i++) {
                ChatMessageDto msg = request.history().get(i);
                if (msg != null && msg.content() != null && !msg.content().isBlank()) {
                    messages.add(new GeminiClient.Message(msg.role(), msg.content().trim()));
                }
            }
        }
        messages.add(new GeminiClient.Message("user", request.message().trim()));

        GeminiClient.GeminiResult result = geminiClient.generateContentDetailed(systemPrompt, messages, false);
        boolean includeDebug = Boolean.TRUE.equals(request.debug());
        CoachDebugDto debugDto = includeDebug ? buildDebugDto(systemPrompt, messages, result) : null;
        return new CoachChatResponse(result.text(), geminiClient.getModel(), debugDto);
    }

    private CoachDebugDto buildDebugDto(
            String systemPrompt,
            List<GeminiClient.Message> sent,
            GeminiClient.GeminiResult result
    ) {
        List<ChatMessageDto> sentDtos = sent.stream()
                .map(m -> new ChatMessageDto(m.role(), m.text()))
                .toList();
        return new CoachDebugDto(
                geminiClient.getModel(),
                result.durationMs(),
                result.promptTokenCount(),
                result.candidatesTokenCount(),
                result.totalTokenCount(),
                systemPrompt,
                sentDtos,
                result.text()
        );
    }

    private String buildPlanSystemPrompt(
            CoachProfileDto profile,
            String reportMarkdown,
            List<Exercise> availableExercises
    ) {
        StringBuilder sb = new StringBuilder();
        sb.append("Jesteś osobistym trenerem siłowym. Odpowiadasz po polsku, konkretnie i praktycznie.\n");
        sb.append("Twoim zadaniem jest zaplanować JEDNĄ konkretną sesję treningową na podstawie profilu użytkownika, ");
        sb.append("jego historii treningów z ostatnich dni oraz listy dostępnych ćwiczeń w aplikacji.\n\n");

        sb.append("ZASADY:\n");
        sb.append("1. Używaj WYŁĄCZNIE ćwiczeń z poniższej listy 'Dostępne ćwiczenia', podając dokładnie ich `exerciseId`.\n");
        sb.append("2. Dobieraj ciężary i liczbę powtórzeń z uwzględnieniem progresji (np. +2.5 kg po stagnacji) oraz bezpieczeństwa kontuzji z profilu.\n");
        sb.append("3. Dopasuj liczbę ćwiczeń i serii do docelowego czasu treningu.\n");
        sb.append("4. Zwróć WYŁĄCZNIE poprawny JSON o dokładnie takiej strukturze:\n");
        sb.append("""
                {
                  "title": "Krótka nazwa treningu, np. Fundament — Sobota",
                  "coachSummary": "2-4 zdania uzasadnienia planu i progresji ciężarów",
                  "workoutNotes": "Krótka notatka do zapisania w treningu",
                  "exercises": [
                    {
                      "exerciseId": 123,
                      "notes": "Wskazówka techniczna lub cel (np. 3x6-8, RIR 1-2)",
                      "restTimerSeconds": 90,
                      "sets": [
                        { "weightKg": 62.5, "reps": 8, "durationSeconds": null }
                      ]
                    }
                  ]
                }
                """);

        appendProfileSection(sb, profile);
        sb.append("\n## Raport treningowy użytkownika\n").append(reportMarkdown).append("\n");

        sb.append("\n## Dostępne ćwiczenia (exerciseId | nazwa | mięsień | sprzęt | typ)\n");
        for (Exercise e : availableExercises) {
            sb.append(e.getId()).append(" | ")
                    .append(e.getName()).append(" | ")
                    .append(e.getTargetMuscle() != null ? e.getTargetMuscle() : "-").append(" | ")
                    .append(e.getEquipmentCategory() != null ? e.getEquipmentCategory() : "-").append(" | ")
                    .append(e.getTrackingType() != null ? e.getTrackingType().name() : "WEIGHT_REPS")
                    .append("\n");
        }

        return sb.toString();
    }

    private String buildChatSystemPrompt(CoachProfileDto profile, String reportMarkdown) {
        StringBuilder sb = new StringBuilder();
        sb.append("Jesteś osobistym trenerem siłowym użytkownika. Odpowiadasz po polsku, konkretnie, zwięźle i w formacie Markdown.\n");
        sb.append("Opieraj swoje porady na poniższym profilu i rzeczywistych danych z raportu treningowego.\n");
        appendProfileSection(sb, profile);
        sb.append("\n## Raport treningowy użytkownika\n").append(reportMarkdown);
        return sb.toString();
    }

    private static void appendProfileSection(StringBuilder sb, CoachProfileDto profile) {
        sb.append("\n## Profil treningowy użytkownika\n");
        sb.append("- Cel: ").append(blankFallback(profile.goal(), "nie podano")).append("\n");
        sb.append("- Grafik tygodniowy: ").append(blankFallback(profile.weeklySchedule(), "nie podano")).append("\n");
        sb.append("- Sprzęt / preferencje: ").append(blankFallback(profile.equipmentNotes(), "nie podano")).append("\n");
        sb.append("- Kontuzje / ograniczenia: ").append(blankFallback(profile.injuriesNotes(), "brak")).append("\n");
        sb.append("- Preferowany czas treningu: ").append(
                profile.preferredDurationMinutes() != null ? profile.preferredDurationMinutes() + " min" : "45 min"
        ).append("\n");
        if (profile.customInstructions() != null && !profile.customInstructions().isBlank()) {
            sb.append("- Dodatkowe wskazówki: ").append(profile.customInstructions().trim()).append("\n");
        }
    }

    PlannedWorkoutDto parseAndValidatePlan(String rawJson, List<Exercise> availableExercises, CoachDebugDto debugDto) {
        String cleaned = stripCodeFences(rawJson);
        JsonNode root;
        try {
            root = objectMapper.readTree(cleaned);
        } catch (Exception ex) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "AI returned invalid JSON for workout plan",
                    ex
            );
        }

        Map<Long, Exercise> byId = new LinkedHashMap<>();
        Map<String, Exercise> byName = new LinkedHashMap<>();
        for (Exercise e : availableExercises) {
            if (e.getId() != null) {
                byId.put(e.getId(), e);
            }
            if (e.getName() != null) {
                byName.put(e.getName().trim().toLowerCase(Locale.ROOT), e);
            }
        }

        String title = textOrDefault(root.get("title"), "Zaplanowany trening AI");
        String coachSummary = textOrDefault(root.get("coachSummary"), "");
        String workoutNotes = textOrDefault(root.get("workoutNotes"), "");

        List<PlannedExerciseDto> exercises = new ArrayList<>();
        JsonNode exercisesNode = root.get("exercises");
        if (exercisesNode != null && exercisesNode.isArray()) {
            for (JsonNode exNode : exercisesNode) {
                Exercise matched = null;
                if (exNode.has("exerciseId") && exNode.get("exerciseId").canConvertToLong()) {
                    matched = byId.get(exNode.get("exerciseId").asLong());
                }
                if (matched == null && exNode.has("exerciseName") && exNode.get("exerciseName").isString()) {
                    matched = byName.get(exNode.get("exerciseName").asString().trim().toLowerCase(Locale.ROOT));
                }
                if (matched == null) {
                    continue;
                }

                String notes = textOrDefault(exNode.get("notes"), "");
                int restSeconds = (exNode.has("restTimerSeconds") && exNode.get("restTimerSeconds").isNumber())
                        ? Math.max(0, exNode.get("restTimerSeconds").asInt())
                        : 90;

                List<PlannedSetDto> sets = new ArrayList<>();
                JsonNode setsNode = exNode.get("sets");
                if (setsNode != null && setsNode.isArray()) {
                    for (JsonNode sNode : setsNode) {
                        BigDecimal weight = (sNode.has("weightKg") && sNode.get("weightKg").isNumber())
                                ? BigDecimal.valueOf(sNode.get("weightKg").asDouble()).max(BigDecimal.ZERO)
                                : BigDecimal.ZERO;
                        int reps = (sNode.has("reps") && sNode.get("reps").isNumber())
                                ? Math.max(0, sNode.get("reps").asInt())
                                : 0;
                        Integer durationSec = (sNode.has("durationSeconds") && sNode.get("durationSeconds").isNumber())
                                ? Math.max(0, sNode.get("durationSeconds").asInt())
                                : null;
                        sets.add(new PlannedSetDto(weight, reps, durationSec));
                    }
                }
                if (sets.isEmpty()) {
                    sets.add(new PlannedSetDto(BigDecimal.ZERO, 10, null));
                }

                exercises.add(new PlannedExerciseDto(
                        matched.getId(),
                        matched.getName(),
                        matched.getTargetMuscle(),
                        matched.getEquipmentCategory(),
                        notes,
                        restSeconds,
                        sets
                ));
            }
        }

        if (exercises.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "AI plan did not match any exercises from your exercise library"
            );
        }

        return new PlannedWorkoutDto(title, coachSummary, workoutNotes, exercises, debugDto);
    }

    private static String stripCodeFences(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.startsWith("```")) {
            int firstNewline = trimmed.indexOf('\n');
            if (firstNewline > 0) {
                trimmed = trimmed.substring(firstNewline + 1);
            }
            if (trimmed.endsWith("```")) {
                trimmed = trimmed.substring(0, trimmed.length() - 3);
            }
        }
        return trimmed.trim();
    }

    private static String textOrDefault(JsonNode node, String fallback) {
        if (node == null || node.isNull()) return fallback;
        String val = node.asString();
        return (val != null && !val.isBlank()) ? val.trim() : fallback;
    }

    private static String nullToEmpty(String s) {
        return s != null ? s.trim() : "";
    }

    private static String blankFallback(String s, String fallback) {
        return (s != null && !s.isBlank()) ? s.trim() : fallback;
    }

    private static CoachProfileDto toDto(CoachProfile p) {
        return new CoachProfileDto(
                nullToEmpty(p.getGoal()),
                nullToEmpty(p.getWeeklySchedule()),
                nullToEmpty(p.getEquipmentNotes()),
                nullToEmpty(p.getInjuriesNotes()),
                p.getPreferredDurationMinutes() != null ? p.getPreferredDurationMinutes() : 45,
                nullToEmpty(p.getCustomInstructions())
        );
    }

    private FitnessUser requireCurrentUser() {
        FitnessUser user = UserContext.getCurrentUser();
        if (user == null || user.getId() == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User is not authenticated");
        }
        return user;
    }
}
