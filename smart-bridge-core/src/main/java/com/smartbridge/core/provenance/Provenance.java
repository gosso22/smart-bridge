package com.smartbridge.core.provenance;

import org.hl7.fhir.r4.model.Coding;
import org.hl7.fhir.r4.model.Resource;

import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

/**
 * Where a FHIR record came from (WP2, spec §6.1).
 *
 * <ul>
 *   <li>{@code meta.tag} with system {@link #TAG_SYSTEM}: one tag per system that ever contributed
 *       to the record. Merges keep the union, so a linked Patient carries both "cht" and "ucs".
 *       {@link OutboundGuard} decides from these tags.</li>
 *   <li>{@code meta.source} = {@link #SOURCE_PREFIX} + code: the system that wrote the current
 *       version. For logs and debugging only.</li>
 * </ul>
 */
public final class Provenance {

    public static final String TAG_SYSTEM = "urn:dtree:smart-bridge:origin";
    public static final String SOURCE_PREFIX = "urn:dtree:smart-bridge:";

    private Provenance() {
    }

    /** Adds the origin tag (once) and sets meta.source. Returns the same resource. */
    public static <T extends Resource> T stamp(T resource, Origin origin) {
        if (resource == null || origin == null) {
            return resource;
        }
        boolean tagged = resource.getMeta().getTag().stream()
            .anyMatch(t -> TAG_SYSTEM.equals(t.getSystem()) && origin.code().equals(t.getCode()));
        if (!tagged) {
            resource.getMeta().addTag(new Coding(TAG_SYSTEM, origin.code(), null));
        }
        resource.getMeta().setSource(SOURCE_PREFIX + origin.code());
        return resource;
    }

    /** Every system that contributed to the record, from its origin tags. Empty when untagged. */
    public static Set<Origin> origins(Resource resource) {
        Set<Origin> found = EnumSet.noneOf(Origin.class);
        if (resource != null && resource.hasMeta()) {
            for (Coding tag : resource.getMeta().getTag()) {
                if (TAG_SYSTEM.equals(tag.getSystem())) {
                    Origin.fromCode(tag.getCode()).ifPresent(found::add);
                }
            }
        }
        return found;
    }

    /**
     * The system that wrote the current version, from meta.source. A server may append
     * "#request-id" to meta.source; that part is ignored.
     */
    public static Optional<Origin> writtenBy(Resource resource) {
        if (resource == null || !resource.hasMeta() || !resource.getMeta().hasSource()) {
            return Optional.empty();
        }
        String source = resource.getMeta().getSource();
        int hash = source.indexOf('#');
        if (hash >= 0) {
            source = source.substring(0, hash);
        }
        if (!source.startsWith(SOURCE_PREFIX)) {
            return Optional.empty();
        }
        return Origin.fromCode(source.substring(SOURCE_PREFIX.length()));
    }
}
