package com.financeapp.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.core.env.Environment;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;
import java.util.List;
import java.util.Map;

@Service
public class LlmService {

    private static final Logger log = LoggerFactory.getLogger(LlmService.class);

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;

    @Autowired(required = false)
    private Environment environment;

    @Value("${gemini.api.key:${llm.api.key:${GEMINI_API_KEY:${LLM_API_KEY:${OPENAI_API_KEY:}}}}}")
    private String apiKey;

    @Value("${gemini.api.url:${llm.api.url:${GEMINI_API_URL:${LLM_API_URL:https://generativelanguage.googleapis.com/v1beta/models}}}}")
    private String apiUrl;

    @Value("${gemini.model:${llm.api.model:${GEMINI_MODEL:${LLM_MODEL:gemini-3.6-flash}}}}")
    private String model;

    @Value("${llm.api.timeout-seconds:10}")
    private int timeoutSeconds;

    public LlmService() {
        this(new RestTemplateBuilder()
                .setConnectTimeout(Duration.ofSeconds(45))
                .setReadTimeout(Duration.ofSeconds(45))
                .build(), new ObjectMapper());
    }

    public LlmService(RestTemplate restTemplate, ObjectMapper objectMapper) {
        this.restTemplate = restTemplate;
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
    }

    // Setters for testability / configuration
    public void setApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    public void setApiUrl(String apiUrl) {
        this.apiUrl = apiUrl;
    }

    public void setModel(String model) {
        this.model = model;
    }

    public void setTimeoutSeconds(int timeoutSeconds) {
        this.timeoutSeconds = timeoutSeconds;
    }

    public String getModel() {
        return model;
    }

    public String getApiUrl() {
        return apiUrl;
    }

    @PostConstruct
    public void logStartupConfig() {
        String osEnvGeminiModel = System.getenv("GEMINI_MODEL");
        String springGeminiModel = environment != null ? environment.getProperty("GEMINI_MODEL") : null;
        String effectiveModel = (model != null && !model.trim().isEmpty()) ? model.trim() : "gemini-3.6-flash";
        String effectiveUrl = (apiUrl != null && !apiUrl.trim().isEmpty()) ? apiUrl.trim() : "https://generativelanguage.googleapis.com/v1beta/models";
        boolean hasApiKey = apiKey != null && !apiKey.trim().isEmpty()
                && !apiKey.equalsIgnoreCase("your_llm_api_key_here") && !apiKey.startsWith("your_");
        log.info("LlmService startup config -> resolved gemini.model='{}', spring property GEMINI_MODEL='{}', OS env GEMINI_MODEL='{}', apiUrl='{}', apiKeyConfigured={}",
                effectiveModel,
                springGeminiModel != null ? springGeminiModel : "<not set>",
                osEnvGeminiModel != null ? osEnvGeminiModel : "<not set>",
                sanitizeUrl(effectiveUrl),
                hasApiKey);
    }

    public boolean isApiKeyConfigured() {
        return apiKey != null && !apiKey.trim().isEmpty()
                && !apiKey.equalsIgnoreCase("your_llm_api_key_here")
                && !apiKey.startsWith("your_");
    }

