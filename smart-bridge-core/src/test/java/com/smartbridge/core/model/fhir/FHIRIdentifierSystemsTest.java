package com.smartbridge.core.model.fhir;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * T1.1: Patient identifier systems are defined only in FHIRIdentifierSystems. If a transformer
 * gets its own copy of a system string again, the upsert key and the written identifier can
 * drift apart, and this test fails.
 */
class FHIRIdentifierSystemsTest {

    private static final List<String> PATIENT_SYSTEMS = List.of(
        FHIRIdentifierSystems.BASE_ENTITY_ID, FHIRIdentifierSystems.OPENSRP_ID,
        FHIRIdentifierSystems.NATIONAL_ID, FHIRIdentifierSystems.CHT_UUID,
        FHIRIdentifierSystems.CHT_PATIENT_ID, FHIRIdentifierSystems.HEALTH_CARD);

    @Test
    void noMainSourceFileRedefinesAPatientIdentifierSystem() throws IOException {
        Path main = Paths.get("src/main/java");
        try (Stream<Path> files = Files.walk(main)) {
            List<String> offenders = files
                .filter(p -> p.toString().endsWith(".java"))
                .filter(p -> !p.getFileName().toString().equals("FHIRIdentifierSystems.java"))
                .filter(p -> {
                    try {
                        String src = Files.readString(p);
                        return PATIENT_SYSTEMS.stream()
                            .anyMatch(s -> Pattern.compile("\"" + Pattern.quote(s) + "\"").matcher(src).find());
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                })
                .map(Path::toString)
                .toList();
            assertEquals(List.of(), offenders);
        }
    }
}
