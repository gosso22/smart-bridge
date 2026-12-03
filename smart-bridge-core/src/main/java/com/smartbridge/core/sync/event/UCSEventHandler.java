package com.smartbridge.core.sync.event;

import com.smartbridge.core.ucs.event.UCSEvent;

/**
 * What happens to one event (the mappers, T6.4 onwards). Throw {@link BadEventException} (or any
 * {@link com.smartbridge.core.resilience.NonRetryable}) for an event that can never succeed; any
 * other exception is treated as an outage and stops the sync with the cursor held.
 */
@FunctionalInterface
public interface UCSEventHandler {

    void handle(UCSEvent event, UCSEventPage page) throws Exception;
}
