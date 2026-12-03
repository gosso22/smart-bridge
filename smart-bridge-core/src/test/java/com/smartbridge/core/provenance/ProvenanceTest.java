package com.smartbridge.core.provenance;

import com.smartbridge.core.identity.PatientMerger;
import com.smartbridge.core.model.cht.CHTContact;
import com.smartbridge.core.model.cht.CHTPlace;
import com.smartbridge.core.model.fhir.FHIRResourceWrapper;
import com.smartbridge.core.model.ucs.UCSClient;
import com.smartbridge.core.transformation.CHTToFHIRPersonTransformer;
import com.smartbridge.core.transformation.CHTToFHIRPlaceTransformer;
import com.smartbridge.core.transformation.FHIRToUCSTransformer;
import com.smartbridge.core.transformation.UCSToFHIRTransformer;
import com.smartbridge.core.validation.FHIRValidator;
import com.smartbridge.core.validation.UCSClientValidator;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import org.hl7.fhir.r4.model.Patient;
import org.hl7.fhir.r4.model.Resource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** WP2: origin tags, meta.source, the outbound guard, and stamping at ingest. */
class ProvenanceTest {

    // ==================== T2.1 Provenance helper ====================

    @Test
    void stampTwiceGivesOneTag() {
        Patient p = Provenance.stamp(Provenance.stamp(new Patient(), Origin.CHT), Origin.CHT);
        assertEquals(1, p.getMeta().getTag().size());
        assertEquals(Provenance.TAG_SYSTEM, p.getMeta().getTagFirstRep().getSystem());
        assertEquals("cht", p.getMeta().getTagFirstRep().getCode());
        assertEquals("urn:dtree:smart-bridge:cht", p.getMeta().getSource());
    }

    @Test
    void originsReadsOnlyOurTagSystem() {
        Patient p = Provenance.stamp(new Patient(), Origin.UCS);
        p.getMeta().addTag("http://other.example/tags", "cht", null); // someone else's tag
        p.getMeta().addTag(Provenance.TAG_SYSTEM, "unknown-system", null);
        assertEquals(EnumSet.of(Origin.UCS), Provenance.origins(p));
        assertTrue(Provenance.origins(new Patient()).isEmpty());
    }

    @Test
    void writtenByIgnoresARequestIdAfterHash() {
        Patient p = new Patient();
        p.getMeta().setSource("urn:dtree:smart-bridge:cht#Xk2abc9");
        assertEquals(Origin.CHT, Provenance.writtenBy(p).orElseThrow());
        p.getMeta().setSource("http://somewhere.else#x");
        assertTrue(Provenance.writtenBy(p).isEmpty());
        assertTrue(Provenance.writtenBy(new Patient()).isEmpty());
    }

    // ==================== T2.4 Outbound guard (D4) ====================

    @ParameterizedTest(name = "origins [{0}] -> {1}: {2}")
    @CsvSource({
        "cht,     CHT, false",
        "cht,     UCS, true",
        "ucs,     UCS, false",
        "ucs,     CHT, true",
        "cht+ucs, CHT, false",
        "cht+ucs, UCS, false",
        "none,    CHT, false",
        "none,    UCS, false",
    })
    void guardNeverSendsARecordBackToAContributor(String origins, Origin target, boolean allowed) {
        Patient p = new Patient();
        for (String code : origins.split("\\+")) {
            Origin.fromCode(code).ifPresent(o -> Provenance.stamp(p, o));
        }
        assertEquals(allowed, OutboundGuard.mayWrite(p, target), OutboundGuard.reason(p, target));
    }

    @Test
    void guardRefusesNullsWithoutThrowing() {
        assertFalse(OutboundGuard.mayWrite(null, Origin.CHT));
        assertFalse(OutboundGuard.mayWrite(new Patient(), null));
    }

    // ==================== T2.2 Stamped at ingest ====================

