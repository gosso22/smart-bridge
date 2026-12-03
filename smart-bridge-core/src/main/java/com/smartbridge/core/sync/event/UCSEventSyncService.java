package com.smartbridge.core.sync.event;

import com.smartbridge.core.resilience.NonRetryable;
import com.smartbridge.core.ucs.event.UCSEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Reads one CHW's UCS events page by page and hands each to the {@link UCSEventHandler} (WP6, T6.2;
 * fixes SB-05 for events). The cursor rules:
 *
 * <ul>
 *   <li>The page size is always sent ({@code limit}).</li>
 *   <li>The next page starts <b>at</b> the last page's highest {@code serverVersion}, never one past
 *       it, so events that share that version across a page boundary are not skipped. The request
 *       asks for one below the saved value, which is inclusive whether the server compares with
 *       {@code >} or {@code >=}. Events already handled in this run are not handled twice; across
 *       runs a re-read event is harmless because every write is an upsert.</li>
 *   <li>The cursor is saved only after every event on the page was handled or skipped.</li>
 *   <li>A bad event ({@link BadEventException} or any {@link NonRetryable}) is logged and skipped.
 *       Any other failure (UCS or FHIR down) stops the run and leaves the cursor where it was.</li>
 *   <li>If a full page shares one {@code serverVersion} (the cursor cannot move), the same request is
 *       repeated with a doubled page size, up to {@link #MAX_LIMIT}, so those events are still read.</li>
 *   <li>The run stops on an empty page, or when nothing newer comes back.</li>
 * </ul>
 */
public class UCSEventSyncService {

    private static final Logger logger = LoggerFactory.getLogger(UCSEventSyncService.class);
    static final int MAX_LIMIT = 10_000;

    public record Summary(int handled, int skipped, long cursor, boolean held) {
    }

    private final UCSEventSource source;
    private final EventCursorStore cursors;
    private final UCSEventHandler handler;
    private final int limit;
    private final int maxPages;

    public UCSEventSyncService(UCSEventSource source, EventCursorStore cursors, UCSEventHandler handler,
                               int limit, int maxPages) {
        if (limit < 1 || maxPages < 1) {
            throw new IllegalArgumentException("limit and maxPages must be at least 1");
        }
        this.source = source;
        this.cursors = cursors;
        this.handler = handler;
        this.limit = limit;
        this.maxPages = maxPages;
    }

    public Summary sync(String providerId) {
        long cursor = cursors.load(providerId);
        Set<String> seen = new HashSet<>();
        int handled = 0;
        int skipped = 0;
        int pageSize = limit;

        for (int pageNo = 0; pageNo < maxPages; pageNo++) {
            UCSEventPage page;
            try {
                page = source.fetch(providerId, Math.max(0, cursor - 1), pageSize);
            } catch (UCSUnavailableException e) {
                logger.warn("UCS event sync held at cursor {}: {}", cursor, e.getMessage());
                return summary(handled, skipped, cursor, true);
            }

            List<UCSEvent> fresh = new ArrayList<>();
            long pageMax = cursor;
            for (UCSEvent e : page.events()) {
                pageMax = Math.max(pageMax, e.getServerVersion());
                if (seen.add(e.getFormSubmissionId() + "@" + e.getServerVersion())) {
                    fresh.add(e);
                }
            }
            boolean stuck = pageMax == cursor && page.events().size() >= pageSize;
            if (fresh.isEmpty() && !stuck) {
                break;
            }
            fresh.sort(Comparator.comparingLong(UCSEvent::getServerVersion));

            for (UCSEvent e : fresh) {
                try {
                    handler.handle(e, page);
                    handled++;
                } catch (Exception ex) {
                    if (ex instanceof NonRetryable || ex instanceof IllegalArgumentException) {
                        skipped++;
                        logger.warn("Skipping a bad UCS event formSubmissionId={} type={}: {}",
                            e.getFormSubmissionId(), e.getEventType(), ex.getMessage());
                    } else {
                        logger.warn("UCS event sync held at cursor {}: event formSubmissionId={} failed: {}",
                            cursor, e.getFormSubmissionId(), ex.getMessage());
                        return summary(handled, skipped, cursor, true);
                    }
                }
            }

            if (stuck) {
                if (pageSize >= MAX_LIMIT) {
                    logger.warn("UCS event cursor cannot move from {}: more than {} events share one serverVersion",
                        cursor, MAX_LIMIT);
                    return summary(handled, skipped, cursor, true);
                }
                pageSize = Math.min(MAX_LIMIT, pageSize * 2);
                logger.info("A full page shares serverVersion {}; reading it again with page size {}", cursor, pageSize);
                continue;
            }
            if (pageMax == cursor) {
                break; // only the boundary events came back again: nothing newer
            }
            pageSize = limit;
            cursor = pageMax;
            cursors.save(providerId, cursor);
        }
        return summary(handled, skipped, cursor, false);
    }

    private static Summary summary(int handled, int skipped, long cursor, boolean held) {
        logger.info("UCS event sync complete: {} handled, {} skipped as bad, cursor={}{}",
            handled, skipped, cursor, held ? " (held)" : "");
        return new Summary(handled, skipped, cursor, held);
    }
}
