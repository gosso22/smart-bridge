package com.smartbridge.core.identity;

import java.util.Optional;

/**
 * Normalises Tanzanian phone numbers to E.164 ({@code +255} followed by 9 digits).
 * Used both when storing a phone on a Patient and when searching by phone, so the
 * same number written three ways is one number (spec §6.1).
 */
public final class PhoneNumbers {

    private static final String COUNTRY_CODE = "255";
    private static final int NATIONAL_DIGITS = 9;

    private PhoneNumbers() {
    }

    /**
     * @return the number as {@code +255XXXXXXXXX}, or empty if it is blank or not a
     *         Tanzanian number. Never throws.
     */
    public static Optional<String> toE164(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String digits = raw.replaceAll("[\\s\\-().]", "");
        if (digits.startsWith("+")) {
            digits = digits.substring(1);
        } else if (digits.startsWith("00")) {
            digits = digits.substring(2);
        }
        if (!digits.matches("\\d+")) {
            return Optional.empty();
        }

        String national;
        if (digits.startsWith(COUNTRY_CODE) && digits.length() == COUNTRY_CODE.length() + NATIONAL_DIGITS) {
            national = digits.substring(COUNTRY_CODE.length());
        } else if (digits.startsWith("0") && digits.length() == NATIONAL_DIGITS + 1) {
            national = digits.substring(1);
        } else if (digits.length() == NATIONAL_DIGITS) {
            national = digits;
        } else {
            return Optional.empty();
        }

        // Tanzanian subscriber numbers never start with 0.
        if (national.startsWith("0")) {
            return Optional.empty();
        }
        return Optional.of("+" + COUNTRY_CODE + national);
    }
}
