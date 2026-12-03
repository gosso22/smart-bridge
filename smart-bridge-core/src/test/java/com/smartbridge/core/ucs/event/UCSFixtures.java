package com.smartbridge.core.ucs.event;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;

/** Loads the de-identified UCS fixtures in {@code src/test/resources/ucs/} (dummy data, see its README). */
public final class UCSFixtures {

    public static final List<String> FILES = List.of(
        "diabetes_and_hypertension_screening_1.json",
        "diabetes_and_hypertension_screening_2.json",
        "referral_registration.json",
        "diabetes_and_hypertension_screening_followup.json",
        "diabetes_and_hypertension_screening_confirmation_1.json",
        "diabetes_and_hypertension_screening_confirmation_2.json",
        "diabetes_and_hypertension_screening_confirmation_3.json",
        "diabetes_and_hypertension_screening_confirmation_4.json",
        "family_registration.json",
        "family_member_registration_1.json",
        "family_member_registration_2.json"
    );

    /** The normal screening (not referred). */
    public static final String SCREENING_NORMAL = "diabetes_and_hypertension_screening_1.json";
    /** The screening that led to the referral, the same client as the referral and the Followup. */
    public static final String SCREENING_REFERRED = "diabetes_and_hypertension_screening_2.json";
    public static final String REFERRAL = "referral_registration.json";
    public static final String FOLLOWUP = "diabetes_and_hypertension_screening_followup.json";

    public static final ObjectMapper JSON = new ObjectMapper();

    private UCSFixtures() {
    }

    public static JsonNode raw(String file) {
        try (InputStream in = UCSFixtures.class.getResourceAsStream("/ucs/" + file)) {
            if (in == null) {
                throw new IllegalArgumentException("no fixture " + file);
            }
            return JSON.readTree(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static UCSEvent event(String file) {
        try {
            return JSON.treeToValue(raw(file).get("event"), UCSEvent.class);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
