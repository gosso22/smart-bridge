package com.smartbridge.core.provenance;

import org.hl7.fhir.r4.model.Resource;

import java.util.Set;

/**
 * The one check before the bridge writes a FHIR record out to CHT or UCS (WP2, decision D4,
 * 2026-12-03): a record never goes to a system that contributed to it, so no system receives
 * its own data back as something new. Every outbound leg calls {@link #mayWrite}.
 *
 * <p>An untagged record is refused: without an origin the bridge cannot prove it is not an echo.
 */
public final class OutboundGuard {

    private OutboundGuard() {
    }

    public static boolean mayWrite(Resource resource, Origin target) {
        if (resource == null || target == null) {
            return false;
        }
        Set<Origin> origins = Provenance.origins(resource);
        return !origins.isEmpty() && !origins.contains(target);
    }

    /** A short reason for logs when {@link #mayWrite} says no. */
    public static String reason(Resource resource, Origin target) {
        Set<Origin> origins = Provenance.origins(resource);
        if (origins.isEmpty()) {
            return "record has no origin tag";
        }
        return "record came from " + origins + ", which includes the target " + target;
    }
}
