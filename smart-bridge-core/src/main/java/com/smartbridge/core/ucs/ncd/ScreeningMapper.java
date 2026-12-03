package com.smartbridge.core.ucs.ncd;

import com.smartbridge.core.model.fhir.FHIRIdentifierSystems;
import com.smartbridge.core.provenance.Origin;
import com.smartbridge.core.provenance.Provenance;
import com.smartbridge.core.sync.event.BadEventException;
import com.smartbridge.core.ucs.event.EventFields;
import com.smartbridge.core.ucs.event.UCSEvent;
import org.hl7.fhir.r4.model.BooleanType;
import org.hl7.fhir.r4.model.CodeableConcept;
import org.hl7.fhir.r4.model.Coding;
import org.hl7.fhir.r4.model.Condition;
import org.hl7.fhir.r4.model.DateTimeType;
import org.hl7.fhir.r4.model.DomainResource;
import org.hl7.fhir.r4.model.Encounter;
import org.hl7.fhir.r4.model.Identifier;
import org.hl7.fhir.r4.model.Observation;
import org.hl7.fhir.r4.model.Period;
import org.hl7.fhir.r4.model.Quantity;
import org.hl7.fhir.r4.model.Reference;
import org.hl7.fhir.r4.model.RiskAssessment;

import java.math.BigDecimal;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;

/**
 * T6.5: one "Diabetes and Hypertension Screening" event becomes FHIR resources, in write order.
 * Pure: no server calls. Resources point at each other by logical identifier, so the order of the
 * writes does not decide whether a reference is valid. Every resource is stamped as written by UCS.
 *
 * <p>Which resources come out follows the app form (step 2 and 3 relevance):
 * <ul>
 *   <li>Always an Encounter for the visit.</li>
 *   <li>Client did not agree: the Encounter says so, nothing else.</li>
 *   <li>Already diagnosed: a self-reported, unconfirmed Condition per condition named.</li>
 *   <li>Measurements were taken: blood pressure, waist, family history of diabetes, and a
 *       RiskAssessment that applies {@link NcdRules} to them.</li>
 * </ul>
 * Only allow-listed fields are read; anything else on the event (treatment supporter details, for
 * example) never reaches FHIR.
 */
public class ScreeningMapper {

    static final String V3_ACT_CODE = "http://terminology.hl7.org/CodeSystem/v3-ActCode";
    static final String OBS_CATEGORY = "http://terminology.hl7.org/CodeSystem/observation-category";
    static final String RISK_PROBABILITY = "http://terminology.hl7.org/CodeSystem/risk-probability";
    static final String CONDITION_CLINICAL = "http://terminology.hl7.org/CodeSystem/condition-clinical";
    static final String CONDITION_VERIFICATION = "http://terminology.hl7.org/CodeSystem/condition-ver-status";
    static final String CONDITION_CATEGORY = "http://terminology.hl7.org/CodeSystem/condition-category";
    public static final String DECLINED = "Client did not agree to the screening";

