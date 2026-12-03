package com.smartbridge.core.ucs.ncd;

import java.math.BigDecimal;

/**
 * The NCD screening rules and codes in one place. The risk rules are copied from the UCS app's own
 * screening form (opensrp-client-chw, nacp flavour, {@code rule/diabetes_hypertension_screening_relevance.yml},
 * the {@code step4_risk_present_toaster} / {@code step4_db_save_n_refer} conditions). The bridge never
 * invents a clinical rule: if the form changes, this class changes with it.
 */
public final class NcdRules {

    /** The form refers when the diabetes risk score is strictly greater than this (spec §6.5: follow the form's {@code >}). */
    public static final BigDecimal DM_RISK_CUTOFF = new BigDecimal("0.09175944");
    /** The form refers when systolic is at or above this (mm[Hg]). */
    public static final int HTN_SYSTOLIC = 140;
    /** The form refers when diastolic is at or above this (mm[Hg]). */
    public static final int HTN_DIASTOLIC = 90;

    public static final String METHOD = "UCS app screening form rules: diabetes risk high when the diabesity risk score > "
        + "0.09175944; hypertension risk high when systolic >= 140 or diastolic >= 90 mm[Hg].";

    // Codes. T6.9 verifies each against the official code systems before the demo.
    public static final String LOINC = "http://loinc.org";
    public static final String SNOMED = "http://snomed.info/sct";
    public static final String UCUM = "http://unitsofmeasure.org";
    public static final String BP_PANEL = "85354-9";
    public static final String SYSTOLIC = "8480-6";
    public static final String DIASTOLIC = "8462-4";
    public static final String WAIST = "8280-0";
    public static final String FAMILY_HISTORY_DM = "160303001";
    public static final String DIABETES = "73211009";
    public static final String HYPERTENSION = "38341003";

    private NcdRules() {
    }

    public static boolean diabetesRiskHigh(BigDecimal score) {
        return score != null && score.compareTo(DM_RISK_CUTOFF) > 0;
    }

    public static boolean hypertensionRiskHigh(BigDecimal systolic, BigDecimal diastolic) {
        return (systolic != null && systolic.compareTo(BigDecimal.valueOf(HTN_SYSTOLIC)) >= 0)
            || (diastolic != null && diastolic.compareTo(BigDecimal.valueOf(HTN_DIASTOLIC)) >= 0);
    }
}
