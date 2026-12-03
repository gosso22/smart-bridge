package com.smartbridge.core.sync.event;

import com.smartbridge.core.flow.IngestionFlowService;
import com.smartbridge.core.flow.IngestionFlowService.IngestionFlowResult;
import com.smartbridge.core.model.ucs.UCSClient;
import com.smartbridge.core.ucs.event.UCSEvent;
import com.smartbridge.core.ucs.event.UCSFixtures;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** T6.4: the Patient behind an event is resolved before anything clinical is written. */
class EventPatientResolverTest {

    private IngestionFlowService ingestion;
    private UCSEventSource source;
    private EventPatientResolver resolver;

    @BeforeEach
    void setUp() {
        ingestion = mock(IngestionFlowService.class);
        source = mock(UCSEventSource.class);
        resolver = new EventPatientResolver(ingestion, source);
    }

    private static UCSClient client(String id) {
        UCSClient c = new UCSClient();
        c.setBaseEntityId(id);
        return c;
    }

    private static UCSEvent event(String clientId) {
        UCSEvent e = new UCSEvent();
        e.setEventType(UCSEvent.SCREENING);
        e.setFormSubmissionId("fs-" + clientId);
        e.setBaseEntityId(clientId);
        return e;
    }

    private static IngestionFlowResult stored(String patientId) {
        IngestionFlowResult r = new IngestionFlowResult("tx");
        r.setSuccess(true);
        r.setFhirResourceId(patientId);
        return r;
    }

    private static IngestionFlowResult failed(boolean permanent) {
        IngestionFlowResult r = new IngestionFlowResult("tx");
        r.setSuccess(false);
        r.setErrorMessage(permanent ? "validation failed" : "FHIR server down");
        r.setPermanentFailure(permanent);
        return r;
    }

    @Test
    void theClientOnThePageIsUpsertedAndReferenced() throws Exception {
        when(ingestion.processIngestion(any())).thenReturn(stored("41"));
        UCSEventPage page = new UCSEventPage(List.of(event("c1")), List.of(client("c1")));
        assertEquals("Patient/41", resolver.patientFor(event("c1"), page).getReference());
        verify(source, never()).fetchClient(any());
    }

    @Test
    void aMissingClientIsFetchedOnceAndThenRemembered() throws Exception {
        when(source.fetchClient("c2")).thenReturn(Optional.of(client("c2")));
        when(ingestion.processIngestion(any())).thenReturn(stored("42"));
        UCSEventPage page = new UCSEventPage(List.of(), List.of());
        resolver.patientFor(event("c2"), page);
        assertEquals("Patient/42", resolver.patientFor(event("c2"), page).getReference());
        verify(source, times(1)).fetchClient("c2");
        verify(ingestion, times(1)).processIngestion(any());
    }

    @Test
    void noClientAnywhereIsABadEvent() {
        when(source.fetchClient("c3")).thenReturn(Optional.empty());
        assertThrows(BadEventException.class, () -> resolver.patientFor(event("c3"), new UCSEventPage(List.of(), List.of())));
        UCSEvent noId = event("x");
        noId.setBaseEntityId(" ");
        assertThrows(BadEventException.class, () -> resolver.patientFor(noId, new UCSEventPage(List.of(), List.of())));
        verifyNoInteractions(ingestion);
    }

    @Test
    void anInvalidClientIsABadEventButAnOutageHoldsTheSync() {
        UCSEventPage page = new UCSEventPage(List.of(), List.of(client("c4")));
        when(ingestion.processIngestion(any())).thenReturn(failed(true));
        assertThrows(BadEventException.class, () -> resolver.patientFor(event("c4"), page));
        when(ingestion.processIngestion(any())).thenReturn(failed(false));
        assertThrows(IllegalStateException.class, () -> resolver.patientFor(event("c4"), page));
    }

    @Test
    void theReferredScreeningFixtureResolvesThroughItsOwnClient() throws Exception {
        UCSEvent e = UCSFixtures.event(UCSFixtures.SCREENING_REFERRED);
        UCSClient c = UCSFixtures.JSON.treeToValue(UCSFixtures.raw(UCSFixtures.SCREENING_REFERRED).get("client"), UCSClient.class);
        assertEquals(e.getBaseEntityId(), c.getBaseEntityId(), "the fixture carries the event's own client");
        when(ingestion.processIngestion(c)).thenReturn(stored("43"));
        assertEquals("Patient/43", resolver.patientFor(e, new UCSEventPage(List.of(e), List.of(c))).getReference());
    }

    @Test
    void everyNcdFixtureClientPassesValidationAndBecomesAUcsPatient() throws Exception {
        com.smartbridge.core.validation.UCSClientValidator validator = new com.smartbridge.core.validation.UCSClientValidator();
        com.smartbridge.core.transformation.UCSToFHIRTransformer transformer = new com.smartbridge.core.transformation.UCSToFHIRTransformer(
            validator, new com.smartbridge.core.validation.FHIRValidator(), mock(com.smartbridge.core.transformation.FHIRToUCSTransformer.class));
        for (String file : List.of(UCSFixtures.SCREENING_NORMAL, UCSFixtures.SCREENING_REFERRED, UCSFixtures.REFERRAL, UCSFixtures.FOLLOWUP)) {
            // The Confirmation fixtures carry no client (it was not on their page): that is the fetchClient path.
            UCSClient c = UCSFixtures.JSON.treeToValue(UCSFixtures.raw(file).get("client"), UCSClient.class);
            assertTrue(validator.validate(c).isValid(), file + ": " + validator.validate(c).getErrorMessage());
            org.hl7.fhir.r4.model.Patient p = (org.hl7.fhir.r4.model.Patient) transformer.transformUCSToFHIR(c).getResource();
            assertTrue(com.smartbridge.core.identity.PatientKeys.upsertKey(p).isPresent(), file);
            assertTrue(p.getNameFirstRep().hasGiven(), file);
            assertEquals(java.util.Set.of(com.smartbridge.core.provenance.Origin.UCS), com.smartbridge.core.provenance.Provenance.origins(p), file);
        }
    }

    @Test
    void theHttpSourceFetchesOneClientByBaseEntityId() throws Exception {
        List<String> queries = new ArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            queries.add(ex.getRequestURI().getRawQuery());
            byte[] body = "{\"events\":[],\"clients\":[{\"baseEntityId\":\"c5\",\"firstName\":\"DemoFirstName\"}]}"
                .getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, body.length);
            try (OutputStream out = ex.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        try {
            HttpUCSEventSource http = new HttpUCSEventSource("http://127.0.0.1:" + server.getAddress().getPort(), "chw", "x");
            assertEquals("c5", http.fetchClient("c5").orElseThrow().getBaseEntityId());
            assertTrue(http.fetchClient("other").isEmpty());
            assertTrue(queries.get(0).startsWith("baseEntityId=c5&"), queries.get(0));
        } finally {
            server.stop(0);
        }
    }
}
