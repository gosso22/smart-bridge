package com.smartbridge.core.identity;

import ca.uhn.fhir.rest.api.MethodOutcome;
import com.smartbridge.core.client.DuplicatePatientException;
import com.smartbridge.core.client.PatientVersionConflictException;
import com.smartbridge.core.model.fhir.FHIRIdentifierSystems;
import com.smartbridge.core.resilience.ResilientFHIRClient;
import org.hl7.fhir.r4.model.IdType;
import org.hl7.fhir.r4.model.Patient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class PatientUpserterTest {

    private static final String SYS = FHIRIdentifierSystems.CHT_UUID;
    private ResilientFHIRClient fhir;
    private PatientUpserter upserter;

    @BeforeEach
    void setUp() {
        fhir = mock(ResilientFHIRClient.class);
        upserter = new PatientUpserter(fhir);
    }

    private static Patient incoming(String value) {
        Patient p = new Patient();
        p.addIdentifier().setSystem(SYS).setValue(value);
        p.addName().addGiven("Amina");
        return p;
    }

    private static Patient onServer(String id, String version, String value) {
        Patient p = incoming(value);
        p.setId(new IdType("Patient", id, version));
        p.getMeta().setVersionId(version);
        return p;
    }

    @Test
    void noMatchCreatesWithoutAClientSuppliedId() throws Exception {
        when(fhir.searchPatientsByIdentifier(SYS, "u1")).thenReturn(List.of());
        when(fhir.createPatient(any())).thenReturn(new MethodOutcome(new IdType("Patient", "42", "1")));

        Patient in = incoming("u1");
        in.setId("Patient/should-be-dropped");
        PatientUpserter.Result r = upserter.upsert(SYS, "u1", in);

        assertEquals(new PatientUpserter.Result("42", PatientUpserter.Outcome.CREATED), r);
        ArgumentCaptor<Patient> sent = ArgumentCaptor.forClass(Patient.class);
        verify(fhir).createPatient(sent.capture());
        assertFalse(sent.getValue().getIdElement().hasIdPart());
        verify(fhir, never()).updatePatientIfMatch(any(), anyString());
    }

    @Test
    void oneMatchWithNewDataUpdatesWithTheReadVersion() throws Exception {
        when(fhir.searchPatientsByIdentifier(SYS, "u1")).thenReturn(List.of(onServer("7", "3", "u1")));
        Patient in = incoming("u1");
        in.addIdentifier().setSystem(FHIRIdentifierSystems.BASE_ENTITY_ID).setValue("ucs-1");

        PatientUpserter.Result r = upserter.upsert(SYS, "u1", in);

        assertEquals(new PatientUpserter.Result("7", PatientUpserter.Outcome.UPDATED), r);
        ArgumentCaptor<Patient> sent = ArgumentCaptor.forClass(Patient.class);
        verify(fhir).updatePatientIfMatch(sent.capture(), eq("3"));
        assertEquals(2, sent.getValue().getIdentifier().size());
        verify(fhir, never()).createPatient(any());
    }

    @Test
    void oneMatchWithNothingNewSendsNoWrite() throws Exception {
        when(fhir.searchPatientsByIdentifier(SYS, "u1")).thenReturn(List.of(onServer("7", "3", "u1")));

        PatientUpserter.Result r = upserter.upsert(SYS, "u1", incoming("u1"));

        assertEquals(PatientUpserter.Outcome.UNCHANGED, r.outcome());
        verify(fhir, never()).createPatient(any());
        verify(fhir, never()).updatePatientIfMatch(any(), anyString());
    }

    @Test
    void twoMatchesFailWithDuplicateAndWriteNothing() throws Exception {
        when(fhir.searchPatientsByIdentifier(SYS, "u1"))
            .thenReturn(List.of(onServer("7", "1", "u1"), onServer("8", "1", "u1")));

        DuplicatePatientException e = assertThrows(DuplicatePatientException.class,
            () -> upserter.upsert(SYS, "u1", incoming("u1")));

        assertEquals(2, e.getCount());
        assertFalse(e.getMessage().contains("u1"), "the identifier value must not appear in the message");
        verify(fhir, times(1)).searchPatientsByIdentifier(SYS, "u1");
        verify(fhir, never()).createPatient(any());
        verify(fhir, never()).updatePatientIfMatch(any(), anyString());
    }

    @Test
    void versionConflictRereadsAndMergesAgain() throws Exception {
        when(fhir.searchPatientsByIdentifier(SYS, "u1"))
            .thenReturn(List.of(onServer("7", "3", "u1")))
            .thenReturn(List.of(onServer("7", "4", "u1")));
        // The resilient client wraps exceptions; the upserter must still recognise the conflict.
        when(fhir.updatePatientIfMatch(any(), eq("3")))
            .thenThrow(new RuntimeException(new PatientVersionConflictException("7", null)));
        Patient in = incoming("u1");
        in.addIdentifier().setSystem(FHIRIdentifierSystems.BASE_ENTITY_ID).setValue("ucs-1");

        PatientUpserter.Result r = upserter.upsert(SYS, "u1", in);

        assertEquals(PatientUpserter.Outcome.UPDATED, r.outcome());
        verify(fhir).updatePatientIfMatch(any(), eq("4"));
    }

    @Test
    void persistentVersionConflictGivesUpAfterTheLimit() throws Exception {
        when(fhir.searchPatientsByIdentifier(SYS, "u1")).thenReturn(List.of(onServer("7", "3", "u1")));
        when(fhir.updatePatientIfMatch(any(), anyString()))
            .thenThrow(new PatientVersionConflictException("7", null));
        Patient in = incoming("u1");
        in.addIdentifier().setSystem(FHIRIdentifierSystems.BASE_ENTITY_ID).setValue("ucs-1");

        assertThrows(com.smartbridge.core.client.FHIRClientException.class, () -> upserter.upsert(SYS, "u1", in));
        verify(fhir, times(PatientUpserter.MAX_VERSION_RETRIES)).updatePatientIfMatch(any(), anyString());
    }

    @Test
    void otherWriteErrorsAreNotSwallowed() throws Exception {
        when(fhir.searchPatientsByIdentifier(SYS, "u1")).thenReturn(List.of(onServer("7", "3", "u1")));
        when(fhir.updatePatientIfMatch(any(), anyString())).thenThrow(new IllegalStateException("server down"));
        Patient in = incoming("u1");
        in.addIdentifier().setSystem(FHIRIdentifierSystems.BASE_ENTITY_ID).setValue("ucs-1");

        assertThrows(IllegalStateException.class, () -> upserter.upsert(SYS, "u1", in));
        verify(fhir, times(1)).updatePatientIfMatch(any(), anyString());
    }

    @Test
    void rejectsBadInputBeforeAnyServerCall() {
        assertThrows(IllegalArgumentException.class, () -> upserter.upsert(" ", "u1", incoming("u1")));
        assertThrows(IllegalArgumentException.class, () -> upserter.upsert(SYS, "", incoming("u1")));
        assertThrows(IllegalArgumentException.class, () -> upserter.upsert(SYS, "u1", null));
        assertThrows(IllegalArgumentException.class, () -> upserter.upsert(SYS, "u1", incoming("other")),
            "a Patient that does not carry its own key could never be found again");
        verifyNoInteractions(fhir);
    }
}
