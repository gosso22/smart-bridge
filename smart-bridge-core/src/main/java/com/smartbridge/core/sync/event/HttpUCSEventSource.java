package com.smartbridge.core.sync.event;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartbridge.core.model.ucs.UCSClient;
import com.smartbridge.core.ucs.event.UCSEvent;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * Reads {@code GET /rest/event/sync?providerId=&serverVersion=&limit=} from UCS (OpenSRP) with
 * basic auth, as probed on the test server (spec Q2). Every failure to get a JSON answer becomes
 * {@link UCSUnavailableException}, so the caller holds its cursor. No URL, login or event content
 * is put in an exception message.
 */
public class HttpUCSEventSource implements UCSEventSource {

    private final String baseUrl;
    private final String authorization;
    private final HttpClient http;
    private final ObjectMapper json = new ObjectMapper()
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    public HttpUCSEventSource(String baseUrl, String username, String password) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalArgumentException("UCS base URL is required");
        }
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.authorization = "Basic " + Base64.getEncoder()
            .encodeToString((nullToEmpty(username) + ":" + nullToEmpty(password)).getBytes(StandardCharsets.UTF_8));
        this.http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    }

    @Override
    public java.util.Optional<UCSClient> fetchClient(String baseEntityId) {
        UCSEventPage page = get(URI.create(baseUrl + "/rest/event/sync?baseEntityId="
            + URLEncoder.encode(baseEntityId, StandardCharsets.UTF_8) + "&serverVersion=0&limit=1"));
        return page.client(baseEntityId);
    }

    @Override
    public UCSEventPage fetch(String providerId, long serverVersion, int limit) {
        return get(URI.create(baseUrl + "/rest/event/sync?providerId=" + URLEncoder.encode(providerId, StandardCharsets.UTF_8)
            + "&serverVersion=" + serverVersion + "&limit=" + limit));
    }

    private UCSEventPage get(URI uri) {
        HttpRequest request = HttpRequest.newBuilder(uri)
            .header("Authorization", authorization)
            .header("Accept", "application/json")
            .timeout(Duration.ofSeconds(60))
            .GET()
            .build();
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new UCSUnavailableException("UCS event sync could not be reached", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UCSUnavailableException("UCS event sync was interrupted", e);
        }
        int status = response.statusCode();
        if (status == 401 || status == 403) {
            throw new UCSUnavailableException("UCS login failed (HTTP " + status + ")");
        }
        if (status != 200) {
            throw new UCSUnavailableException("UCS event sync answered HTTP " + status);
        }
        String type = response.headers().firstValue("Content-Type").orElse("");
        if (!type.toLowerCase().contains("json")) {
            throw new UCSUnavailableException("UCS event sync did not answer with JSON");
        }
        try {
            JsonNode root = json.readTree(response.body());
            List<UCSEvent> events = new ArrayList<>();
            for (JsonNode e : root.path("events")) {
                events.add(json.treeToValue(e, UCSEvent.class));
            }
            List<UCSClient> clients = new ArrayList<>();
            for (JsonNode c : root.path("clients")) {
                clients.add(json.treeToValue(c, UCSClient.class));
            }
            return new UCSEventPage(events, clients);
        } catch (IOException e) {
            throw new UCSUnavailableException("UCS event sync answer could not be read", e);
        }
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