    @Test
    void wrapperStampsCHTAndUCSButNotFHIR() {
        assertEquals(Set.of(Origin.CHT), Provenance.origins(FHIRResourceWrapper.forPatient(new Patient(), "CHT", "x").getResource()));
        assertEquals(Set.of(Origin.UCS), Provenance.origins(FHIRResourceWrapper.forPatient(new Patient(), "UCS", "x").getResource()));
        Patient fromServer = new Patient();
        assertTrue(Provenance.origins(FHIRResourceWrapper.forPatient(fromServer, "FHIR", "x").getResource()).isEmpty());
        assertFalse(fromServer.getMeta().hasSource(), "a record read back from FHIR is never re-stamped");
    }

    @Test
    void chtPersonTransformerStampsCHT() throws Exception {
        CHTContact c = new CHTContact();
        c.setId("cht-1");
        c.setType("person");
        c.setName("Amina DemoFamily");
        c.setSex("female");
        Patient p = new CHTToFHIRPersonTransformer().transform(c).getResource();
        assertEquals(Set.of(Origin.CHT), Provenance.origins(p));
        assertEquals(Origin.CHT, Provenance.writtenBy(p).orElseThrow());
    }

    @Test
    void chtPlaceTransformerStampsEveryResourceCHT() throws Exception {
        CHTPlace place = new CHTPlace();
        place.setId("place-1");
        place.setName("Demo Household");
        place.setType("clinic");
        List<? extends FHIRResourceWrapper<? extends Resource>> out = new CHTToFHIRPlaceTransformer().transform(place);
        assertFalse(out.isEmpty());
        out.forEach(w -> assertEquals(Set.of(Origin.CHT), Provenance.origins(w.getResource()), w.getResourceType().name()));
    }

    @Test
    void ucsTransformerStampsUCS() throws Exception {
        UCSClient c = new UCSClient();
        c.setBaseEntityId("ucs-1");
        c.setType("Client");
        c.setIdentifiers(new HashMap<>(Map.of("opensrp_id", "OSRP-1")));
        c.setAttributes(new HashMap<>());
        c.setFirstName("UcsTyped");
        c.setLastName("DemoLast");
        c.setGender("Female");
        c.setBirthdate("1985-01-01T00:00:00.000+0300");
        Patient p = (Patient) new UCSToFHIRTransformer(new UCSClientValidator(), new FHIRValidator(),
            mock(FHIRToUCSTransformer.class)).transformUCSToFHIR(c).getResource();
        assertEquals(Set.of(Origin.UCS), Provenance.origins(p));
    }

    // ==================== T2.3 Merge ====================

    private static Patient cht() {
        Patient p = Provenance.stamp(new Patient(), Origin.CHT);
        p.addIdentifier().setSystem("urn:test:cht").setValue("c1");
        p.addName().setFamily("DemoFamily").addGiven("Amina");
        return p;
    }

    private static Patient ucs() {
        Patient p = Provenance.stamp(new Patient(), Origin.UCS);
        p.addIdentifier().setSystem("urn:test:ucs").setValue("u1");
        return p;
    }

    @Test
    void linkedPatientCarriesBothOriginsAndTheLastWriter() {
        Patient merged = PatientMerger.merge(cht(), ucs());
        assertEquals(EnumSet.of(Origin.CHT, Origin.UCS), Provenance.origins(merged));
        assertEquals(Origin.UCS, Provenance.writtenBy(merged).orElseThrow(), "the UCS link changed it");
    }

    @Test
    void reSyncFromTheOtherSystemChangesNothing() {
        Patient linked = PatientMerger.merge(cht(), ucs()); // last written by UCS
        Patient again = PatientMerger.merge(linked, cht()); // CHT re-sync of the same person
        assertFalse(PatientMerger.adds(linked, again), "only meta.source would differ: not a new version");
        assertEquals(Origin.UCS, Provenance.writtenBy(again).orElseThrow());
    }

    @Property(tries = 50)
    void reMergingEitherSourceNeverAddsAVersion(@ForAll @IntRange(min = 1, max = 6) int rounds) {
        Patient current = PatientMerger.merge(cht(), ucs());
        for (int i = 0; i < rounds; i++) {
            Patient next = PatientMerger.merge(current, i % 2 == 0 ? cht() : ucs());
            assertFalse(PatientMerger.adds(current, next), "round " + i);
            current = next;
        }
    }
}
