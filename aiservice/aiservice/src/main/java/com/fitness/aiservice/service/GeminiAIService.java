package com.fitness.aiservice.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;


@Service
public class GeminiAIService {


    @Value("${gemini.api.key}")
    private String geminiApiKey;

    @Value("${GEMINI_MODEL:gemini-1.5-flash}")
    private String model;

    private final ObjectMapper objectMapper = new ObjectMapper();

    public String generateRecommendation(String prompt) {
        try {
            var factory = new org.springframework.http.client.SimpleClientHttpRequestFactory();
            factory.setConnectTimeout(3000);
            factory.setReadTimeout(15000);
            RestClient restClient = RestClient.builder().requestFactory(factory).build();

            // Build the request body for Gemini API
            Map<String, Object> requestBody = Map.of(
                    "contents", List.of(
                            Map.of("parts", List.of(
                                    Map.of("text", prompt)
                            ))
                    ),
                    "generationConfig", Map.of(
                            "temperature", 0.7,
                            "maxOutputTokens", 1024
                    )
            );

            String response = restClient.post()
                    .uri("https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent", model)
                    .header("Content-Type", "application/json")
                    .header("x-goog-api-key", geminiApiKey)
                    .body(requestBody)
                    .retrieve()
                    .body(String.class);

            return extractTextFromResponse(response);

        } catch (org.springframework.web.client.HttpClientErrorException error) {
            int code = error.getStatusCode().value();
            if (code == 429 || code == 408) throw new ProviderFailure();
            throw new IllegalArgumentException("Provider rejected request");
        } catch (org.springframework.web.client.RestClientException error) {
            throw new ProviderFailure();
        }
    }

    static class ProviderFailure extends RuntimeException {}

    private String extractTextFromResponse(String response) {
        try {
            JsonNode text = objectMapper.readTree(response).at("/candidates/0/content/parts/0/text");
            if (!text.isTextual()) throw new ProviderFailure();
            return text.textValue();
        } catch (Exception error) {
            throw new ProviderFailure();
        }
    }

    public String buildFitnessPrompt(String activityType, int duration, int caloriesBurned,
                                      Map<String, Object> additionalMetrics) {
        StringBuilder prompt = new StringBuilder();
        prompt.append("You are an expert fitness coach and trainer. ");
        prompt.append("Analyze the following workout activity and provide detailed, personalized recommendations.\n\n");
        prompt.append("Activity Details:\n");
        prompt.append("- Type: ").append(activityType).append("\n");
        prompt.append("- Duration: ").append(duration).append(" minutes\n");
        prompt.append("- Calories Burned: ").append(caloriesBurned).append(" kcal\n");

        if (additionalMetrics != null && !additionalMetrics.isEmpty()) {
            prompt.append("- Additional Metrics: ").append(additionalMetrics).append("\n");
        }

        prompt.append("\nPlease provide your response in the following JSON format only, no extra text:\n");
        prompt.append("{\n");
        prompt.append("  \"recommendation\": \"<overall summary recommendation>\",\n");
        prompt.append("  \"improvements\": [\"<improvement 1>\", \"<improvement 2>\", \"<improvement 3>\"],\n");
        prompt.append("  \"suggestions\": [\"<next workout suggestion 1>\", \"<suggestion 2>\", \"<suggestion 3>\"],\n");
        prompt.append("  \"safety\": [\"<safety tip 1>\", \"<safety tip 2>\"]\n");
        prompt.append("}");

        return prompt.toString();
    }

    /**
     * Parse structured JSON response from Gemini into recommendation fields.
     */
    public ParsedRecommendation parseRecommendationResponse(String rawResponse) {
        try {
            String json = rawResponse.trim().replaceFirst("^```(?:json)?", "").replaceFirst("```$", "");
            JsonNode root = objectMapper.readTree(json);
            if (!root.path("recommendation").isTextual() || root.path("recommendation").asText().isBlank())
                throw new ProviderFailure();
            for (String key : List.of("improvements", "suggestions", "safety")) {
                if (!root.path(key).isArray()) throw new ProviderFailure();
                for (JsonNode item : root.path(key)) if (!item.isTextual()) throw new ProviderFailure();
            }
            return objectMapper.treeToValue(root, ParsedRecommendation.class);
        } catch (Exception malformed) {
            throw new ProviderFailure();
        }
    }

    public record ParsedRecommendation(
            String recommendation,
            List<String> improvements,
            List<String> suggestions,
            List<String> safety
    ) {}
}
