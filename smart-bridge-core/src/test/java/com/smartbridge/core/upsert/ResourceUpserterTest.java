package com.smartbridge.core.upsert;

import ca.uhn.fhir.rest.api.MethodOutcome;
import com.smartbridge.core.client.DuplicateResourceException;
import com.smartbridge.core.client.VersionConflictException;
import com.smartbridge.core.identity.PatientUpserter.Outcome;
import com.smartbridge.core.provenance.Origin;
import com.smartbridge.core.provenance.Provenance;
import com.smartbridge.core.resilience.ResilientFHIRClient;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import org.hl7.fhir.r4.model.Condition;
import org.hl7.fhir.r4.model.IdType;
import org.hl7.fhir.r4.model.Observation;
import org.hl7.fhir.r4.model.Patient;
import org.hl7.fhir.r4.model.Quantity;
import org.hl7.fhir.r4.model.Resource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.EnumSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** T6.3: the upsert for clinical resources built from UCS events. */
class ResourceUpserterTest {

    private static final String SYS = "urn:test:ucs:form-submission-id";
    private static final String KEY = "fs-1:waist";

    private ResilientFHIRClient fhir;
    private ResourceUpserter upserter;

    @BeforeEach
    void setUp() {
        fhir = mock(ResilientFHIRClient.class);
        upserter = new ResourceUpserter(fhir);
    }

    private static Observation waist(int cm) {
        Observation o = new Observation();
        o.addIdentifier().setSystem(SYS).setValue(KEY);
        o.setStatus(Observation.ObservationStatus.FINAL);
        o.getCode().addCoding().setSystem("http://loinc.org").setCode("8280-0");
        o.setValue(new Quantity().setValue(cm).setUnit("cm"));
        return Provenance.stamp(o, Origin.UCS);
    }

    /** What the server hands back: the same content plus id, version, last-updated and a request id on the source. */
    private static Observation stored(Observation o, String version) {
        Observation s = o.copy();
        s.setId(new IdType("Observation", "7", version));
        s.getMeta().setVersionId(version);
        s.getMeta().setLastUpdated(new java.util.Date());
        s.getMeta().setSource(o.getMeta().getSource() + "#req" + version);
        return s;
    }

    private static MethodOutcome created(String id) {
        return new MethodOutcome().setId(new IdType("Observation", id, "1"));
    }

    @Test
    void noMatchCreates() throws Exception {
        when(fhir.searchByIdentifier(Observation.class, SYS, KEY)).thenReturn(List.of());
        when(fhir.create(any())).thenReturn(created("7"));
        assertEquals(new ResourceUpserter.Result("7", Outcome.CREATED), upserter.upsert(SYS, KEY, waist(98)));
        verify(fhir, never()).updateIfMatch(any(), any());
    }

    @Test
    void theSameEventAgainChangesNothing() throws Exception {
        when(fhir.searchByIdentifier(Observation.class, SYS, KEY)).thenReturn(List.of(stored(waist(98), "1")));
        assertEquals(Outcome.UNCHANGED, upserter.upsert(SYS, KEY, waist(98)).outcome());
        verify(fhir, never()).updateIfMatch(any(), any());
        verify(fhir, never()).create(any());
    }

    @Test
    void aChangedValueUpdatesTheSameResourceWithIfMatch() throws Exception {
        when(fhir.searchByIdentifier(Observation.class, SYS, KEY)).thenReturn(List.of(stored(waist(98), "3")));
        ArgumentCaptor<Resource> sent = ArgumentCaptor.forClass(Resource.class);
        assertEquals(Outcome.UPDATED, upserter.upsert(SYS, KEY, waist(101)).outcome());
        verify(fhir).updateIfMatch(sent.capture(), eq("3"));
        Observation o = (Observation) sent.getValue();
        assertEquals("7", o.getIdElement().getIdPart());
        assertEquals(101, o.getValueQuantity().getValue().intValue());
    }

    @Test
    void twoMatchesIsADuplicateAndNothingIsWritten() throws Exception {
        when(fhir.searchByIdentifier(Observation.class, SYS, KEY)).thenReturn(List.of(stored(waist(98), "1"), stored(waist(98), "1")));
        assertThrows(DuplicateResourceException.class, () -> upserter.upsert(SYS, KEY, waist(98)));
        verify(fhir, never()).create(any());
        verify(fhir, never()).updateIfMatch(any(), any());
    }

    @Test
    void aVersionConflictReadsAgainAndRetries() throws Exception {
        when(fhir.searchByIdentifier(Observation.class, SYS, KEY))
            .thenReturn(List.of(stored(waist(98), "1")))
            .thenReturn(List.of(stored(waist(99), "2")));
        when(fhir.updateIfMatch(any(), eq("1"))).thenThrow(new VersionConflictException("Observation/7", null));
        assertEquals(Outcome.UPDATED, upserter.upsert(SYS, KEY, waist(101)).outcome());
        verify(fhir).updateIfMatch(any(), eq("2"));
    }

    @Test
    void theKeyMustBeOnTheResourceAndNotBlank() {
        Observation noKey = waist(98);
        noKey.getIdentifier().clear();
        assertThrows(IllegalArgumentException.class, () -> upserter.upsert(SYS, KEY, noKey));
        assertThrows(IllegalArgumentException.class, () -> upserter.upsert(" ", KEY, waist(98)));
        assertThrows(IllegalArgumentException.class, () -> upserter.upsert(SYS, null, waist(98)));
    }

    @Test
    void patientsAreNotUpsertedHere() {
        Patient p = new Patient();
        assertThrows(IllegalArgumentException.class, () -> upserter.upsert(SYS, KEY, p));
    }

    @Test
    void originTagsAreAUnionAndSourceOnlyMovesWithAChange() {
        Condition existing = new Condition();
        existing.addIdentifier().setSystem(SYS).setValue("p1:dm");
        existing.setId(new IdType("Condition", "9", "1"));
        Provenance.stamp(existing, Origin.CHT);

        Condition sameFromUcs = existing.copy();
        sameFromUcs.setId((String) null);
        sameFromUcs.getMeta().getTag().clear();
        Provenance.stamp(sameFromUcs, Origin.UCS);

        Condition next = ResourceUpserter.next(existing, sameFromUcs);
        assertEquals(EnumSet.of(Origin.CHT, Origin.UCS), Provenance.origins(next));
        assertEquals(Origin.UCS, Provenance.writtenBy(next).orElseThrow(), "the new tag is a change, so UCS wrote it");

        Condition again = ResourceUpserter.next(next, sameFromUcs);
        assertTrue(ResourceUpserter.sameContent(next, again), "re-sending it changes nothing");
    }

    @Property(tries = 60)
    void reSendingTheSameEventNeverWrites(@ForAll @IntRange(min = 40, max = 200) int cm,
                                          @ForAll @IntRange(min = 1, max = 5) int times) throws Exception {
        ResilientFHIRClient client = mock(ResilientFHIRClient.class);
        ResourceUpserter u = new ResourceUpserter(client);
        when(client.searchByIdentifier(Observation.class, SYS, KEY)).thenReturn(List.of(stored(waist(cm), "1")));
        for (int i = 0; i < times; i++) {
            assertEquals(Outcome.UNCHANGED, u.upsert(SYS, KEY, waist(cm)).outcome());
        }
        verify(client, never()).updateIfMatch(any(), any());
    }
}
