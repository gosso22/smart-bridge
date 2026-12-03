package com.smartbridge.core.integration;

import ca.uhn.fhir.context.FhirContext;
import ca.uhn.fhir.rest.client.api.IGenericClient;
import ca.uhn.fhir.rest.client.api.ServerValidationModeEnum;
import com.smartbridge.core.client.FHIRClientService;
import com.smartbridge.core.identity.PatientKeys;
import com.smartbridge.core.identity.PatientUpserter;
import com.smartbridge.core.model.fhir.FHIRIdentifierSystems;
import com.smartbridge.core.model.ucs.UCSClient;
import com.smartbridge.core.provenance.Origin;
import com.smartbridge.core.provenance.Provenance;
import com.smartbridge.core.resilience.CircuitBreaker;
import com.smartbridge.core.resilience.ResilientFHIRClient;
import com.smartbridge.core.resilience.RetryPolicy;
import com.smartbridge.core.transformation.FHIRToUCSTransformer;
import com.smartbridge.core.transformation.UCSToFHIRTransformer;
import com.smartbridge.core.validation.FHIRValidator;
import com.smartbridge.core.validation.UCSClientValidator;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.ContactPoint;
import org.hl7.fhir.r4.model.Enumerations;
import org.hl7.fhir.r4.model.Identifier;
import org.hl7.fhir.r4.model.Patient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * T1.8: identity linking against a real HAPI FHIR server. Runs only when SB_HAPI_URL is set
 * (e.g. http://smart-bridge-hapi-fhir:8080/fhir); otherwise it is skipped, so the normal
 * build never needs a server. Every run uses fresh ids, so runs never collide.
 */
class PatientIdentityHapiIT {

    private String base;
    private IGenericClient raw;
    private PatientUpserter upserter;
    private UCSToFHIRTransformer ucsTransformer;
    private final String run = UUID.randomUUID().toString().substring(0, 8);

    /** Delete every Patient this run created (all their identifiers contain the run id). */
    @AfterEach
    void cleanUp() {
        if (raw == null) {
            return;
        }
        for (String[] id : new String[][]{
            {FHIRIdentifierSystems.BASE_ENTITY_ID, "it-ucs-" + run},
            {FHIRIdentifierSystems.BASE_ENTITY_ID, "it-ucs-linked-" + run},
            {FHIRIdentifierSystems.CHT_UUID, "it-cht-" + run}}) {
            Bundle b = raw.search().forResource(Patient.class)
                .where(Patient.IDENTIFIER.exactly().systemAndCode(id[0], id[1]))
                .cacheControl(new ca.uhn.fhir.rest.api.CacheControlDirective().setNoCache(true))
                .returnBundle(Bundle.class).execute();
            b.getEntry().forEach(e -> raw.delete()
                .resourceById(e.getResource().getIdElement().toUnqualifiedVersionless()).execute());
        }
    }

    @BeforeEach
    void setUp() {
        base = System.getenv("SB_HAPI_URL");
        Assumptions.assumeTrue(base != null && !base.isBlank(), "SB_HAPI_URL not set; skipping live HAPI test");
        FHIRClientService client = new FHIRClientService();
        client.configure(base);
        upserter = new PatientUpserter(new ResilientFHIRClient(client, new CircuitBreaker("it"), new RetryPolicy("it")));
        ucsTransformer = new UCSToFHIRTransformer(new UCSClientValidator(), new FHIRValidator(), mock(FHIRToUCSTransformer.class));
        FhirContext ctx = FhirContext.forR4();
        ctx.getRestfulClientFactory().setServerValidationMode(ServerValidationModeEnum.NEVER);
        raw = ctx.newRestfulGenericClient(base);
    }

    private int total(String system, String value) {
        Bundle b = raw.search().forResource(Patient.class)
            .where(Patient.IDENTIFIER.exactly().systemAndCode(system, value))
            .cacheControl(new ca.uhn.fhir.rest.api.CacheControlDirective().setNoCache(true))
            .returnBundle(Bundle.class).execute();
        return b.getEntry().size();
    }

    private Patient only(String system, String value) {
        Bundle b = raw.search().forResource(Patient.class)
            .where(Patient.IDENTIFIER.exactly().systemAndCode(system, value))
            .cacheControl(new ca.uhn.fhir.rest.api.CacheControlDirective().setNoCache(true))
            .returnBundle(Bundle.class).execute();
        assertEquals(1, b.getEntry().size());
        return (Patient) b.getEntryFirstRep().getResource();
    }

    private UCSClient ucsClient(String baseEntityId, Map<String, String> attributes) {
        UCSClient c = new UCSClient();
        c.setBaseEntityId(baseEntityId);
        c.setType("Client");
        c.setIdentifiers(new HashMap<>(Map.of("opensrp_id", "OSRP-" + run)));
        c.setAttributes(new HashMap<>(attributes));
        c.setFirstName("UcsTyped");
        c.setLastName("DemoLast");
        c.setGender("Female");
        c.setBirthdate("1985-01-01T00:00:00.000+0300");
        return c;
    }

    private PatientUpserter.Result ingestUcs(UCSClient c) throws Exception {
        Patient p = (Patient) ucsTransformer.transformUCSToFHIR(c).getResource();
        Identifier key = PatientKeys.upsertKey(p).orElseThrow();
        return upserter.upsert(key.getSystem(), key.getValue(), p);
    }

    /** What the CHT side (WP3) writes for Amina: CHT uuid, health card, head's phone. */
    private Patient chtAmina(String chtUuid, String card) {
        Patient p = new Patient();
        p.addIdentifier().setSystem(FHIRIdentifierSystems.CHT_UUID).setValue(chtUuid);
        p.addIdentifier().setSystem(FHIRIdentifierSystems.HEALTH_CARD).setValue(card);
        p.addName().setFamily("DemoFamily").addGiven("Amina");
        p.setGender(Enumerations.AdministrativeGender.FEMALE);
        p.addTelecom().setSystem(ContactPoint.ContactPointSystem.PHONE).setValue("+255777000001");
        return Provenance.stamp(p, Origin.CHT); // as the CHT transformer does (WP2)
    }

    /**
     * T3.7 found that HAPI rejected every real CHT person (HTTP 400): the person pointed at its
     * household as "Organization/<uuid>", which is not in FHIR. Only a live server checks this.
     */
    @Test
    void chtPersonWithAHouseholdIsStored() throws Exception {
        String chtUuid = "it-cht-" + run;
        com.smartbridge.core.model.cht.CHTContact c = new com.smartbridge.core.model.cht.CHTContact();
        c.setId(chtUuid);
        c.setType("person");
        c.setName("Amina DemoFamily");
        c.setSex("female");
        com.smartbridge.core.model.cht.CHTContact.CHTParentRef household =
            new com.smartbridge.core.model.cht.CHTContact.CHTParentRef();
        household.setId("it-household-" + run);
        c.setParent(household);
        Patient p = new com.smartbridge.core.transformation.CHTToFHIRPersonTransformer().transform(c).getResource();

        PatientUpserter.Result r = upserter.upsert(FHIRIdentifierSystems.CHT_UUID, chtUuid, p);

        assertEquals(PatientUpserter.Outcome.CREATED, r.outcome());
        Patient stored = only(FHIRIdentifierSystems.CHT_UUID, chtUuid);
        assertEquals("it-household-" + run, stored.getManagingOrganization().getIdentifier().getValue());
        assertEquals(java.util.Set.of(Origin.CHT), Provenance.origins(stored), "stamped by the real CHT transformer");
        assertEquals(Origin.CHT, Provenance.writtenBy(stored).orElseThrow());
    }

    @Test
    void sameUcsClientTwiceIsOnePatient() throws Exception {
        String beid = "it-ucs-" + run;
        PatientUpserter.Result first = ingestUcs(ucsClient(beid, Map.of()));
        PatientUpserter.Result second = ingestUcs(ucsClient(beid, Map.of()));

        assertEquals(PatientUpserter.Outcome.CREATED, first.outcome());
        assertEquals(PatientUpserter.Outcome.UNCHANGED, second.outcome());
        assertEquals(first.patientId(), second.patientId());
        assertEquals(1, total(FHIRIdentifierSystems.BASE_ENTITY_ID, beid));
    }

    @Test
    void chtThenLinkedUcsIsOnePatientFoundByEveryIdentifier() throws Exception {
        String chtUuid = "it-cht-" + run;
        String card = "1" + String.format("%011d", Math.abs(run.hashCode()) % 100_000_000_000L);
        String beid = "it-ucs-linked-" + run;

        PatientUpserter.Result cht = upserter.upsert(FHIRIdentifierSystems.CHT_UUID, chtUuid, chtAmina(chtUuid, card));
        PatientUpserter.Result ucs = ingestUcs(ucsClient(beid, Map.of(
            "cht_patient_id", chtUuid, "health_card_number", card, "phone_number", "0777 000 001")));

        assertEquals(PatientUpserter.Outcome.CREATED, cht.outcome());
        assertEquals(PatientUpserter.Outcome.UPDATED, ucs.outcome());
        assertEquals(cht.patientId(), ucs.patientId(), "the UCS visitor must land on Amina's Patient");

        for (String[] id : new String[][]{
            {FHIRIdentifierSystems.CHT_UUID, chtUuid},
            {FHIRIdentifierSystems.BASE_ENTITY_ID, beid},
            {FHIRIdentifierSystems.HEALTH_CARD, card}}) {
            assertEquals(1, total(id[0], id[1]), "total=1 by " + id[0]);
            assertEquals(cht.patientId(), only(id[0], id[1]).getIdElement().getIdPart());
        }

        Patient amina = only(FHIRIdentifierSystems.CHT_UUID, chtUuid);
        assertEquals("Amina", amina.getNameFirstRep().getGivenAsSingleString(), "CHT keeps the demographics (D2)");
        assertEquals(1, amina.getTelecom().size(), "the same phone in two formats is one phone");
        String versionAfterLink = amina.getMeta().getVersionId();
        // T2.5: the origin tags survive the server, and the linked Patient carries both systems.
        assertEquals(java.util.EnumSet.of(Origin.CHT, Origin.UCS), Provenance.origins(amina));
        assertEquals(Origin.UCS, Provenance.writtenBy(amina).orElseThrow(), "the UCS link wrote this version");
        System.out.println("MERGED_AMINA   origins " + Provenance.origins(amina) + " | meta.source as stored: " + amina.getMeta().getSource());
        // Shown by docs/specs/verify-wp1.sh (demo data only; the Patient is deleted after the test).
        System.out.println("MERGED_AMINA Patient/" + amina.getIdElement().getIdPart() + " version " + versionAfterLink);
        amina.getIdentifier().forEach(i ->
            System.out.println("MERGED_AMINA   id    " + i.getSystem().replaceAll(".*[/:]", "") + " = " + i.getValue()));
        System.out.println("MERGED_AMINA   name  " + amina.getNameFirstRep().getNameAsSingleString());
        amina.getTelecom().forEach(t -> System.out.println("MERGED_AMINA   phone " + t.getValue()));

        // Re-running both legs changes nothing.
        assertEquals(PatientUpserter.Outcome.UNCHANGED,
            upserter.upsert(FHIRIdentifierSystems.CHT_UUID, chtUuid, chtAmina(chtUuid, card)).outcome());
        assertEquals(PatientUpserter.Outcome.UNCHANGED, ingestUcs(ucsClient(beid, Map.of(
            "cht_patient_id", chtUuid, "health_card_number", card, "phone_number", "0777 000 001"))).outcome());
        assertEquals(versionAfterLink, only(FHIRIdentifierSystems.CHT_UUID, chtUuid).getMeta().getVersionId());
        assertEquals(1, total(FHIRIdentifierSystems.CHT_UUID, chtUuid));
    }
}
