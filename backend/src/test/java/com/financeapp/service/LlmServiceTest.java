package com.financeapp.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class LlmServiceTest {

    @Mock
    private RestTemplate restTemplate;

    private LlmService llmService;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        llmService = new LlmService(restTemplate, objectMapper);
        llmService.setApiUrl("https://generativelanguage.googleapis.com/v1beta/models");
        llmService.setModel("gemini-3.6-flash");
        llmService.setTimeoutSeconds(10);
    }

    @Test
    @DisplayName("Fallback path: Returns clear fallback when API key is null or empty")
    void testMissingApiKey_ReturnsFallback() {
        llmService.setApiKey(null);

        String result = llmService.generateCompletion("System prompt", "{\"data\": 123}");

        assertNotNull(result);
        assertTrue(result.contains("[AI Assistant Offline Fallback]"));
        assertTrue(result.contains("The AI API key is missing or invalid."));
        assertTrue(result.contains("The financial snapshot below is based on your own data."));
        assertFalse(result.contains("Buy Now, Wait Option, and EMI Option"));
        verifyNoInteractions(restTemplate);
    }

    @Test
    @DisplayName("Fallback path: Returns clear fallback when API key is default placeholder")
    void testPlaceholderApiKey_ReturnsFallback() {
        llmService.setApiKey("your_llm_api_key_here");

        String result = llmService.generateCompletion("System prompt", "{\"data\": 123}");

        assertNotNull(result);
        assertTrue(result.contains("[AI Assistant Offline Fallback]"));
        assertTrue(result.contains("The AI API key is missing or invalid."));
        verifyNoInteractions(restTemplate);
    }

    @Test
    @DisplayName("Fallback path: Returns clear fallback when API call times out")
    void testTimeout_ReturnsFallback() {
        llmService.setApiKey("valid-test-key");

        when(restTemplate.exchange(anyString(), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class)))
                .thenThrow(new ResourceAccessException("Read timed out after 10000ms"));

        String result = llmService.generateCompletion("System prompt", "{\"data\": 123}");

        assertNotNull(result);
        assertTrue(result.contains("[AI Assistant Offline Fallback]"));
        assertTrue(result.contains("timed out or failed to reach the AI provider"));
    }

    @Test
    @DisplayName("Fallback path: HTTP 404 returns model unavailable/retired fallback")
    void testHttp404_ReturnsModelUnavailableFallback() {
        llmService.setApiKey("valid-key");

        when(restTemplate.exchange(anyString(), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class)))
                .thenThrow(new HttpClientErrorException(HttpStatus.NOT_FOUND, "Not Found"));

        String result = llmService.generateCompletion("System prompt", "{\"data\": 123}");

        assertNotNull(result);
        assertTrue(result.contains("[AI Assistant Offline Fallback]"));
        assertTrue(result.contains("The AI model is unavailable or retired. Update the GEMINI_MODEL setting."));
        assertTrue(result.contains("The financial snapshot below is based on your own data."));
    }

    @Test
    @DisplayName("Fallback path: HTTP 410 returns model unavailable/retired fallback")
    void testHttp410_ReturnsModelUnavailableFallback() {
        llmService.setApiKey("valid-key");

        when(restTemplate.exchange(anyString(), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class)))
                .thenThrow(new HttpClientErrorException(HttpStatus.GONE, "Gone"));

        String result = llmService.generateCompletion("System prompt", "{\"data\": 123}");

        assertNotNull(result);
        assertTrue(result.contains("[AI Assistant Offline Fallback]"));
        assertTrue(result.contains("The AI model is unavailable or retired. Update the GEMINI_MODEL setting."));
        assertTrue(result.contains("The financial snapshot below is based on your own data."));
    }

    @Test
    @DisplayName("Fallback path: HTTP 401 returns API key missing or invalid fallback")
    void testHttp401_ReturnsKeyInvalidFallback() {
        llmService.setApiKey("bad-key");

        when(restTemplate.exchange(anyString(), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class)))
                .thenThrow(new HttpClientErrorException(HttpStatus.UNAUTHORIZED, "Unauthorized"));

        String result = llmService.generateCompletion("System prompt", "{\"data\": 123}");

        assertNotNull(result);
        assertTrue(result.contains("[AI Assistant Offline Fallback]"));
        assertTrue(result.contains("The AI API key is missing or invalid."));
    }

    @Test
    @DisplayName("Fallback path: HTTP 403 returns API key missing or invalid fallback")
    void testHttp403_ReturnsKeyInvalidFallback() {
        llmService.setApiKey("bad-key");

        when(restTemplate.exchange(anyString(), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class)))
                .thenThrow(new HttpClientErrorException(HttpStatus.FORBIDDEN, "Forbidden"));

        String result = llmService.generateCompletion("System prompt", "{\"data\": 123}");

        assertNotNull(result);
        assertTrue(result.contains("[AI Assistant Offline Fallback]"));
        assertTrue(result.contains("The AI API key is missing or invalid."));
    }

    @Test
    @DisplayName("Fallback path: HTTP 429 returns AI usage limit reached fallback")
    void testHttp429_ReturnsRateLimitFallback() {
        llmService.setApiKey("valid-key");

        when(restTemplate.exchange(anyString(), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class)))
                .thenThrow(new HttpClientErrorException(HttpStatus.TOO_MANY_REQUESTS, "Too Many Requests"));

        String result = llmService.generateCompletion("System prompt", "{\"data\": 123}");

        assertNotNull(result);
        assertTrue(result.contains("[AI Assistant Offline Fallback]"));
        assertTrue(result.contains("AI usage limit reached. Try again later."));
    }

    @Test
    @DisplayName("Success path: Parses Gemini candidate response format")
    void testSuccess_GeminiResponse() {
        llmService.setApiKey("valid-gemini-key");
        llmService.setApiUrl("https://generativelanguage.googleapis.com/v1beta/models");
        llmService.setModel("gemini-3.6-flash");

        String geminiResponseBody = """
                {
                  "candidates": [
                    {
                      "content": {
                        "parts": [
                          {
                            "text": "Based on your financial snapshot, a ₹60,000 laptop is affordable."
                          }
                        ],
                        "role": "model"
                      },
                      "finishReason": "STOP"
                    }
                  ]
                }
                """;

        when(restTemplate.exchange(
                contains("gemini-3.6-flash:generateContent"),
                eq(HttpMethod.POST),
                any(HttpEntity.class),
                eq(String.class)
        )).thenReturn(new ResponseEntity<>(geminiResponseBody, HttpStatus.OK));

        String result = llmService.generateCompletion("System prompt", "{\"balance\": 80000}");

        assertNotNull(result);
        assertEquals("Based on your financial snapshot, a ₹60,000 laptop is affordable.", result);
    }

    @Test
    @DisplayName("Success path: Parses OpenAI / NVIDIA chat completions format")
    void testSuccess_OpenAiResponse() {
        llmService.setApiKey("valid-test-key");
        llmService.setApiUrl("https://api.openai.com/v1/chat/completions");
        llmService.setModel("gemini-3.6-flash");

        String openAiResponseBody = """
                {
                  "id": "chatcmpl-123",
                  "choices": [
                    {
                      "index": 0,
                      "message": {
                        "role": "assistant",
                        "content": "Based on your financials, the purchase is manageable."
                      },
                      "finish_reason": "stop"
                    }
                  ]
                }
                """;

        when(restTemplate.exchange(
                eq("https://api.openai.com/v1/chat/completions"),
                eq(HttpMethod.POST),
                any(HttpEntity.class),
                eq(String.class)
        )).thenReturn(new ResponseEntity<>(openAiResponseBody, HttpStatus.OK));

        String result = llmService.generateCompletion("System prompt", "{\"data\": 123}");

        assertNotNull(result);
        assertEquals("Based on your financials, the purchase is manageable.", result);
    }

    @Test
    @DisplayName("NVIDIA NIM auto-routing: routes nvapi key to NVIDIA endpoint keeping configured model")
    void testNvidiaNimKey_AutoRoutesWithConfiguredModel() {
        llmService.setApiKey("nvapi-test-key-12345");
        llmService.setApiUrl("https://api.openai.com/v1/chat/completions");
        llmService.setModel("google/gemma-4-31b-it");

        String mockResponseBody = """
                {
                  "id": "chatcmpl-nv-123",
                  "choices": [
                    {
                      "index": 0,
                      "message": {
                        "role": "assistant",
                        "content": "AI Financial assessment generated successfully."
                      },
                      "finish_reason": "stop"
                    }
                  ]
                }
                """;

        when(restTemplate.exchange(
                eq("https://integrate.api.nvidia.com/v1/chat/completions"),
                eq(HttpMethod.POST),
                any(HttpEntity.class),
                eq(String.class)
        )).thenReturn(new ResponseEntity<>(mockResponseBody, HttpStatus.OK));

        String result = llmService.generateCompletion("System prompt", "{\"data\": 123}");

        assertNotNull(result);
        assertEquals("AI Financial assessment generated successfully.", result);
    }

    @Test
    @DisplayName("Fallback path: Gemini HTTP 400 API_KEY_INVALID returns key invalid fallback")
    void testHttp400_ApiKeyInvalid_ReturnsKeyInvalidFallback() {
        llmService.setApiKey("invalid-gemini-key");

        byte[] body = "{\"error\":{\"code\":400,\"message\":\"API key not valid.\",\"details\":[{\"reason\":\"API_KEY_INVALID\"}]}}"
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        when(restTemplate.exchange(anyString(), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class)))
                .thenThrow(HttpClientErrorException.create(
                        HttpStatus.BAD_REQUEST, "Bad Request", HttpHeaders.EMPTY, body, java.nio.charset.StandardCharsets.UTF_8));

        String result = llmService.generateCompletion("System prompt", "{\"data\": 123}");

        assertNotNull(result);
        assertTrue(result.contains("[AI Assistant Offline Fallback]"));
        assertTrue(result.contains("The AI API key is missing or invalid."));
    }

    @Test
    @DisplayName("Success path: Gemini skips thought parts and joins text parts")
    void testSuccess_GeminiMultiPartWithThought() {
        llmService.setApiKey("valid-gemini-key");
        llmService.setApiUrl("https://generativelanguage.googleapis.com/v1beta/models");
        llmService.setModel("gemini-3.6-flash");

        String geminiResponseBody = """
                {
                  "candidates": [
                    {
                      "content": {
                        "parts": [
                          { "thought": true, "text": "Internal reasoning..." },
                          { "text": "Part 1 answer. " },
                          { "text": "Part 2 answer." }
                        ],
                        "role": "model"
                      }
                    }
                  ]
                }
                """;

        when(restTemplate.exchange(
                contains("gemini-3.6-flash:generateContent"),
                eq(HttpMethod.POST),
                any(HttpEntity.class),
                eq(String.class)
        )).thenReturn(new ResponseEntity<>(geminiResponseBody, HttpStatus.OK));

        String result = llmService.generateCompletion("System prompt", "{\"balance\": 80000}");

        assertEquals("Part 1 answer. Part 2 answer.", result);
    }
}
