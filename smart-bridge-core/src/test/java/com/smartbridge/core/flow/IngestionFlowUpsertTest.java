package com.smartbridge.core.flow;

import ca.uhn.fhir.rest.api.MethodOutcome;
import com.smartbridge.core.audit.AuditLogger;
import com.smartbridge.core.client.FHIRClientService;
import com.smartbridge.core.model.fhir.FHIRIdentifierSystems;
import com.smartbridge.core.model.fhir.FHIRResourceWrapper;
import com.smartbridge.core.model.ucs.UCSClient;
import com.smartbridge.core.queue.MessageProducerService;
import com.smartbridge.core.resilience.ResilientFHIRClient;
import com.smartbridge.core.transformation.ConcurrentTransformationService;
import com.smartbridge.core.transformation.UCSToFHIRTransformer;
import com.smartbridge.core.validation.UCSClientValidator;
import org.hl7.fhir.r4.model.IdType;
import org.hl7.fhir.r4.model.Patient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** T1.5 + T1.7: UCS ingestion writes through the upsert, keyed by the link rule. */
class IngestionFlowUpsertTest {

    private UCSClientValidator validator;
    private UCSToFHIRTransformer transformer;
    private ResilientFHIRClient fhir;
    private FHIRClientService fhirClient;
    private AuditLogger audit;
    private IngestionFlowService flow;

    @BeforeEach
    void setUp() {
        validator = mock(UCSClientValidator.class);
        transformer = mock(UCSToFHIRTransformer.class);
        fhir = mock(ResilientFHIRClient.class);
        fhirClient = mock(FHIRClientService.class);
        audit = mock(AuditLogger.class);
        flow = new IngestionFlowService(validator, transformer, fhir, fhirClient,
            mock(MessageProducerService.class), audit, mock(ConcurrentTransformationService.class),
            mock(Executor.class));
        when(validator.validate(any())).thenReturn(UCSClientValidator.ValidationResult.valid());
    }

    private void transformsTo(Patient p) throws Exception {
        when(transformer.transformUCSToFHIR(any())).thenReturn((FHIRResourceWrapper) FHIRResourceWrapper.forPatient(p, "UCS", "x"));
    }

    private static Patient ucsPatient(boolean linkedToCht) {
        Patient p = new Patient();
        p.addIdentifier().setSystem(FHIRIdentifierSystems.BASE_ENTITY_ID).setValue("ucs-1");
        if (linkedToCht) {
            p.addIdentifier().setSystem(FHIRIdentifierSystems.CHT_UUID).setValue("cht-1");
        }
        p.addName().addGiven("Amina");
        return p;
    }

    private static UCSClient client() {
        UCSClient c = new UCSClient();
        c.setBaseEntityId("ucs-1");
        return c;
    }

    @Test
    void unlinkedClientIsKeyedOnBaseEntityId() throws Exception {
        transformsTo(ucsPatient(false));
        when(fhir.createPatient(any())).thenReturn(new MethodOutcome(new IdType("Patient", "1", "1")));

        assertTrue(flow.processIngestion(client()).isSuccess());

        verify(fhir).searchPatientsByIdentifier(FHIRIdentifierSystems.BASE_ENTITY_ID, "ucs-1");
        verify(audit).logFHIROperation(eq("CREATE"), eq("Patient"), eq("1"), any(), eq(true), anyString());
    }

    @Test
    void linkedClientLandsOnTheExistingChtPatient() throws Exception {
        transformsTo(ucsPatient(true));
        Patient amina = new Patient();
        amina.setId(new IdType("Patient", "9", "2"));
        amina.getMeta().setVersionId("2");
        amina.addIdentifier().setSystem(FHIRIdentifierSystems.CHT_UUID).setValue("cht-1");
        amina.addName().addGiven("Amina");
        when(fhir.searchPatientsByIdentifier(FHIRIdentifierSystems.CHT_UUID, "cht-1")).thenReturn(List.of(amina));

        IngestionFlowService.IngestionFlowResult r = flow.processIngestion(client());

        assertTrue(r.isSuccess());
        assertEquals("9", r.getFhirResourceId());
        verify(fhir, never()).createPatient(any());
        verify(fhir).updatePatientIfMatch(argThat(p -> p.getIdentifier().stream()
            .anyMatch(i -> FHIRIdentifierSystems.BASE_ENTITY_ID.equals(i.getSystem()))), eq("2"));
        verify(audit).logFHIROperation(eq("UPDATE"), eq("Patient"), eq("9"), any(), eq(true), anyString());
    }

    @Test
    void resyncOfAnUnchangedClientWritesNothing() throws Exception {
        Patient p = ucsPatient(false);
        transformsTo(p);
        Patient onServer = p.copy();
        onServer.setId(new IdType("Patient", "1", "1"));
        onServer.getMeta().setVersionId("1");
        when(fhir.searchPatientsByIdentifier(anyString(), anyString())).thenReturn(List.of(onServer));

        assertTrue(flow.processIngestion(client()).isSuccess());

        verify(fhir, never()).createPatient(any());
        verify(fhir, never()).updatePatientIfMatch(any(), anyString());
        verify(audit).logFHIROperation(eq("UNCHANGED"), eq("Patient"), eq("1"), any(), eq(true), anyString());
    }

    @Test
    void patientWithNoIdentityMakesNoFhirCall() throws Exception {
        Patient anonymous = new Patient();
        anonymous.addName().addGiven("Nobody");
        transformsTo(anonymous);

        IngestionFlowService.IngestionFlowResult r = flow.processIngestion(client());

        assertFalse(r.isSuccess());
        assertTrue(r.getErrorMessage().contains("no identity"), r.getErrorMessage());
        verifyNoInteractions(fhir);
    }
}
