package com.hrp.platform.ai.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Map;

/** Minimal JSON-over-HTTP helper for adapters of providers without an SDK dependency. Never follows redirects. */
final class HttpJson {

    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    private HttpJson() {}

    static JsonNode post(ObjectMapper mapper, String url, Map<String, String> headers, Object body, Duration timeout) {
        try {
            return send(mapper, HttpRequest.newBuilder(URI.create(url)).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body))), headers, timeout);
        } catch (IOException e) {
            throw new ProviderException(ProviderException.Kind.INVALID_RESPONSE, "Request could not be encoded", e);
        }
    }

    static JsonNode get(ObjectMapper mapper, String url, Map<String, String> headers, Duration timeout) {
        return send(mapper, HttpRequest.newBuilder(URI.create(url)).GET(), headers, timeout);
    }

    private static JsonNode send(ObjectMapper mapper, HttpRequest.Builder b, Map<String, String> headers, Duration timeout) {
        try {
            b.timeout(timeout);
            headers.forEach(b::header);
            HttpResponse<String> res = CLIENT.send(b.build(), HttpResponse.BodyHandlers.ofString());
            int s = res.statusCode();
            String detail = detail(mapper, res.body());
            if (s == 401 || s == 403) throw new ProviderException(ProviderException.Kind.AUTH, "Provider rejected the API key (HTTP " + s + ")" + detail);
            if (s == 429) throw new ProviderException(ProviderException.Kind.RATE_LIMITED, "Provider rate limit reached" + detail);
            if (s == 404) throw new ProviderException(ProviderException.Kind.NOT_FOUND, "Model or endpoint not found (HTTP 404)" + detail);
            if (s >= 400) throw new ProviderException(ProviderException.Kind.UNAVAILABLE, "Provider error HTTP " + s + detail);
            return mapper.readTree(res.body());
        } catch (HttpTimeoutException e) {
            throw new ProviderException(ProviderException.Kind.TIMEOUT, "Provider timed out", e);
        } catch (IOException e) {
            throw new ProviderException(ProviderException.Kind.UNAVAILABLE, "Provider unreachable", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ProviderException(ProviderException.Kind.UNAVAILABLE, "Interrupted", e);
        }
    }

    /** The provider's own error message (Gemini and OpenAI both use error.message), shortened, single line. */
    private static String detail(ObjectMapper mapper, String body) {
        try {
            String msg = mapper.readTree(body).path("error").path("message").asText("").replaceAll("\\s+", " ").trim();
            if (msg.isEmpty()) return "";
            return ": " + (msg.length() > 240 ? msg.substring(0, 240) + "…" : msg);
        } catch (IOException | RuntimeException e) {
            return "";
        }
    }
}
