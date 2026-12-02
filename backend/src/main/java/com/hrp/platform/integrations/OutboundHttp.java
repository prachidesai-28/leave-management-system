package com.hrp.platform.integrations;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

/**
 * The only HTTP client connectors may use. Re-validates the destination before every call,
 * never follows redirects, and enforces timeouts and a response-size cap.
 */
public class OutboundHttp {

    private static final int MAX_BODY_CHARS = 64 * 1024;

    private final UrlSafetyValidator validator;
    private final HttpClient client;
    private final Duration timeout;

    public OutboundHttp(UrlSafetyValidator validator, Duration timeout) {
        this.validator = validator;
        this.timeout = timeout;
        this.client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(timeout)
                .build();
    }

    public Response send(String method, URI uri, String body, Map<String, String> headers) throws IOException, InterruptedException {
        URI safe = validator.validate(uri.toString());
        HttpRequest.Builder b = HttpRequest.newBuilder(safe).timeout(timeout)
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        headers.forEach(b::header);
        HttpResponse<String> res = client.send(b.build(), HttpResponse.BodyHandlers.ofString());
        String text = res.body() == null ? "" : res.body();
        return new Response(res.statusCode(), text.length() > MAX_BODY_CHARS ? text.substring(0, MAX_BODY_CHARS) : text);
    }

    public record Response(int status, String body) {
        public boolean ok() { return status >= 200 && status < 300; }
    }
}
