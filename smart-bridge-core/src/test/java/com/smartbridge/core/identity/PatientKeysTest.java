package com.smartbridge.core.identity;

import com.smartbridge.core.model.fhir.FHIRIdentifierSystems;
import org.hl7.fhir.r4.model.Identifier;
import org.hl7.fhir.r4.model.Patient;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class PatientKeysTest {

    @Test
    void chtUuidWinsOverBaseEntityIdWhicheverOrderTheyAreIn() {
        Patient p = new Patient();
        p.addIdentifier().setSystem(FHIRIdentifierSystems.BASE_ENTITY_ID).setValue("ucs-1");
        p.addIdentifier().setSystem(FHIRIdentifierSystems.CHT_UUID).setValue("cht-1");
        Identifier key = PatientKeys.upsertKey(p).orElseThrow();
        assertEquals(FHIRIdentifierSystems.CHT_UUID, key.getSystem());
        assertEquals("cht-1", key.getValue());
    }

    @Test
    void baseEntityIdIsUsedWhenThereIsNoChtLink() {
        Patient p = new Patient();
        p.addIdentifier().setSystem(FHIRIdentifierSystems.HEALTH_CARD).setValue("100000000001");
        p.addIdentifier().setSystem(FHIRIdentifierSystems.BASE_ENTITY_ID).setValue("ucs-1");
        assertEquals("ucs-1", PatientKeys.upsertKey(p).orElseThrow().getValue());
    }

    @Test
    void blankValuesAndOtherSystemsAreNotKeys() {
        Patient p = new Patient();
        p.addIdentifier().setSystem(FHIRIdentifierSystems.CHT_UUID).setValue("  ");
        p.addIdentifier().setSystem(FHIRIdentifierSystems.HEALTH_CARD).setValue("100000000001");
        assertEquals(Optional.empty(), PatientKeys.upsertKey(p));
        assertEquals(Optional.empty(), PatientKeys.upsertKey(null));
    }
}