    public List<Keyed> map(UCSEvent event, Reference patient) throws BadEventException {
        if (!UCSEvent.SCREENING.equals(event.getEventType())) {
            throw new IllegalArgumentException("Not a screening event: " + event.getEventType());
        }
        String fsid = event.getFormSubmissionId();
        if (fsid == null || fsid.isBlank()) {
            throw new BadEventException("Screening event has no formSubmissionId");
        }
        String patientId = patientId(patient);
        EventFields f = EventFields.of(event);
        ZonedDateTime when = f.clinicalTime()
            .orElseThrow(() -> new BadEventException("Screening " + fsid + " has no start, end or eventDate"));

        List<Keyed> out = new ArrayList<>();
        Encounter encounter = encounter(event, f, patient, when);
        boolean agreed = f.bool("agree_with_screening_procedure").orElse(false);
        if (!agreed) {
            encounter.addReasonCode().setText(DECLINED);
            out.add(keyed(fsid, encounter));
            return out;
        }
        out.add(keyed(fsid, encounter));
        Reference enc = byIdentifier("Encounter", fsid);

        boolean dm = f.bool("diagnosed_diabetes").orElse(false);
        boolean htn = f.bool("diagnosed_hypertension").orElse(false);
        if (dm) {
            out.add(selfReported(patientId, "dm", NcdRules.DIABETES, "Diabetes mellitus", patient, enc, when));
        }
        if (htn) {
            out.add(selfReported(patientId, "htn", NcdRules.HYPERTENSION, "Hypertensive disorder", patient, enc, when));
        }

        Optional<BigDecimal> sbp = f.number("systolic_bp");
        Optional<BigDecimal> dbp = f.number("diastolic_bp");
        Optional<BigDecimal> waist = f.number("waist_circumference");
        Optional<Boolean> famDm = f.bool("family_history_diabetes");
        Optional<BigDecimal> score = f.number("diabetes_risk_score_output");

        List<Reference> basis = new ArrayList<>();
        if (sbp.isPresent() || dbp.isPresent()) {
            out.add(keyed(fsid + ":bp", bloodPressure(sbp, dbp, patient, enc, when)));
            basis.add(byIdentifier("Observation", fsid + ":bp"));
        }
        if (waist.isPresent()) {
            Observation o = observation(NcdRules.LOINC, NcdRules.WAIST, "Waist circumference", true, patient, enc, when);
            o.setValue(ucum(waist.get(), "cm"));
            out.add(keyed(fsid + ":waist", o));
            basis.add(byIdentifier("Observation", fsid + ":waist"));
        }
        if (famDm.isPresent()) {
            Observation o = observation(NcdRules.SNOMED, NcdRules.FAMILY_HISTORY_DM, "Family history of diabetes mellitus",
                false, patient, enc, when);
            o.setValue(new BooleanType(famDm.get()));
            out.add(keyed(fsid + ":fhdm", o));
            basis.add(byIdentifier("Observation", fsid + ":fhdm"));
        }
        if (score.isPresent() || sbp.isPresent() || dbp.isPresent()) {
            out.add(keyed(fsid + ":risk", risk(score, sbp, dbp, basis, patient, enc, when)));
        }
        return out;
    }

    private static Encounter encounter(UCSEvent event, EventFields f, Reference patient, ZonedDateTime when) {
        Encounter e = new Encounter();
        e.setStatus(Encounter.EncounterStatus.FINISHED);
        e.setClass_(new Coding(V3_ACT_CODE, "HH", "home health"));
        e.addType().setText("NCD screening (diabetes and hypertension)");
        e.setSubject(patient);
        Period period = new Period();
        period.setStartElement(dateTime(f.formClock("start").orElse(when)));
        period.setEndElement(dateTime(f.formClock("end").orElse(when)));
        e.setPeriod(period);
        if (event.getLocationId() != null && !event.getLocationId().isBlank()) {
            e.setServiceProvider(new Reference().setType("Organization")
                .setIdentifier(new Identifier().setSystem(FHIRIdentifierSystems.UCS_LOCATION).setValue(event.getLocationId())));
        }
        return e;
    }

    private static Observation bloodPressure(Optional<BigDecimal> sbp, Optional<BigDecimal> dbp, Reference patient,
                                             Reference enc, ZonedDateTime when) {
        Observation o = observation(NcdRules.LOINC, NcdRules.BP_PANEL, "Blood pressure panel", true, patient, enc, when);
        sbp.ifPresent(v -> o.addComponent()
            .setCode(new CodeableConcept(new Coding(NcdRules.LOINC, NcdRules.SYSTOLIC, "Systolic blood pressure")))
            .setValue(ucum(v, "mm[Hg]")));
        dbp.ifPresent(v -> o.addComponent()
            .setCode(new CodeableConcept(new Coding(NcdRules.LOINC, NcdRules.DIASTOLIC, "Diastolic blood pressure")))
            .setValue(ucum(v, "mm[Hg]")));
        return o;
    }

    private static Observation observation(String system, String code, String display, boolean vitalSign,
                                           Reference patient, Reference enc, ZonedDateTime when) {
        Observation o = new Observation();
        o.setStatus(Observation.ObservationStatus.FINAL);
        if (vitalSign) {
            o.addCategory(new CodeableConcept(new Coding(OBS_CATEGORY, "vital-signs", "Vital Signs")));
        }
        o.setCode(new CodeableConcept(new Coding(system, code, display)));
        o.setSubject(patient);
        o.setEncounter(enc);
        o.setEffective(dateTime(when));
        return o;
    }

