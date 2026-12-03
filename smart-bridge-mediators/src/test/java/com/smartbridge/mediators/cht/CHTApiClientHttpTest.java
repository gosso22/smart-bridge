package com.smartbridge.mediators.cht;

import com.smartbridge.core.interfaces.MediatorException;
import com.smartbridge.core.model.cht.CHTChangesResponse;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Talks to a real local HTTP server (JDK built-in) to check what CHTApiClient actually sends
 * and how it reacts to a refused login. No CHT or network is involved.
 */
class CHTApiClientHttpTest {

    private record Seen(String method, String path, String query, String contentType, String body) {
    }

    private HttpServer server;
    private final List<Seen> seen = new CopyOnWriteArrayList<>();
    private CHTApiClient client;

    // What the stub answers for /medic/_changes, /medic/<id> and /api/v1/person
    private volatile int status = 200;
    private volatile String contentType = "application/json";
    private volatile String responseBody = "{\"results\":[],\"last_seq\":\"1-x\",\"pending\":0}";
    private volatile String location = null;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        server.start();
        client = new CHTApiClient("http://127.0.0.1:" + server.getAddress().getPort(),
            "demo-user", "demo-pass", null);
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private void handle(HttpExchange ex) throws IOException {
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        seen.add(new Seen(ex.getRequestMethod(), ex.getRequestURI().getPath(),
            ex.getRequestURI().getRawQuery(), ex.getRequestHeaders().getFirst("Content-Type"), body));

        if (ex.getRequestURI().getPath().equals("/medic/login")) {
            // The login page a followed redirect would land on.
            byte[] page = "<html>Login</html>".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "text/html");
            ex.sendResponseHeaders(200, page.length);
            ex.getResponseBody().write(page);
            ex.close();
            return;
        }
        byte[] out = responseBody.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", contentType);
        if (location != null) {
            ex.getResponseHeaders().set("Location", location);
        }
        ex.sendResponseHeaders(status, out.length);
        ex.getResponseBody().write(out);
        ex.close();
    }

    private void answerLoginRedirect() {
        status = 302;
        contentType = "text/plain; charset=utf-8";
        location = "/medic/login";
        responseBody = "Found. Redirecting to /medic/login";
    }

    // ==================== T3.2 request shape ====================

    @Test
    void getChanges_SendsPostWithSelectorFilterAndBody() throws Exception {
        CHTChangesResponse response = client.getChanges("12-abc", 25);

        assertEquals(1, seen.size());
        Seen request = seen.get(0);
        assertEquals("POST", request.method());
        assertEquals("/medic/_changes", request.path());
        assertEquals("filter=_selector&include_docs=true&limit=25&since=12-abc", request.query());
        assertEquals("{\"selector\":{\"type\":\"person\"}}", request.body());
        assertTrue(request.contentType().startsWith("application/json"), request.contentType());
        assertEquals("1-x", response.getLastSeq());
    }

    @Test
    void getChanges_WithoutSince_LeavesSinceOut() throws Exception {
        client.getChanges(null, 100);

        assertEquals("filter=_selector&include_docs=true&limit=100", seen.get(0).query());
    }

    @Test
    void getChanges_UsesCouchdbUrlWhenConfigured() throws Exception {
        CHTApiClient viaCouch = new CHTApiClient("http://127.0.0.1:1", "u", "p",
            "http://127.0.0.1:" + server.getAddress().getPort());

        viaCouch.getChanges("0", 10);

        assertEquals("/medic/_changes", seen.get(0).path());
    }

    // ==================== T3.3 login failure ====================

    @Test
    void getChanges_Redirect302ToLogin_IsReportedAsLoginFailure_AndNotFollowed() {
        answerLoginRedirect();

        MediatorException ex = assertThrows(MediatorException.class, () -> client.getChanges("0", 10));

        assertTrue(ex.getMessage().contains("CHT login failed"), ex.getMessage());
        assertEquals(302, ex.getHttpStatusCode());
        assertEquals("GET_CHANGES", ex.getOperation());
        assertEquals(1, seen.size(), "the redirect must not be followed");
        assertTrue(seen.stream().noneMatch(s -> s.path().equals("/medic/login")));
    }

    @Test
    void getChanges_401And403_AreReportedAsLoginFailure() {
        for (int code : new int[] {401, 403}) {
            status = code;
            contentType = "application/json";
            responseBody = "{\"error\":\"unauthorized\"}";

            MediatorException ex = assertThrows(MediatorException.class, () -> client.getChanges("0", 10));

            assertTrue(ex.getMessage().contains("CHT login failed"), ex.getMessage());
            assertEquals(code, ex.getHttpStatusCode());
        }
    }

    @Test
    void getChanges_OtherStatus_NamesTheStatus() {
        status = 500;
        contentType = "application/json";
        responseBody = "{\"error\":\"boom\"}";

        MediatorException ex = assertThrows(MediatorException.class, () -> client.getChanges("0", 10));

        assertTrue(ex.getMessage().contains("500"), ex.getMessage());
        assertFalse(ex.getMessage().contains("login failed"), ex.getMessage());
    }

    @Test
    void getChanges_Ok200ButNotJson_IsAClearErrorNotAParseError() {
        status = 200;
        contentType = "text/html";
        responseBody = "<html>Please log in</html>";

        MediatorException ex = assertThrows(MediatorException.class, () -> client.getChanges("0", 10));

        assertTrue(ex.getMessage().contains("text/html"), ex.getMessage());
        assertTrue(ex.getMessage().contains("instead of JSON"), ex.getMessage());
        assertNull(ex.getCause(), "no JSON parser should have been involved");
    }

    @Test
    void listPersons_Redirect302_IsReportedAsLoginFailure() {
        answerLoginRedirect();

        MediatorException ex = assertThrows(MediatorException.class, () -> client.listPersons(10, 0));

        assertTrue(ex.getMessage().contains("CHT login failed"), ex.getMessage());
        assertEquals("LIST_PERSONS", ex.getOperation());
    }

    @Test
    void createPerson_Redirect302_IsNotSilentlyIgnored() {
        answerLoginRedirect();

        MediatorException ex = assertThrows(MediatorException.class,
            () -> client.createPerson(new com.smartbridge.core.model.cht.CHTContact()));

        assertTrue(ex.getMessage().contains("CHT login failed"), ex.getMessage());
    }

    // ==================== getDocument ====================

    @Test
    void getDocument_ReturnsTheDocument() throws Exception {
        responseBody = "{\"_id\":\"hh-1\",\"type\":\"clinic\",\"contact\":{\"_id\":\"head-1\"}}";

        Optional<Map<String, Object>> doc = client.getDocument("hh-1");

        assertTrue(doc.isPresent());
        assertEquals("head-1", ((Map<?, ?>) doc.get().get("contact")).get("_id"));
        assertEquals("GET", seen.get(0).method());
        assertEquals("/medic/hh-1", seen.get(0).path());
    }

    @Test
    void getDocument_404_IsEmptyNotAnError() throws Exception {
        status = 404;
        responseBody = "{\"error\":\"not_found\",\"reason\":\"missing\"}";

        assertTrue(client.getDocument("hh-gone").isEmpty());
    }

    @Test
    void getDocument_Redirect302_IsReportedAsLoginFailure() {
        answerLoginRedirect();

        MediatorException ex = assertThrows(MediatorException.class, () -> client.getDocument("hh-1"));

        assertTrue(ex.getMessage().contains("CHT login failed"), ex.getMessage());
    }
}
