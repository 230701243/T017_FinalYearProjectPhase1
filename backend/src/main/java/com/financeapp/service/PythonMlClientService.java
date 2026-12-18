package com.financeapp.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.*;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.util.Map;
import java.util.Optional;

@Service
public class PythonMlClientService {

    private static final Logger logger = LoggerFactory.getLogger(PythonMlClientService.class);

    @Value("${ml.service.url:http://localhost:8001}")
    private String mlServiceUrl;

    private final RestTemplate restTemplate;

    public PythonMlClientService() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(1500);
        factory.setReadTimeout(8000);
        this.restTemplate = new RestTemplate(factory);
    }

    public Optional<Map<String, Object>> postJson(String path, Map<String, Object> body) {
        if (mlServiceUrl == null || mlServiceUrl.isBlank()) {
            return Optional.empty();
        }
        String url = mlServiceUrl.replaceAll("/+$", "") + path;
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(body, headers);

            ResponseEntity<Map<String, Object>> response = restTemplate.exchange(
                    url,
                    HttpMethod.POST,
                    entity,
                    new ParameterizedTypeReference<>() {}
            );
            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                return Optional.of(response.getBody());
            }
        } catch (Exception ex) {
            logger.debug("Python ML service unavailable at {}: {}", url, ex.getMessage());
        }
        return Optional.empty();
    }

    public boolean isHealthy() {
        if (mlServiceUrl == null || mlServiceUrl.isBlank()) {
            return false;
        }
        String url = mlServiceUrl.replaceAll("/+$", "") + "/health";
        try {
            ResponseEntity<Map<String, Object>> response = restTemplate.exchange(
                    url,
                    HttpMethod.GET,
                    null,
                    new ParameterizedTypeReference<>() {}
            );
            return response.getStatusCode().is2xxSuccessful();
        } catch (Exception ex) {
            return false;
        }
    }
}
