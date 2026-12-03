package com.smartbridge.core.identity;

import com.smartbridge.core.model.fhir.FHIRIdentifierSystems;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.hl7.fhir.r4.model.ContactPoint;
import org.hl7.fhir.r4.model.Enumerations;
import org.hl7.fhir.r4.model.Patient;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class PatientMergerTest {

    private static Patient chtAmina() {
        Patient p = new Patient();
        p.setId("Patient/1");
        p.getMeta().setVersionId("1");
        p.addIdentifier().setSystem(FHIRIdentifierSystems.CHT_UUID).setValue("cht-uuid-1");
        p.addIdentifier().setSystem(FHIRIdentifierSystems.HEALTH_CARD).setValue("100000000001");
        p.addName().setFamily("DemoFamily").addGiven("Amina");
        p.setGender(Enumerations.AdministrativeGender.FEMALE);
        p.addTelecom().setSystem(ContactPoint.ContactPointSystem.PHONE).setValue("+255777123456");
        p.getMeta().addTag("http://smartbridge/source", "CHT", null);
        return p;
    }

    private static Patient ucsAmina() {
        Patient p = new Patient();
        p.addIdentifier().setSystem(FHIRIdentifierSystems.BASE_ENTITY_ID).setValue("ucs-base-1");
        p.addIdentifier().setSystem(FHIRIdentifierSystems.CHT_UUID).setValue("cht-uuid-1");
        p.addName().setFamily("Different").addGiven("Typed");
        p.setGender(Enumerations.AdministrativeGender.MALE);
        p.addTelecom().setSystem(ContactPoint.ContactPointSystem.PHONE).setValue("0777 123 456");
        p.addTelecom().setSystem(ContactPoint.ContactPointSystem.PHONE).setValue("+255655000111");
        p.getMeta().addTag("http://smartbridge/source", "UCS", null);
        return p;
    }

    @Test
    void secondSourceAddsIdentifiersAndPhonesButKeepsTheFirstSourcesDemographics() {
        Patient merged = PatientMerger.merge(chtAmina(), ucsAmina());

        assertEquals(Set.of("cht-uuid-1", "100000000001", "ucs-base-1"),
            merged.getIdentifier().stream().map(i -> i.getValue()).collect(Collectors.toSet()));
        assertEquals(3, merged.getIdentifier().size(), "the shared CHT uuid is not added twice");
        assertEquals("Amina", merged.getNameFirstRep().getGivenAsSingleString());
        assertEquals(Enumerations.AdministrativeGender.FEMALE, merged.getGender());
        assertEquals(List.of("+255777123456", "+255655000111"),
            merged.getTelecom().stream().map(ContactPoint::getValue).toList(),
            "the same phone in another format is not added again");
        assertEquals(Set.of("CHT", "UCS"),
            merged.getMeta().getTag().stream().map(c -> c.getCode()).collect(Collectors.toSet()));
        assertEquals("Patient/1", merged.getIdElement().getValue().replaceAll("/_history.*", ""));
    }

    @Test
    void demographicsAreFilledWhenTheExistingPatientHasNone() {
        Patient bare = new Patient();
        bare.addIdentifier().setSystem(FHIRIdentifierSystems.CHT_UUID).setValue("x");
        Patient merged = PatientMerger.merge(bare, ucsAmina());
        assertEquals("Typed", merged.getNameFirstRep().getGivenAsSingleString());
        assertEquals(Enumerations.AdministrativeGender.MALE, merged.getGender());
    }

    @Test
    void neitherArgumentIsModified() {
        Patient existing = chtAmina();
        Patient incoming = ucsAmina();
        Patient existingBefore = existing.copy();
        Patient incomingBefore = incoming.copy();
        PatientMerger.merge(existing, incoming);
        assertTrue(existing.equalsDeep(existingBefore));
        assertTrue(incoming.equalsDeep(incomingBefore));
    }

    @Test
    void mergingTheSamePatientAddsNothing() {
        Patient p = chtAmina();
        assertFalse(PatientMerger.adds(p, PatientMerger.merge(p, p.copy())));
        assertTrue(PatientMerger.adds(p, PatientMerger.merge(p, ucsAmina())));
    }

    // ---- properties ----------------------------------------------------------

    @Provide
    Arbitrary<Patient> patients() {
        Arbitrary<String> systems = Arbitraries.of(FHIRIdentifierSystems.CHT_UUID,
            FHIRIdentifierSystems.BASE_ENTITY_ID, FHIRIdentifierSystems.HEALTH_CARD);
        Arbitrary<String> values = Arbitraries.strings().alpha().numeric().ofMinLength(1).ofMaxLength(6);
        Arbitrary<List<String[]>> ids = Combinators.combine(systems, values).as((s, v) -> new String[]{s, v})
            .list().ofMaxSize(4);
        Arbitrary<List<String>> phones = Arbitraries.of("+255777123456", "0777123456", "+255655000111", "0712000000")
            .list().ofMaxSize(3);
        Arbitrary<String> given = Arbitraries.of("", "Amina", "Juma");
        return Combinators.combine(ids, phones, given).as((idList, phoneList, name) -> {
            Patient p = new Patient();
            idList.forEach(i -> p.addIdentifier().setSystem(i[0]).setValue(i[1]));
            phoneList.forEach(ph -> p.addTelecom().setSystem(ContactPoint.ContactPointSystem.PHONE).setValue(ph));
            if (!name.isEmpty()) {
                p.addName().addGiven(name);
            }
            return p;
        });
    }

    private static Set<String> idKeys(Patient p) {
        return p.getIdentifier().stream().map(i -> i.getSystem() + "|" + i.getValue()).collect(Collectors.toSet());
    }

    @Property
    void neverDropsAnIdentifierFromEitherSide(@ForAll("patients") Patient a, @ForAll("patients") Patient b) {
        Set<String> merged = idKeys(PatientMerger.merge(a, b));
        assertTrue(merged.containsAll(idKeys(a)));
        assertTrue(merged.containsAll(idKeys(b)));
    }

    @Property
    void isIdempotent(@ForAll("patients") Patient a, @ForAll("patients") Patient b) {
        Patient once = PatientMerger.merge(a, b);
        Patient twice = PatientMerger.merge(once, b);
        assertTrue(once.equalsDeep(twice), "merging the same incoming Patient twice changes nothing");
    }

    @Property
    void keepsTheExistingNameWheneverThereIsOne(@ForAll("patients") Patient a, @ForAll("patients") Patient b) {
        Patient merged = PatientMerger.merge(a, b);
        if (a.hasName()) {
            assertTrue(a.getName().get(0).equalsDeep(merged.getName().get(0)));
            assertEquals(a.getName().size(), merged.getName().size());
        }
    }
}
