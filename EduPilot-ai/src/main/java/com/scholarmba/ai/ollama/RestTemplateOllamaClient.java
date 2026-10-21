package com.scholarmba.ai.ollama;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.robot.exception.MalformedOllamaResponseException;
import com.scholarmba.ai.robot.exception.OllamaUnavailableException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

@Component
public class RestTemplateOllamaClient implements OllamaClient {
    private static final Logger LOGGER = LoggerFactory.getLogger(RestTemplateOllamaClient.class);

    private final RestTemplate restTemplate;
    private final String ollamaApiUrl;
    private final String ollamaModel;
    private final String diagnosticCaptureFile;
    private final ObjectMapper json;

    @Autowired
    public RestTemplateOllamaClient(
            RestTemplate restTemplate,
            @Value("${ollama.api-url}") String ollamaApiUrl,
            @Value("${ollama.model}") String ollamaModel,
            @Value("${ollama.diagnostic-capture-file:}") String diagnosticCaptureFile,
            ObjectMapper json
    ) {
        this.restTemplate = restTemplate;
        this.ollamaApiUrl = ollamaApiUrl;
        this.ollamaModel = ollamaModel;
        this.diagnosticCaptureFile = diagnosticCaptureFile;
        this.json = json;
    }

    /** Test-only compatibility constructor: capture is deliberately disabled. */
    RestTemplateOllamaClient(RestTemplate restTemplate, String ollamaApiUrl, String ollamaModel) {
        this(restTemplate, ollamaApiUrl, ollamaModel, "", new ObjectMapper());
    }

    @Override
    public String generateText(String prompt) {
        Map<String, Object> body = baseRequest(prompt);
        return post(body, false);
    }

    @Override
    public String generateJson(String prompt) {
        Map<String, Object> body = baseRequest(prompt);
        body.put("format", "json");
        body.put("options", Map.of("temperature", 0));
        return post(body, true);
    }

    private Map<String, Object> baseRequest(String prompt) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", ollamaModel);
        body.put("prompt", prompt);
        body.put("stream", false);
        return body;
    }

    private String post(Map<String, Object> body, boolean requireTextResponse) {
        long started = System.nanoTime();
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<Map<String, Object>> request = new HttpEntity<>(body, headers);
        captureForReplay(body);

        try {
            ResponseEntity<Map> response = restTemplate.postForEntity(ollamaApiUrl, request, Map.class);
            Object generatedText = response.getBody() == null ? null : response.getBody().get("response");
            if (generatedText instanceof String text) {
                LOGGER.info("Ollama request completed: durationMs={}, responseKind={}", elapsedMs(started), requireTextResponse ? "json" : "text");
                return text;
            }
            if (!requireTextResponse && generatedText != null) {
                LOGGER.info("Ollama request completed: durationMs={}, responseKind={}", elapsedMs(started), "text");
                return generatedText.toString();
            }
            if (requireTextResponse) {
                LOGGER.warn("Ollama request invalid response: durationMs={}", elapsedMs(started));
                throw new MalformedOllamaResponseException(
                        "La reponse Ollama ne contient pas de champ response textuel"
                );
            }
            return null;
        } catch (RestClientException exception) {
            OllamaUnavailableException.Category category = category(exception);
            // Do not log prompt, URL, response body, credentials, or model output.
            LOGGER.warn("Ollama request unavailable: durationMs={}, category={}, exceptionType={}", elapsedMs(started), category, exception.getClass().getSimpleName());
            throw new OllamaUnavailableException(category, "Ollama est indisponible", exception);
        }
    }

    private static OllamaUnavailableException.Category category(RestClientException exception) {
        if (exception instanceof HttpStatusCodeException) return OllamaUnavailableException.Category.HTTP;
        for (Throwable current = exception; current != null; current = current.getCause()) {
            if (current instanceof SocketTimeoutException) return OllamaUnavailableException.Category.TIMEOUT;
            if (current instanceof ConnectException) return OllamaUnavailableException.Category.CONNECTION;
        }
        if (exception instanceof ResourceAccessException) return OllamaUnavailableException.Category.CONNECTION;
        return OllamaUnavailableException.Category.TRANSPORT;
    }

    private static long elapsedMs(long started) { return (System.nanoTime() - started) / 1_000_000; }

    /** Best-effort, opt-in local capture for controlled diagnostics; failures never alter the generation path. */
    private void captureForReplay(Map<String, Object> body) {
        if (diagnosticCaptureFile == null || diagnosticCaptureFile.isBlank()) return;
        try {
            byte[] content = json.writeValueAsBytes(body);
            Path target = Path.of(diagnosticCaptureFile);
            Files.write(target, content);
            try { Files.setPosixFilePermissions(target, Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)); } catch (UnsupportedOperationException ignored) { }
            LOGGER.info("Ollama diagnostic capture created: requestLength={}, sha256={}", content.length, sha256(content));
        } catch (Exception exception) {
            LOGGER.warn("Ollama diagnostic capture unavailable: exceptionType={}", exception.getClass().getSimpleName());
        }
    }

    private static String sha256(byte[] content) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(content);
            StringBuilder value = new StringBuilder(64);
            for (byte item : digest) value.append(String.format("%02x", item));
            return value.toString();
        } catch (Exception exception) { return "unavailable"; }
    }
}
