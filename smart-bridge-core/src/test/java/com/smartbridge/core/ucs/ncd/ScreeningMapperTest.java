package com.smartbridge.core.ucs.ncd;

import ca.uhn.fhir.context.FhirContext;
import com.smartbridge.core.identity.PatientUpserter.Outcome;
import com.smartbridge.core.model.fhir.FHIRIdentifierSystems;
import com.smartbridge.core.provenance.Origin;
import com.smartbridge.core.provenance.Provenance;
import com.smartbridge.core.sync.event.BadEventException;
import com.smartbridge.core.ucs.event.UCSEvent;
import com.smartbridge.core.ucs.event.UCSFixtures;
import com.smartbridge.core.ucs.event.UCSObs;
import com.smartbridge.core.upsert.ResourceUpserter;
import org.hl7.fhir.r4.model.BooleanType;
import org.hl7.fhir.r4.model.Condition;
import org.hl7.fhir.r4.model.Encounter;
import org.hl7.fhir.r4.model.Observation;
import org.hl7.fhir.r4.model.Quantity;
import org.hl7.fhir.r4.model.Reference;
import org.hl7.fhir.r4.model.RiskAssessment;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** T6.5: a screening event becomes Encounter, Observations, RiskAssessment and self-reported Conditions. */
class ScreeningMapperTest {

    private static final Reference PATIENT = new Reference("Patient/41");
    private final ScreeningMapper mapper = new ScreeningMapper();

    private static List<String> keys(List<Keyed> out) {
        return out.stream().map(Keyed::value).toList();
    }

    private static <T> T resource(List<Keyed> out, String key, Class<T> type) {
        return type.cast(out.stream().filter(k -> k.value().equals(key)).findFirst().orElseThrow().resource());
    }

    private static UCSEvent withAnswer(UCSEvent e, String field, String... values) {
        List<UCSObs> obs = new ArrayList<>(e.getObs().stream().filter(o -> !o.getFormSubmissionField().equals(field)).toList());
        if (values.length > 0) {
            obs.add(new UCSObs(field, (Object[]) values));
        }
        e.setObs(obs);
        return e;
    }

    @Test
    void theReferredScreeningGivesHighRiskForBoth() throws Exception {
        UCSEvent e = UCSFixtures.event(UCSFixtures.SCREENING_REFERRED);
        String fs = e.getFormSubmissionId();
        List<Keyed> out = mapper.map(e, PATIENT);

        assertEquals(List.of(fs, fs + ":bp", fs + ":waist", fs + ":fhdm", fs + ":risk"), keys(out));
        Observation bp = resource(out, fs + ":bp", Observation.class);
        assertEquals("85354-9", bp.getCode().getCodingFirstRep().getCode());
        assertEquals(0, new BigDecimal("155").compareTo(((Quantity) bp.getComponent().get(0).getValue()).getValue()));
        assertEquals("8480-6", bp.getComponent().get(0).getCode().getCodingFirstRep().getCode());
        assertEquals(0, new BigDecimal("94").compareTo(((Quantity) bp.getComponent().get(1).getValue()).getValue()));
        assertEquals("mm[Hg]", ((Quantity) bp.getComponent().get(1).getValue()).getCode());
        assertEquals(0, new BigDecimal("98").compareTo(((Quantity) resource(out, fs + ":waist", Observation.class).getValue()).getValue()));
        assertTrue(((BooleanType) resource(out, fs + ":fhdm", Observation.class).getValue()).booleanValue());

        RiskAssessment r = resource(out, fs + ":risk", RiskAssessment.class);
        assertEquals("73211009", r.getPrediction().get(0).getOutcome().getCodingFirstRep().getCode());
        assertEquals(0, new BigDecimal("0.1777649586306419").compareTo(r.getPrediction().get(0).getProbabilityDecimalType().getValue()));
        assertEquals("high", r.getPrediction().get(0).getQualitativeRisk().getCodingFirstRep().getCode());
        assertEquals("38341003", r.getPrediction().get(1).getOutcome().getCodingFirstRep().getCode());
        assertEquals("high", r.getPrediction().get(1).getQualitativeRisk().getCodingFirstRep().getCode());
        assertEquals(3, r.getBasis().size());
        assertEquals(NcdRules.METHOD, r.getMethod().getText());

        Encounter enc = resource(out, fs, Encounter.class);
        assertEquals("2026-12-02T14:39:10+03:00", enc.getPeriod().getStartElement().getValueAsString());
        assertEquals("2026-12-02T14:40:50+03:00", enc.getPeriod().getEndElement().getValueAsString());
        assertEquals("2026-12-02T14:40:50+03:00", bp.getEffectiveDateTimeType().getValueAsString(), "clinical time is the form's end");
        assertEquals(fs, bp.getEncounter().getIdentifier().getValue());

        for (Keyed k : out) {
            assertEquals(java.util.Set.of(Origin.UCS), Provenance.origins(k.resource()), k.value());
            assertEquals("Patient/41", ((Reference) k.resource().getNamedProperty("subject").getValues().get(0)).getReference());
        }
    }

