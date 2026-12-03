package com.smartbridge.core.ucs.ncd;

import com.smartbridge.core.identity.PatientUpserter.Outcome;
import com.smartbridge.core.upsert.ResourceUpserter;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Upserts mapped resources in order. A failure stops the rest; the sync then holds or skips the event. */
public class ClinicalWriter {

    private final ResourceUpserter upserter;

    public ClinicalWriter(ResourceUpserter upserter) {
        this.upserter = upserter;
    }

    public Map<Outcome, Integer> write(List<Keyed> resources) throws Exception {
        Map<Outcome, Integer> counts = new EnumMap<>(Outcome.class);
        for (Keyed k : resources) {
            counts.merge(upserter.upsert(k.system(), k.value(), k.resource()).outcome(), 1, Integer::sum);
        }
        return counts;
    }
}
