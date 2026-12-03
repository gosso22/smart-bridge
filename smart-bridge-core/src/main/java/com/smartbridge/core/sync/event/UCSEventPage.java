package com.smartbridge.core.sync.event;

import com.smartbridge.core.model.ucs.UCSClient;
import com.smartbridge.core.ucs.event.UCSEvent;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/** One page of {@code /rest/event/sync}: the events plus the clients the server sent with them. */
public record UCSEventPage(List<UCSEvent> events, List<UCSClient> clients) {

    public UCSEventPage {
        events = events == null ? List.of() : List.copyOf(events);
        clients = clients == null ? List.of() : List.copyOf(clients);
    }

    /** The client of an event, if the server sent it on this page. */
    public Optional<UCSClient> client(String baseEntityId) {
        Map<String, UCSClient> byId = clients.stream()
            .filter(c -> c.getBaseEntityId() != null)
            .collect(Collectors.toMap(UCSClient::getBaseEntityId, Function.identity(), (a, b) -> b));
        return Optional.ofNullable(byId.get(baseEntityId));
    }
}
