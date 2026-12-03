package com.smartbridge.core.sync.event;

/** Where UCS events come from. The HTTP version is {@link HttpUCSEventSource}; tests use a stub server. */
public interface UCSEventSource {

    /**
     * @param providerId    the CHW account whose events to read
     * @param serverVersion the bookmark to read from (an opaque counter, never a time)
     * @param limit         the page size, always sent to the server
     * @throws UCSUnavailableException when UCS cannot be read (down, login refused, not JSON);
     *                                 the caller must hold its cursor
     */
    UCSEventPage fetch(String providerId, long serverVersion, int limit);

    /**
     * One client by {@code baseEntityId}, for an event whose client was not on the page (spec §2.2:
     * the sync by {@code baseEntityId} works across providers).
     *
     * @throws UCSUnavailableException when UCS cannot be read
     */
    java.util.Optional<com.smartbridge.core.model.ucs.UCSClient> fetchClient(String baseEntityId);
}
