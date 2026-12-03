package com.smartbridge.core.sync.event;

import com.smartbridge.core.flow.IngestionFlowService;
import com.smartbridge.core.flow.IngestionFlowService.IngestionFlowResult;
import com.smartbridge.core.model.ucs.UCSClient;
import com.smartbridge.core.ucs.event.UCSEvent;
import org.hl7.fhir.r4.model.Reference;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * The Patient behind an event, before anything clinical is written (WP6, T6.4). The event's client
 * comes from the same page, or is fetched by {@code baseEntityId} when the page did not carry it.
 * It goes through the normal UCS client ingestion, so it is upserted by the WP1 link rule (onto
 * Amina's CHT Patient when it carries her CHT link). Every clinical resource then points to
 * {@code Patient/<id>}.
 *
 * <p>One resolver serves one sync run; a client already resolved in the run is not upserted again.
 */
public class EventPatientResolver {

    private final IngestionFlowService ingestion;
    private final UCSEventSource source;
    private final Map<String, String> resolved = new HashMap<>();

    public EventPatientResolver(IngestionFlowService ingestion, UCSEventSource source) {
        this.ingestion = ingestion;
        this.source = source;
    }

    /**
     * @throws BadEventException       when the event has no client id, UCS has no such client, or the
     *                                 client can never be stored (invalid data)
     * @throws UCSUnavailableException when UCS cannot be read
     * @throws IllegalStateException   when FHIR could not store the client for a reason that may pass
     *                                 (the sync holds its cursor)
     */
    public Reference patientFor(UCSEvent event, UCSEventPage page) throws BadEventException {
        String id = event.getBaseEntityId();
        if (id == null || id.isBlank()) {
            throw new BadEventException("event has no baseEntityId");
        }
        String known = resolved.get(id);
        if (known != null) {
            return new Reference("Patient/" + known);
        }
        Optional<UCSClient> client = page.client(id);
        if (client.isEmpty()) {
            client = source.fetchClient(id);
        }
        if (client.isEmpty()) {
            throw new BadEventException("UCS has no client for the event");
        }
        IngestionFlowResult result = ingestion.processIngestion(client.get());
        if (result.isSuccess() && result.getFhirResourceId() != null) {
            resolved.put(id, result.getFhirResourceId());
            return new Reference("Patient/" + result.getFhirResourceId());
        }
        if (result.isPermanentFailure()) {
            throw new BadEventException("the event's client cannot be stored: " + result.getErrorMessage());
        }
        throw new IllegalStateException("the event's client could not be stored yet: " + result.getErrorMessage());
    }
}
