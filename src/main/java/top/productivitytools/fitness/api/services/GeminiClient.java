package top.productivitytools.fitness.api.services;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Lightweight HTTP client for the Gemini Developer API (generativelanguage.googleapis.com).
 */
@Component
public class GeminiClient {

    private static final Logger log = LoggerFactory.getLogger(GeminiClient.class);

    public static final String DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com";

    private final RestClient restClient;
    private final String apiKey;
    private final String model;

    @Autowired
    public GeminiClient(
            @Value("${gemini.api.key:}") String apiKey,
            @Value("${gemini.api.model:gemini-3.8-flash}") String model,
            @Value("${gemini.api.base-url:" + DEFAULT_BASE_URL + "}") String baseUrl
    ) {
        this(
                RestClient.builder()
                        .baseUrl(baseUrl)
                        .defaultHeader("User-Agent", "fitness-workouts-api")
                        .build(),
                apiKey,
                model
        );
    }

    public GeminiClient(RestClient restClient, String apiKey, String model) {
        this.restClient = restClient;
        this.apiKey = apiKey != null ? apiKey.trim() : "";
        this.model = (model != null && !model.isBlank()) ? model.trim() : "gemini-3.8-flash";
    }

    public boolean isConfigured() {
        return !apiKey.isBlank();
    }

    public String getModel() {
        return model;
    }

    public record Message(String role, String text) {}

    public record GeminiResult(
            String text,
            long durationMs,
            Integer promptTokenCount,
            Integer candidatesTokenCount,
            Integer totalTokenCount
    ) {}

    public String generateContent(String systemInstruction, List<Message> messages, boolean jsonOutput) {
        return generateContentDetailed(systemInstruction, messages, jsonOutput).text();
    }

    public GeminiResult generateContentDetailed(String systemInstruction, List<Message> messages, boolean jsonOutput) {
        if (!isConfigured()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "GEMINI_API_KEY is not configured on the backend server."
            );
        }

        List<Map<String, Object>> contents = messages.stream()
                .map(m -> Map.<String, Object>of(
                        "role", "model".equalsIgnoreCase(m.role()) || "assistant".equalsIgnoreCase(m.role()) ? "model" : "user",
                        "parts", List.of(Map.of("text", m.text()))
                ))
                .toList();

        Map<String, Object> generationConfig = new LinkedHashMap<>();
        generationConfig.put("temperature", jsonOutput ? 0.3 : 0.6);
        if (jsonOutput) {
            generationConfig.put("responseMimeType", "application/json");
        }

        Map<String, Object> body = new LinkedHashMap<>();
        if (systemInstruction != null && !systemInstruction.isBlank()) {
            body.put("systemInstruction", Map.of("parts", List.of(Map.of("text", systemInstruction))));
        }
        body.put("contents", contents);
        body.put("generationConfig", generationConfig);

        long startedAt = System.currentTimeMillis();
        try {
            GeminiApiResponse response = restClient.post()
                    .uri("/v1beta/models/{model}:generateContent", model)
                    .header("x-goog-api-key", apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(GeminiApiResponse.class);

            long durationMs = System.currentTimeMillis() - startedAt;

            if (response == null || response.candidates() == null || response.candidates().isEmpty()) {
                log.error("Empty response from Gemini API for model {}", model);
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Empty response from Gemini API");
            }
            Candidate first = response.candidates().get(0);
            if (first.content() == null || first.content().parts() == null || first.content().parts().isEmpty()) {
                log.error("Gemini returned no content parts for model {}", model);
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Gemini returned no content parts");
            }
            StringBuilder sb = new StringBuilder();
            for (Part part : first.content().parts()) {
                if (part.text() != null) {
                    sb.append(part.text());
                }
            }
            String text = sb.toString().trim();
            if (text.isBlank()) {
                log.error("Gemini returned blank text for model {}", model);
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Gemini returned blank text");
            }
            UsageMetadata usage = response.usageMetadata();
            return new GeminiResult(
                    text,
                    durationMs,
                    usage != null ? usage.promptTokenCount() : null,
                    usage != null ? usage.candidatesTokenCount() : null,
                    usage != null ? usage.totalTokenCount() : null
            );
        } catch (RestClientResponseException ex) {
            log.error("Gemini API error ({}) for model {}: {}", ex.getStatusCode().value(), model, ex.getResponseBodyAsString());
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Gemini API error (" + ex.getStatusCode().value() + "): " + ex.getResponseBodyAsString(),
                    ex
            );
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record GeminiApiResponse(List<Candidate> candidates, UsageMetadata usageMetadata) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record UsageMetadata(Integer promptTokenCount, Integer candidatesTokenCount, Integer totalTokenCount) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Candidate(Content content) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Content(List<Part> parts) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Part(String text) {}
}
