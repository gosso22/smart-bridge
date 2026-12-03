package com.smartbridge.core.identity;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.StringLength;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PhoneNumbersTest {

    @ParameterizedTest
    @ValueSource(strings = {
        "0777 123 456", "0777123456", "777123456", "+255 777 123 456",
        "+255777123456", "255777123456", "00255777123456", "0777-123-456", "(0777) 123 456"
    })
    void everyCommonFormatBecomesTheSameE164(String raw) {
        assertEquals(Optional.of("+255777123456"), PhoneNumbers.toE164(raw));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "abc", "0777 12", "07771234567", "+254777123456", "0000000000", "+255077712345"})
    void blankShortForeignOrGarbageIsEmpty(String raw) {
        assertEquals(Optional.empty(), PhoneNumbers.toE164(raw));
    }

    @Property
    void neverThrowsAndAlwaysReturnsE164OrEmpty(@ForAll @StringLength(max = 30) String raw) {
        Optional<String> out = PhoneNumbers.toE164(raw);
        assertTrue(out.isEmpty() || out.get().matches("\\+255[1-9]\\d{8}"));
    }

    @Property
    void isIdempotent(@ForAll @StringLength(max = 30) String raw) {
        PhoneNumbers.toE164(raw).ifPresent(e164 ->
            assertEquals(Optional.of(e164), PhoneNumbers.toE164(e164)));
    }
}
