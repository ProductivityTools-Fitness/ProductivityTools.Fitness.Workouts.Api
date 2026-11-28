package top.productivitytools.fitness.api.services;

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

    public static final String DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com";

    private final RestClient restClient;
    private final String apiKey;
    private final String model;

    @Autowired
    public GeminiClient(
            @Value("${gemini.api.key:}") String apiKey,
            @Value("${gemini.api.model:gemini-2.5-flash}") String model,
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
        this.model = (model != null && !model.isBlank()) ? model.trim() : "gemini-2.5-flash";
    }

    public boolean isConfigured() {
        return !apiKey.isBlank();
    }

    public String getModel() {
        return model;
    }

    public record Message(String role, String text) {}

    public String generateContent(String systemInstruction, List<Message> messages, boolean jsonOutput) {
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

        try {
            GeminiApiResponse response = restClient.post()
                    .uri(uriBuilder -> uriBuilder
                            .path("/v1beta/models/{model}:generateContent")
                            .queryParam("key", apiKey)
                            .build(model))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(GeminiApiResponse.class);

            if (response == null || response.candidates() == null || response.candidates().isEmpty()) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Empty response from Gemini API");
            }
            Candidate first = response.candidates().get(0);
            if (first.content() == null || first.content().parts() == null || first.content().parts().isEmpty()) {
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
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Gemini returned blank text");
            }
            return text;
        } catch (RestClientResponseException ex) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Gemini API error (" + ex.getStatusCode().value() + "): " + ex.getResponseBodyAsString(),
                    ex
            );
        }
    }

    record GeminiApiResponse(List<Candidate> candidates) {}
    record Candidate(Content content) {}
    record Content(List<Part> parts) {}
    record Part(String text) {}
}