    @Test
    void theNormalScreeningGivesLowRiskForBoth() throws Exception {
        UCSEvent e = UCSFixtures.event(UCSFixtures.SCREENING_NORMAL);
        List<Keyed> out = mapper.map(e, PATIENT);
        RiskAssessment r = resource(out, e.getFormSubmissionId() + ":risk", RiskAssessment.class);
        assertEquals("low", r.getPrediction().get(0).getQualitativeRisk().getCodingFirstRep().getCode());
        assertEquals("low", r.getPrediction().get(1).getQualitativeRisk().getCodingFirstRep().getCode());
        assertFalse(((BooleanType) resource(out, e.getFormSubmissionId() + ":fhdm", Observation.class).getValue()).booleanValue());
        assertTrue(out.stream().noneMatch(k -> k.resource() instanceof Condition), "no condition without a diagnosis");
    }

    @Test
    void nothingOutsideTheAllowListReachesFhir() throws Exception {
        String json = FhirContext.forR4Cached().newJsonParser().encodeResourceToString(new org.hl7.fhir.r4.model.Bundle()
            .setEntry(mapper.map(UCSFixtures.event(UCSFixtures.SCREENING_REFERRED), PATIENT).stream()
                .map(k -> new org.hl7.fhir.r4.model.Bundle.BundleEntryComponent().setResource(k.resource())).toList()));
        for (String leak : List.of("treatment_supporter", "+2557", "demo-", "chw_referral_hf")) {
            assertFalse(json.contains(leak), "leaked " + leak);
        }
    }

    @Test
    void aDeclinedScreeningIsOnlyAnEncounterThatSaysSo() throws Exception {
        UCSEvent e = withAnswer(UCSFixtures.event(UCSFixtures.SCREENING_NORMAL), "agree_with_screening_procedure", "No");
        List<Keyed> out = mapper.map(e, PATIENT);
        assertEquals(List.of(e.getFormSubmissionId()), keys(out));
        assertEquals(ScreeningMapper.DECLINED, ((Encounter) out.get(0).resource()).getReasonCodeFirstRep().getText());
    }

    @Test
    void aClientAlreadyDiagnosedGetsAnUnconfirmedSelfReportedCondition() throws Exception {
        UCSEvent e = UCSFixtures.event(UCSFixtures.SCREENING_NORMAL);
        withAnswer(e, "diagnosed_hypertension", "Ndio");
        for (String f : List.of("systolic_bp", "diastolic_bp", "waist_circumference", "family_history_diabetes", "diabetes_risk_score_output")) {
            withAnswer(e, f);
        }
        List<Keyed> out = mapper.map(e, PATIENT);
        assertEquals(List.of(e.getFormSubmissionId(), "41:htn"), keys(out));
        Keyed k = out.get(1);
        assertEquals(FHIRIdentifierSystems.NCD_CONDITION, k.system());
        Condition c = (Condition) k.resource();
        assertEquals("38341003", c.getCode().getCodingFirstRep().getCode());
        assertEquals("unconfirmed", c.getVerificationStatus().getCodingFirstRep().getCode());
    }

    @Test
    void theCutoffsAreTheFormsOwn() {
        // rule/diabetes_hypertension_screening_relevance.yml: score > 0.09175944, systolic >= 140 or diastolic >= 90
        assertFalse(NcdRules.diabetesRiskHigh(new BigDecimal("0.09175944")), "the form uses > not >=");
        assertTrue(NcdRules.diabetesRiskHigh(new BigDecimal("0.09175945")));
        assertTrue(NcdRules.hypertensionRiskHigh(new BigDecimal("140"), new BigDecimal("60")));
        assertTrue(NcdRules.hypertensionRiskHigh(new BigDecimal("110"), new BigDecimal("90")));
        assertFalse(NcdRules.hypertensionRiskHigh(new BigDecimal("139"), new BigDecimal("89")));
        assertFalse(NcdRules.hypertensionRiskHigh(null, null));
    }

    @Test
    void badInputIsRefused() {
        UCSEvent noId = UCSFixtures.event(UCSFixtures.SCREENING_NORMAL);
        noId.setFormSubmissionId(" ");
        assertThrows(BadEventException.class, () -> mapper.map(noId, PATIENT));
        assertThrows(BadEventException.class, () -> mapper.map(UCSFixtures.event(UCSFixtures.SCREENING_NORMAL), new Reference()));
        assertThrows(IllegalArgumentException.class, () -> mapper.map(UCSFixtures.event(UCSFixtures.REFERRAL), PATIENT));
        UCSEvent noTime = UCSFixtures.event(UCSFixtures.SCREENING_NORMAL);
        withAnswer(withAnswer(noTime, "start"), "end");
        noTime.setEventDate(null);
        assertThrows(BadEventException.class, () -> mapper.map(noTime, PATIENT));
    }

    @Test
    void theWriterUpsertsInOrderAndCountsOutcomes() throws Exception {
        ResourceUpserter upserter = mock(ResourceUpserter.class);
        when(upserter.upsert(any(), any(), any())).thenReturn(new ResourceUpserter.Result("1", Outcome.CREATED));
        UCSEvent e = UCSFixtures.event(UCSFixtures.SCREENING_REFERRED);
        List<Keyed> out = mapper.map(e, PATIENT);
        Map<Outcome, Integer> counts = new ClinicalWriter(upserter).write(out);
        assertEquals(Map.of(Outcome.CREATED, 5), counts);
        InOrder order = inOrder(upserter);
        for (Keyed k : out) {
            order.verify(upserter).upsert(eq(k.system()), eq(k.value()), eq(k.resource()));
        }
    }
}