    /**
     * Multimodal vision helper for receipt OCR when a Gemini/OpenAI-compatible API key is configured.
     * Returns null when offline or unconfigured so callers can cleanly fall back without fabricating data.
     */
    public String generateVisionExtraction(String prompt, byte[] imageBytes, String mimeType) {
        if (!isApiKeyConfigured() || imageBytes == null || imageBytes.length == 0) {
            return null;
        }
        String effectiveModel = (model != null && !model.trim().isEmpty()) ? model.trim() : "gemini-3.6-flash";
        String effectiveUrl = (apiUrl != null && !apiUrl.trim().isEmpty()) ? apiUrl.trim() : "https://generativelanguage.googleapis.com/v1beta/models";
        String trimmedKey = apiKey.trim();
        String base64 = java.util.Base64.getEncoder().encodeToString(imageBytes);

        try {
            if (trimmedKey.startsWith("nvapi-") && !effectiveUrl.contains("integrate.api.nvidia.com")) {
                effectiveUrl = "https://integrate.api.nvidia.com/v1/chat/completions";
            }
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);

            boolean isGemini = effectiveUrl.contains("generativelanguage.googleapis.com") || effectiveUrl.contains("generateContent");
            String requestUrl = effectiveUrl;
            Object requestBody;

            if (isGemini) {
                if (!requestUrl.contains(":generateContent")) {
                    requestUrl = requestUrl.replaceAll("/+$", "") + "/" + effectiveModel + ":generateContent";
                }
                headers.set("x-goog-api-key", trimmedKey);
                requestBody = Map.of(
                        "contents", List.of(Map.of(
                                "role", "user",
                                "parts", List.of(
                                        Map.of("text", prompt),
                                        Map.of("inline_data", Map.of("mime_type", mimeType, "data", base64))
                                )
                        )),
                        "generationConfig", Map.of("temperature", 0.1, "maxOutputTokens", 1024)
                );
            } else {
                headers.setBearerAuth(trimmedKey);
                requestBody = Map.of(
                        "model", effectiveModel,
                        "messages", List.of(Map.of(
                                "role", "user",
                                "content", List.of(
                                        Map.of("type", "text", "text", prompt),
                                        Map.of("type", "image_url", "image_url", Map.of("url", "data:" + mimeType + ";base64," + base64))
                                )
                        )),
                        "temperature", 0.1,
                        "max_tokens", 1024
                );
            }

            ResponseEntity<String> response = restTemplate.postForEntity(requestUrl, new HttpEntity<>(requestBody, headers), String.class);
            if (!response.getStatusCode().is2xxSuccessful() || response.getBody() == null) {
                return null;
            }
            JsonNode root = objectMapper.readTree(response.getBody());
            if (isGemini) {
                JsonNode parts = root.path("candidates").path(0).path("content").path("parts");
                if (parts.isArray()) {
                    for (JsonNode p : parts) {
                        if (!p.path("thought").asBoolean(false) && p.hasNonNull("text")) {
                            return p.path("text").asText();
                        }
                    }
                }
            } else {
                return root.path("choices").path(0).path("message").path("content").asText(null);
            }
        } catch (Exception ex) {
            log.warn("Vision extraction failed: {}", ex.getMessage());
        }
        return null;
    }

    /**
     * Calls the AI completion endpoint with a system prompt and JSON payload.
     * Guaranteed never to throw or crash; returns structured fallback text on any error, timeout, or missing key.
     *
     * @param systemPrompt System instructions for the model
     * @param jsonPayload  Pre-computed financial state and scenario JSON
     * @return Model response text or clear fallback message
     */
    public String generateCompletion(String systemPrompt, String jsonPayload) {
        // 1. Guard against missing or placeholder API key
        if (apiKey == null || apiKey.trim().isEmpty() || apiKey.equalsIgnoreCase("your_llm_api_key_here") || apiKey.startsWith("your_")) {
            log.warn("AI API call skipped: Missing or placeholder API key.");
            return buildFallbackMessage("The AI API key is missing or invalid.");
        }

        String effectiveModel = (model != null && !model.trim().isEmpty()) ? model.trim() : "gemini-3.6-flash";
        String effectiveUrl = (apiUrl != null && !apiUrl.trim().isEmpty()) ? apiUrl.trim() : "https://generativelanguage.googleapis.com/v1beta/models";

        try {
            String trimmedKey = apiKey.trim();

            // Automatically detect NVIDIA NIM API keys and route to NVIDIA endpoint
            if (trimmedKey.startsWith("nvapi-") && !effectiveUrl.contains("integrate.api.nvidia.com")) {
                effectiveUrl = "https://integrate.api.nvidia.com/v1/chat/completions";
            }

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);

            String requestUrl = effectiveUrl;
            Object requestBody;

            boolean isGemini = effectiveUrl.contains("generativelanguage.googleapis.com") || effectiveUrl.contains("generateContent");

            if (isGemini) {
                // Current Gemini generateContent endpoint
                if (!requestUrl.contains(":generateContent")) {
                    requestUrl = requestUrl.replaceAll("/+$", "") + "/" + effectiveModel + ":generateContent";
                }
                headers.set("x-goog-api-key", trimmedKey);

                String sysText = systemPrompt != null ? systemPrompt : "You are a financial advisor.";
                String userText = "User Context:\n" + (jsonPayload != null ? jsonPayload : "{}");

                requestBody = Map.of(
                        "system_instruction", Map.of(
                                "parts", List.of(Map.of("text", sysText))
                        ),
                        "contents", List.of(
                                Map.of(
                                        "role", "user",
                                        "parts", List.of(Map.of("text", userText))
                                )
                        ),
                        "generationConfig", Map.of(
                                "temperature", 0.3,
                                "maxOutputTokens", 1024
                        )
                );
            } else {
                headers.setBearerAuth(trimmedKey);
                requestBody = Map.of(
                        "model", effectiveModel,
                        "messages", List.of(
                                Map.of("role", "system", "content", systemPrompt != null ? systemPrompt : "You are a financial advisor."),
                                Map.of("role", "user", "content", jsonPayload != null ? jsonPayload : "{}")
                        ),
                        "temperature", 0.3,
                        "max_tokens", 1024
                );
            }

            HttpEntity<?> entity = new HttpEntity<>(requestBody, headers);
            log.info("Sending AI API request -> url='{}', model='{}'", sanitizeUrl(requestUrl), effectiveModel);

            ResponseEntity<String> response = restTemplate.exchange(
                    requestUrl,
                    HttpMethod.POST,
                    entity,
                    String.class
            );

            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                log.info("AI provider returned HTTP status {} for model '{}'", response.getStatusCode().value(), effectiveModel);
                JsonNode rootNode = objectMapper.readTree(response.getBody());

                // 1. Parse Gemini candidates format (join non-thought text parts)
                JsonNode candidates = rootNode.path("candidates");
                if (candidates.isArray() && !candidates.isEmpty()) {
                    JsonNode parts = candidates.get(0).path("content").path("parts");
                    if (parts.isArray() && !parts.isEmpty()) {
                        StringBuilder sb = new StringBuilder();
                        for (JsonNode part : parts) {
                            if (part.path("thought").asBoolean(false)) {
                                continue;
                            }
                            String text = part.path("text").asText("");
                            if (!text.isEmpty()) {
                                sb.append(text);
                            }
                        }
                        String content = sb.toString().trim();
                        if (!content.isEmpty()) {
                            return content;
                        }
                    }
                }

                // 2. Parse OpenAI / NVIDIA choices format
                JsonNode choices = rootNode.path("choices");
                if (choices.isArray() && !choices.isEmpty()) {
                    JsonNode messageNode = choices.get(0).path("message");
                    String content = messageNode.hasNonNull("content") ? messageNode.path("content").asText() : null;
                    if (content == null || content.trim().isEmpty()) {
                        content = messageNode.hasNonNull("reasoning_content") ? messageNode.path("reasoning_content").asText() : null;
                    }
                    if (content != null && !content.trim().isEmpty()) {
                        return content.trim();
                    }
                }
            }

            log.warn("AI API response was empty or unexpected format. Response status: {}", response.getStatusCode());
            return buildFallbackMessage("Received an empty or unparseable response from the provider.");

        } catch (ResourceAccessException ex) {
            log.error("AI API request timed out or network error after {}s for model '{}': {}",
                    timeoutSeconds, effectiveModel, sanitizeUrl(ex.getMessage()));
            return buildFallbackMessage("Request timed out or failed to reach the AI provider within " + timeoutSeconds + " seconds.");
        } catch (RestClientResponseException ex) {
            int statusCode = ex.getStatusCode().value();
            String responseBody = ex.getResponseBodyAsString();
            log.error("AI provider returned HTTP status {} for model '{}': {}", statusCode, effectiveModel, responseBody);

            String lowerBody = responseBody != null ? responseBody.toLowerCase() : "";
            String causeMessage;
            if (statusCode == 404 || statusCode == 410
                    || (statusCode == 400 && (lowerBody.contains("not found") || lowerBody.contains("not supported") || lowerBody.contains("deprecated") || lowerBody.contains("retired")))) {
                causeMessage = "The AI model is unavailable or retired. Update the GEMINI_MODEL setting.";
            } else if (statusCode == 401 || statusCode == 403
                    || (statusCode == 400 && (lowerBody.contains("api_key_invalid") || lowerBody.contains("api key not valid")))) {
                causeMessage = "The AI API key is missing or invalid.";
            } else if (statusCode == 429) {
                causeMessage = "AI usage limit reached. Try again later.";
            } else {
                causeMessage = "Provider returned HTTP status " + statusCode + " (" + ex.getStatusText() + ").";
            }
            return buildFallbackMessage(causeMessage);
        } catch (Exception ex) {
            log.error("Unexpected error during AI API call for model '{}': {}", effectiveModel, sanitizeUrl(ex.getMessage()), ex);
            return buildFallbackMessage("An unexpected error occurred: " + sanitizeUrl(ex.getMessage()));
        }
    }

    private String sanitizeUrl(String url) {
        if (url == null) {
            return null;
        }
        return url.replaceAll("([?&]key=)[^&]+", "$1<REDACTED>");
    }

    private String buildFallbackMessage(String reason) {
        return String.format(
                "⚠️ [AI Assistant Offline Fallback] %s\n\n" +
                "The financial snapshot below is based on your own data.",
                reason
        );
    }
}