    private static RiskAssessment risk(Optional<BigDecimal> score, Optional<BigDecimal> sbp, Optional<BigDecimal> dbp,
                                       List<Reference> basis, Reference patient, Reference enc, ZonedDateTime when) {
        RiskAssessment r = new RiskAssessment();
        r.setStatus(RiskAssessment.RiskAssessmentStatus.FINAL);
        r.setSubject(patient);
        r.setEncounter(enc);
        r.setOccurrence(dateTime(when));
        r.setMethod(new CodeableConcept().setText(NcdRules.METHOD));
        r.setBasis(basis);
        score.ifPresent(s -> r.addPrediction()
            .setOutcome(new CodeableConcept(new Coding(NcdRules.SNOMED, NcdRules.DIABETES, "Diabetes mellitus")))
            .setProbability(new org.hl7.fhir.r4.model.DecimalType(s))
            .setQualitativeRisk(level(NcdRules.diabetesRiskHigh(s))));
        if (sbp.isPresent() || dbp.isPresent()) {
            r.addPrediction()
                .setOutcome(new CodeableConcept(new Coding(NcdRules.SNOMED, NcdRules.HYPERTENSION, "Hypertensive disorder")))
                .setQualitativeRisk(level(NcdRules.hypertensionRiskHigh(sbp.orElse(null), dbp.orElse(null))));
        }
        return r;
    }

    private static Keyed selfReported(String patientId, String suffix, String code, String display, Reference patient,
                                      Reference enc, ZonedDateTime when) {
        Condition c = new Condition();
        c.setClinicalStatus(new CodeableConcept(new Coding(CONDITION_CLINICAL, "active", "Active")));
        c.setVerificationStatus(new CodeableConcept(new Coding(CONDITION_VERIFICATION, "unconfirmed", "Unconfirmed")));
        c.addCategory(new CodeableConcept(new Coding(CONDITION_CATEGORY, "problem-list-item", "Problem List Item")));
        c.setCode(new CodeableConcept(new Coding(NcdRules.SNOMED, code, display)));
        c.setSubject(patient);
        c.setEncounter(enc);
        c.setRecordedDateElement(dateTime(when));
        c.addNote().setText("Reported by the client during a UCS screening visit; not confirmed at a facility.");
        String key = patientId + ":" + suffix;
        c.addIdentifier().setSystem(FHIRIdentifierSystems.NCD_CONDITION).setValue(key);
        return new Keyed(FHIRIdentifierSystems.NCD_CONDITION, key, Provenance.stamp(c, Origin.UCS));
    }

    private static CodeableConcept level(boolean high) {
        return new CodeableConcept(new Coding(RISK_PROBABILITY, high ? "high" : "low", high ? "High likelihood" : "Low likelihood"));
    }

    private static Quantity ucum(BigDecimal value, String unit) {
        return new Quantity().setValue(value).setUnit(unit).setSystem(NcdRules.UCUM).setCode(unit);
    }

    private static DateTimeType dateTime(ZonedDateTime t) {
        DateTimeType d = new DateTimeType(Date.from(t.toInstant()), ca.uhn.fhir.model.api.TemporalPrecisionEnum.SECOND,
            java.util.TimeZone.getTimeZone(t.getZone()));
        return d;
    }

    private static Keyed keyed(String value, DomainResource r) {
        if (r instanceof Encounter e) {
            e.addIdentifier().setSystem(FHIRIdentifierSystems.UCS_FORM_SUBMISSION).setValue(value);
        } else if (r instanceof Observation o) {
            o.addIdentifier().setSystem(FHIRIdentifierSystems.UCS_FORM_SUBMISSION).setValue(value);
        } else if (r instanceof RiskAssessment a) {
            a.addIdentifier().setSystem(FHIRIdentifierSystems.UCS_FORM_SUBMISSION).setValue(value);
        } else {
            throw new IllegalStateException("No identifier rule for " + r.fhirType());
        }
        return new Keyed(FHIRIdentifierSystems.UCS_FORM_SUBMISSION, value, Provenance.stamp(r, Origin.UCS));
    }

    static Reference byIdentifier(String type, String value) {
        return new Reference().setType(type)
            .setIdentifier(new Identifier().setSystem(FHIRIdentifierSystems.UCS_FORM_SUBMISSION).setValue(value));
    }

    static String patientId(Reference patient) throws BadEventException {
        String ref = patient == null ? null : patient.getReference();
        if (ref == null || !ref.startsWith("Patient/") || ref.length() <= "Patient/".length()) {
            throw new BadEventException("Screening has no resolved Patient");
        }
        return ref.substring("Patient/".length());
    }
}
