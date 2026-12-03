package com.smartbridge.core.provenance;

import java.util.Optional;

/** A system that feeds records into FHIR through the bridge (WP2). */
public enum Origin {
    CHT("cht"),
    UCS("ucs");

    private final String code;

    Origin(String code) {
        this.code = code;
    }

    /** The code used in meta.tag and meta.source, e.g. "cht". */
    public String code() {
        return code;
    }

    /** Maps a tag code ("cht") back to its origin. */
    public static Optional<Origin> fromCode(String code) {
        for (Origin o : values()) {
            if (o.code.equals(code)) {
                return Optional.of(o);
            }
        }
        return Optional.empty();
    }

    /**
     * Maps a transformer's source-system name ("CHT", "UCS") to its origin. Anything else,
     * such as "FHIR" for a record read back from the server, has no origin to stamp.
     */
    public static Optional<Origin> fromSourceSystem(String sourceSystem) {
        return sourceSystem == null ? Optional.empty() : fromCode(sourceSystem.trim().toLowerCase());
    }
}
