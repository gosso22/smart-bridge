package com.smartbridge.core.transformation;

import com.smartbridge.core.model.fhir.FHIRIdentifierSystems;
import com.smartbridge.core.model.ucs.UCSClient;
import com.smartbridge.core.validation.FHIRValidator;
import com.smartbridge.core.validation.UCSClientValidator;
import org.hl7.fhir.r4.model.ContactPoint;
import org.hl7.fhir.r4.model.Patient;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** T1.5 (transformer side): the cross-region link and the phones reach the Patient. */
class UCSToFHIRLinkTest {

    private final UCSToFHIRTransformer transformer = new UCSToFHIRTransformer(
        new UCSClientValidator(), new FHIRValidator(), mock(FHIRToUCSTransformer.class));

    private static UCSClient visitor(Map<String, String> identifiers, Map<String, String> attributes) {
        UCSClient c = new UCSClient();
        c.setBaseEntityId("base-entity-001");
        c.setType("Client");
        c.setIdentifiers(new HashMap<>(identifiers));
        c.setAttributes(new HashMap<>(attributes));
        c.setFirstName("DemoFirst");
        c.setLastName("DemoLast");
        c.setGender("Female");
        c.setBirthdate("1985-01-01T00:00:00.000+0300");
        return c;
    }

    private Patient transform(UCSClient c) throws Exception {
        return (Patient) transformer.transformUCSToFHIR(c).getResource();
    }

    private static String value(Patient p, String system) {
        return p.getIdentifier().stream().filter(i -> system.equals(i.getSystem()))
            .map(i -> i.getValue()).findFirst().orElse(null);
    }

    @Test
    void chtLinkAndHealthCardAsIdentifiers() throws Exception {
        Patient p = transform(visitor(
            Map.of("opensrp_id", "OPENSRP-1", "cht_patient_id", "cht-uuid-1", "health_card_number", "100000000001"),
            Map.of()));
        assertEquals("cht-uuid-1", value(p, FHIRIdentifierSystems.CHT_UUID));
        assertEquals("100000000001", value(p, FHIRIdentifierSystems.HEALTH_CARD));
        assertEquals("base-entity-001", value(p, FHIRIdentifierSystems.BASE_ENTITY_ID));
    }

    @Test
    void chtLinkAndHealthCardAsAttributes() throws Exception {
        Patient p = transform(visitor(Map.of("opensrp_id", "OPENSRP-1"),
            Map.of("cht_patient_id", " cht-uuid-1 ", "health_card_number", "100000000001")));
        assertEquals("cht-uuid-1", value(p, FHIRIdentifierSystems.CHT_UUID));
        assertEquals("100000000001", value(p, FHIRIdentifierSystems.HEALTH_CARD));
    }

    @Test
    void noLinkMeansNoChtIdentifier() throws Exception {
        Patient p = transform(visitor(Map.of("opensrp_id", "OPENSRP-1"), Map.of("cht_patient_id", "")));
        assertNull(value(p, FHIRIdentifierSystems.CHT_UUID));
        assertNull(value(p, FHIRIdentifierSystems.HEALTH_CARD));
    }

    @Test
    void phonesAreStoredInE164WithoutDuplicates() throws Exception {
        Patient p = transform(visitor(Map.of("opensrp_id", "OPENSRP-1"),
            Map.of("phone_number", "0777 000 001", "other_phone_number", "+255777000001")));
        assertEquals(List.of("+255777000001"),
            p.getTelecom().stream().map(ContactPoint::getValue).toList());
    }

    @Test
    void invalidPhoneIsDroppedNotFatal() throws Exception {
        Patient p = transform(visitor(Map.of("opensrp_id", "OPENSRP-1"), Map.of("phone_number", "12")));
        assertTrue(p.getTelecom().isEmpty());
    }
}
