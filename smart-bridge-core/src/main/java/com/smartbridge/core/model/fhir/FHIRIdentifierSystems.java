package com.smartbridge.core.model.fhir;

/**
 * The one place identifier systems are defined. Transformers write these systems and the
 * upsert searches on them, so the key used to find a Patient can never drift from the
 * identifier written on it.
 *
 * Decision D1 (2026-12-03): keep the systems already present in data; the health card uses a
 * demo placeholder until the namespace question (spec Q4) is answered.
 */
public final class FHIRIdentifierSystems {

    public static final String BASE_ENTITY_ID = "http://moh.go.tz/identifier/base-entity-id";
    public static final String OPENSRP_ID = "http://moh.go.tz/identifier/opensrp-id";
    public static final String NATIONAL_ID = "http://moh.go.tz/identifier/national-id";

    public static final String CHT_UUID = "http://moh.go.tz/identifier/cht-uuid";
    public static final String CHT_PATIENT_ID = "http://moh.go.tz/identifier/cht-patient-id";
    public static final String CHT_REPORT_UUID = "http://moh.go.tz/identifier/cht-report-uuid";

    public static final String HEALTH_CARD = "urn:dtree:demo:zanzibar:health-card";

    /** WP6: clinical resources from a UCS event are keyed on the event's formSubmissionId (plus a suffix such as ":bp"). Placeholder until Q4. */
    public static final String UCS_FORM_SUBMISSION = "urn:dtree:demo:ucs:form-submission-id";
    /** WP6: a UCS (OpenSRP) location id, used as a logical reference to where the CHW works. Placeholder until Q4. */
    public static final String UCS_LOCATION = "urn:dtree:demo:ucs:location-id";
    /** WP6: one Condition per Patient and condition, keyed "<patientId>:dm" or "<patientId>:htn" (spec §6.2). Placeholder until Q4. */
    public static final String NCD_CONDITION = "urn:dtree:demo:ncd-condition";

    private FHIRIdentifierSystems() {
    }
}
