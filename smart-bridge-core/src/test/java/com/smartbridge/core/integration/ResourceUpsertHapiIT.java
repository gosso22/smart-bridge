package com.smartbridge.core.integration;

import ca.uhn.fhir.context.FhirContext;
import ca.uhn.fhir.rest.client.api.IGenericClient;
import ca.uhn.fhir.rest.client.api.ServerValidationModeEnum;
import com.smartbridge.core.client.FHIRClientService;
import com.smartbridge.core.identity.PatientUpserter.Outcome;
import com.smartbridge.core.provenance.Origin;
import com.smartbridge.core.provenance.Provenance;
import com.smartbridge.core.resilience.CircuitBreaker;
import com.smartbridge.core.resilience.ResilientFHIRClient;
import com.smartbridge.core.resilience.RetryPolicy;
import com.smartbridge.core.upsert.ResourceUpserter;
import org.hl7.fhir.r4.model.CodeableConcept;
import org.hl7.fhir.r4.model.Condition;
import org.hl7.fhir.r4.model.DateTimeType;
import org.hl7.fhir.r4.model.Observation;
import org.hl7.fhir.r4.model.Patient;
import org.hl7.fhir.r4.model.Quantity;
import org.hl7.fhir.r4.model.Reference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T6.3 live: the clinical-resource upsert against a real HAPI FHIR server. Runs only when
 * SB_HAPI_URL is set; otherwise skipped. Deletes everything it creates.
 */
class ResourceUpsertHapiIT {

    private static final String SYS = "urn:dtree:smart-bridge:it";

    private IGenericClient raw;
    private ResourceUpserter upserter;
    private String patientRef;
    private final String run = UUID.randomUUID().toString().substring(0, 8);
    private final List<String> created = new ArrayList<>();

    @BeforeEach
    void setUp() {
        String base = System.getenv("SB_HAPI_URL");
        Assumptions.assumeTrue(base != null && !base.isBlank(), "SB_HAPI_URL not set; skipping live HAPI test");
        FHIRClientService client = new FHIRClientService();
        client.configure(base);
        upserter = new ResourceUpserter(new ResilientFHIRClient(client, new CircuitBreaker("it"), new RetryPolicy("it")));
        FhirContext ctx = FhirContext.forR4();
        ctx.getRestfulClientFactory().setServerValidationMode(ServerValidationModeEnum.NEVER);
        raw = ctx.newRestfulGenericClient(base);
        Patient p = new Patient();
        p.addIdentifier().setSystem(SYS).setValue("it-patient-" + run);
        patientRef = "Patient/" + raw.create().resource(p).execute().getId().getIdPart();
        created.add(patientRef);
    }

    @AfterEach
    void cleanUp() {
        if (raw == null) {
            return;
        }
        for (int i = created.size() - 1; i >= 0; i--) {
            String[] ref = created.get(i).split("/");
            raw.delete().resourceById(ref[0], ref[1]).execute();
        }
    }

    private Observation waist(int cm) {
        Observation o = new Observation();
        o.addIdentifier().setSystem(SYS).setValue("it-" + run + ":waist");
        o.setStatus(Observation.ObservationStatus.FINAL);
        o.getCode().addCoding().setSystem("http://loinc.org").setCode("8280-0");
        o.setSubject(new Reference(patientRef));
        o.setEffective(new DateTimeType("2026-12-02T14:40:50+03:00"));
        o.setValue(new Quantity().setValue(cm).setUnit("cm").setSystem("http://unitsofmeasure.org").setCode("cm"));
        return Provenance.stamp(o, Origin.UCS);
    }

    private String version(String ref) {
        String[] r = ref.split("/");
        return raw.read().resource(r[0]).withId(r[1])
            .cacheControl(new ca.uhn.fhir.rest.api.CacheControlDirective().setNoCache(true))
            .execute().getMeta().getVersionId();
    }

    @Test
    void reSendingTheSameObservationKeepsVersionOneAndAChangeMakesVersionTwo() throws Exception {
        ResourceUpserter.Result first = upserter.upsert(SYS, "it-" + run + ":waist", waist(98));
        assertEquals(Outcome.CREATED, first.outcome());
        String ref = "Observation/" + first.id();
        created.add(ref);

        assertEquals(Outcome.UNCHANGED, upserter.upsert(SYS, "it-" + run + ":waist", waist(98)).outcome(),
            "the stored copy must compare equal to the incoming one (no server-side drift)");
        assertEquals("1", version(ref));

        assertEquals(Outcome.UPDATED, upserter.upsert(SYS, "it-" + run + ":waist", waist(101)).outcome());
        assertEquals("2", version(ref));
        assertEquals(Outcome.UNCHANGED, upserter.upsert(SYS, "it-" + run + ":waist", waist(101)).outcome());
        assertEquals("2", version(ref));
        System.out.println("IT_OBSERVATION versions 1 -> 1 -> 2 -> 2");
    }

    @Test
    void aConditionKeepsBothOriginsOnTheServer() throws Exception {
        String key = "it-" + run + ":dm";
        Condition fromCht = new Condition();
        fromCht.addIdentifier().setSystem(SYS).setValue(key);
        fromCht.setSubject(new Reference(patientRef));
        fromCht.setCode(new CodeableConcept().setText("Diabetes mellitus"));
        Provenance.stamp(fromCht, Origin.CHT);
        ResourceUpserter.Result r = upserter.upsert(SYS, key, fromCht);
        created.add("Condition/" + r.id());

        Condition fromUcs = fromCht.copy();
        fromUcs.getMeta().getTag().clear();
        Provenance.stamp(fromUcs, Origin.UCS);
        assertEquals(Outcome.UPDATED, upserter.upsert(SYS, key, fromUcs).outcome());
        assertEquals(Outcome.UNCHANGED, upserter.upsert(SYS, key, fromUcs).outcome());

        Condition stored = raw.read().resource(Condition.class).withId(r.id())
            .cacheControl(new ca.uhn.fhir.rest.api.CacheControlDirective().setNoCache(true)).execute();
        assertEquals(EnumSet.of(Origin.CHT, Origin.UCS), Provenance.origins(stored));
        assertEquals("2", stored.getMeta().getVersionId());
        System.out.println("IT_CONDITION origins " + Provenance.origins(stored) + " version " + stored.getMeta().getVersionId());
    }
}
