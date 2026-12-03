package com.smartbridge.core.sync.event;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T6.2: the UCS event sync against a local HTTP stub that behaves like {@code /rest/event/sync}.
 * The stub can compare {@code serverVersion} with {@code >=} or {@code >}, because which one the
 * real server uses is not proven; the sync must lose nothing either way.
 */
class UCSEventSyncServiceTest {

    private HttpServer server;
    private String base;
    private final List<long[]> events = new ArrayList<>(); // {id, serverVersion}
    private final List<String> requests = Collections.synchronizedList(new ArrayList<>());
    private boolean inclusive = true;
    private int status = 200;
    private String contentType = "application/json";

    @TempDir
    Path dir;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::answer);
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private void answer(HttpExchange ex) throws IOException {
        String query = ex.getRequestURI().getRawQuery();
        requests.add(ex.getRequestURI().getPath() + "?" + query);
        Map<String, String> q = new HashMap<>();
        for (String kv : query.split("&")) {
            String[] p = kv.split("=", 2);
            q.put(p[0], p.length > 1 ? p[1] : "");
        }
        long from = Long.parseLong(q.get("serverVersion"));
        int limit = Integer.parseInt(q.get("limit"));
        String body = events.stream()
            .filter(e -> inclusive ? e[1] >= from : e[1] > from)
            .sorted((a, b) -> Long.compare(a[1], b[1]))
            .limit(limit)
            .map(e -> "{\"eventType\":\"Diabetes and Hypertension Screening\",\"formSubmissionId\":\"fs-" + e[0]
                + "\",\"baseEntityId\":\"c-" + e[0] + "\",\"serverVersion\":" + e[1] + ",\"obs\":[]}")
            .collect(Collectors.joining(",", "{\"events\":[", "],\"clients\":[],\"no_of_events\":0}"));
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", contentType);
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }

    private void events(long... versions) {
        for (int i = 0; i < versions.length; i++) {
            events.add(new long[]{i + 1, versions[i]});
        }
    }

    private UCSEventSyncService sync(UCSEventHandler handler, int limit) {
        return new UCSEventSyncService(new HttpUCSEventSource(base, "chw", "secret"),
            new EventCursorStore(dir.resolve("data/ucs-event-cursor.properties")), handler, limit, 100);
    }

    private static Map<String, Integer> counts(List<String> handled) {
        Map<String, Integer> m = new HashMap<>();
        handled.forEach(id -> m.merge(id, 1, Integer::sum));
        return m;
    }

    @ParameterizedTest(name = "server compares with {0}")
    @ValueSource(strings = {">=", ">"})
    void eventsSharingAServerVersionAcrossAPageBoundaryAreEachHandledOnce(String comparison) {
        inclusive = comparison.equals(">=");
        events(10, 20, 20, 20, 30, 40);
        List<String> handled = new ArrayList<>();
        UCSEventSyncService.Summary s = sync((e, p) -> handled.add(e.getFormSubmissionId()), 2).sync("chw");

        Map<String, Integer> c = counts(handled);
        assertEquals(6, c.size(), "every event handled: " + c);
        c.forEach((id, n) -> assertEquals(1, n, id + " handled more than once in one run"));
        assertEquals(40, s.cursor());
        assertFalse(s.held());
        assertTrue(requests.stream().allMatch(r -> r.contains("providerId=chw") && r.contains("&limit=")), requests.toString());
        assertTrue(requests.get(0).endsWith("serverVersion=0&limit=2"), requests.get(0));
    }

    @Test
    void anOutageMidPageHoldsTheCursorAndTheNextRunLosesNothing() {
        events(10, 20, 30, 40, 50);
        List<String> handled = new ArrayList<>();
        UCSEventSyncService.Summary first = sync((e, p) -> {
            if (e.getFormSubmissionId().equals("fs-4")) {
                throw new RuntimeException("FHIR server down");
            }
            handled.add(e.getFormSubmissionId());
        }, 2).sync("chw");
        assertTrue(first.held());
        assertEquals(30, first.cursor(), "pages overlap: fs-3 (30) is done, the page with fs-4 (40) is not");
        assertFalse(handled.contains("fs-4"));

        UCSEventSyncService.Summary second = sync((e, p) -> handled.add(e.getFormSubmissionId()), 2).sync("chw");
        assertFalse(second.held());
        assertEquals(50, second.cursor());
        assertTrue(handled.containsAll(List.of("fs-1", "fs-2", "fs-3", "fs-4", "fs-5")), handled.toString());
    }

    @Test
    void moreEventsWithOneServerVersionThanAPageHoldsAreStillAllRead() {
        events(10, 20, 20, 20, 20, 20, 30);
        List<String> handled = new ArrayList<>();
        UCSEventSyncService.Summary s = sync((e, p) -> handled.add(e.getFormSubmissionId()), 2).sync("chw");
        assertEquals(7, counts(handled).size(), handled.toString());
        assertEquals(30, s.cursor());
        assertTrue(requests.stream().anyMatch(r -> r.contains("limit=8")), "the page size grew: " + requests);
    }

    @Test
    void aBadEventIsSkippedAndTheCursorMovesOn() {
        events(10, 20, 30);
        List<String> handled = new ArrayList<>();
        UCSEventSyncService.Summary s = sync((e, p) -> {
            if (e.getFormSubmissionId().equals("fs-2")) {
                throw new BadEventException("no systolic value");
            }
            handled.add(e.getFormSubmissionId());
        }, 10).sync("chw");
        assertEquals(List.of("fs-1", "fs-3"), handled);
        assertEquals(1, s.skipped());
        assertEquals(30, s.cursor());
        assertFalse(s.held());
    }

    @Test
    void aRefusedLoginHoldsTheCursorAndSavesNothing() {
        events(10);
        status = 401;
        UCSEventSyncService.Summary s = sync((e, p) -> fail("nothing to handle"), 10).sync("chw");
        assertTrue(s.held());
        assertEquals(0, s.cursor());
        assertFalse(Files.exists(dir.resolve("data/ucs-event-cursor.properties")));
    }

    @Test
    void anAnswerThatIsNotJsonHoldsTheCursor() {
        events(10);
        contentType = "text/html";
        assertTrue(sync((e, p) -> fail("nothing to handle"), 10).sync("chw").held());
    }

    @Test
    void aSecondRunWithNothingNewKeepsTheCursor() {
        events(10, 20);
        sync((e, p) -> { }, 10).sync("chw");
        UCSEventSyncService.Summary again = sync((e, p) -> { }, 10).sync("chw");
        assertEquals(20, again.cursor());
        assertFalse(again.held());
    }

    @Test
    void cursorsAreKeptPerProvider() {
        EventCursorStore store = new EventCursorStore(dir.resolve("c.properties"));
        store.save("chw-a", 10);
        store.save("chw-b", 99);
        store.save("chw-a", 12);
        assertEquals(12, store.load("chw-a"));
        assertEquals(99, store.load("chw-b"));
        assertEquals(0, store.load("chw-c"));
    }

    @Test
    void aBrokenCursorFileStopsInsteadOfStartingOver() throws IOException {
        Path f = dir.resolve("c.properties");
        Files.writeString(f, "chw=not-a-number\n");
        assertThrows(IllegalStateException.class, () -> new EventCursorStore(f).load("chw"));
    }
}
