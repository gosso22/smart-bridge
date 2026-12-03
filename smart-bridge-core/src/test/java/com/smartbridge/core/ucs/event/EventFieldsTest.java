package com.smartbridge.core.ucs.event;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/** T6.1: one test per spec §6.4 reading rule, each written so it fails when the rule is removed. */
class EventFieldsTest {

    private static UCSEvent event(UCSObs... obs) {
        UCSEvent e = new UCSEvent();
        e.setEventType(UCSEvent.SCREENING);
        e.setObs(List.of(obs));
        return e;
    }

    private static UCSObs obs(String field, String fieldCode, Object... values) {
        UCSObs o = new UCSObs(field, values);
        o.setFieldCode(fieldCode);
        return o;
    }

    // Rule 1: keyed on formSubmissionField, never fieldCode.
    @Test
    void rule1_answersAreKeyedOnFormSubmissionFieldNotFieldCode() {
        EventFields f = EventFields.of(event(
            obs("waist_circumference", "systolic_bp", "98"),
            obs("systolic_bp", "5085AAAAAAAAAAAAAAAAAAAAAAAAAAAA", "155")));
        assertEquals("155", f.first("systolic_bp").orElseThrow());
        assertEquals("98", f.first("waist_circumference").orElseThrow());
    }

    // Rule 2: renamed fields are read under one name.
    @Test
    void rule2_theReferralsRenamedFieldsReadLikeTheScreenings() {
        EventFields referral = EventFields.of(UCSFixtures.event(UCSFixtures.REFERRAL));
        EventFields screening = EventFields.of(UCSFixtures.event(UCSFixtures.SCREENING_REFERRED));
        for (String field : List.of("systolic_bp", "diastolic_bp", "diabetes_risk_score_output", "family_history_diabetes")) {
            assertTrue(referral.has(field), "referral has " + field);
            assertEquals(screening.first(field), referral.first(field), field);
        }
    }

    // Rule 3: the true clock is the form's end/start, in Dar es Salaam.
    @Test
    void rule3_clinicalTimeIsTheFormsEndInDarEsSalaam() {
        EventFields f = EventFields.of(UCSFixtures.event(UCSFixtures.SCREENING_REFERRED));
        ZonedDateTime t = f.clinicalTime().orElseThrow();
        assertEquals(ZonedDateTime.of(2026, 12, 2, 14, 40, 50, 0, EventFields.ZONE), t);
        assertEquals("+03:00", t.getOffset().getId());
    }

    // Rule 4: bilingual yes/no.
    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({"Yes,true", "yes,true", "Ndio,true", "Ndiyo,true", "true,true", "1,true",
        "No,false", "Hapana,false", "false,false", "0,false"})
    void rule4_yesAndNoInEnglishAndKiswahili(String raw, boolean expected) {
        assertEquals(Optional.of(expected), EventFields.of(event(obs("diagnosed_diabetes", null, raw))).bool("diagnosed_diabetes"));
    }

    @Test
    void rule4_anythingElseIsNotAGuess() {
        assertTrue(EventFields.of(event(obs("diagnosed_diabetes", null, "sijui"))).bool("diagnosed_diabetes").isEmpty());
        assertTrue(EventFields.of(event()).bool("diagnosed_diabetes").isEmpty());
    }

    // Rule 5: yes/no is never read through a CIEL fieldCode (the app's forms invert them).
    @Test
    void rule5_aCielYesCodeDoesNotOverrideTheAnswer() {
        UCSObs answer = obs("family_history_diabetes", "1065AAAAAAAAAAAAAAAAAAAAAAAAAAAA", "No"); // 1065 = CIEL "Yes"
        assertEquals(Optional.of(false), EventFields.of(event(answer)).bool("family_history_diabetes"));
    }

    // Rule 6: values is always a list; multi-select answers are split; nulls are skipped.
    @Test
    void rule6_multiSelectAnswersAreSplitAndNullsSkipped() {
        EventFields f = EventFields.of(event(obs("services_hf", null, "bp_check,glucose_test", "counselling", null, " ")));
        assertEquals(List.of("bp_check", "glucose_test", "counselling"), f.all("services_hf"));
        EventFields member = EventFields.of(UCSFixtures.event("family_member_registration_2.json"));
        assertFalse(member.has("is_primary_caregiver"), "a [null] answer is no answer");
    }

    // Rule 8: dateCreated and serverVersion never change clinical time.
    @Test
    void rule8_serverReceiveTimeAndServerVersionAreNeverClinicalTime() {
        UCSEvent e = UCSFixtures.event(UCSFixtures.SCREENING_REFERRED);
        ZonedDateTime before = EventFields.of(e).clinicalTime().orElseThrow();
        e.setDateCreated("2030-01-01T00:00:00.000+03:00");
        e.setServerVersion(1);
        assertEquals(before, EventFields.of(e).clinicalTime().orElseThrow());

        UCSEvent noClock = event(obs("diabetes_result", null, "Positive"));
        noClock.setEventDate("2026-11-11T18:05:45.050+03:00");
        noClock.setDateCreated("2030-01-01T00:00:00.000+03:00");
        assertEquals(LocalDate.of(2026, 11, 11), EventFields.of(noClock).clinicalTime().orElseThrow().toLocalDate());
    }

    // Rule 9: a test result is read from either event shape.
    @Test
    void rule9_followupAndConfirmationResultsReadUnderOneName() {
        assertEquals("positive", EventFields.of(UCSFixtures.event(UCSFixtures.FOLLOWUP)).first("diabetes_test_result").orElseThrow());
        assertEquals("Positive", EventFields.of(UCSFixtures.event("diabetes_and_hypertension_screening_confirmation_1.json"))
            .first("diabetes_test_result").orElseThrow());
        assertEquals("Positive", EventFields.of(UCSFixtures.event("diabetes_and_hypertension_screening_confirmation_3.json"))
            .first("hypertension_test_result").orElseThrow());
    }

    @Test
    void numbersDatesAndLabelsReadSafely() {
        EventFields s = EventFields.of(UCSFixtures.event(UCSFixtures.SCREENING_REFERRED));
        assertEquals(new BigDecimal("155"), s.number("systolic_bp").orElseThrow());
        assertEquals(LocalDate.of(2026, 12, 2), s.dayMonthYear("referral_appointment_date").orElseThrow());
        assertTrue(EventFields.of(event(obs("systolic_bp", null, "abc"))).number("systolic_bp").isEmpty());

        UCSObs hf = obs("chw_referral_hf", null, "00000000-0000-4000-8000-000000000001");
        hf.setHumanReadableValues(List.of("Demo Health Centre"));
        assertEquals("Demo Health Centre", EventFields.of(event(hf)).label("chw_referral_hf").orElseThrow());
    }
}
