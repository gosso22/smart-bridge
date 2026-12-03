package com.smartbridge.mediators.fhir;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;

import java.lang.reflect.Constructor;
import java.lang.reflect.Parameter;

import static org.junit.jupiter.api.Assertions.*;

/**
 * FHIRMediatorService re-configures the shared FHIR client when it starts. It once read the
 * server URL from "fhir.server.url", a key set nowhere, so it replaced the configured URL with
 * http://localhost:8080/fhir and every FHIR write failed (found in T3.7, 2026-12-03).
 * Every FHIR setting it reads must come from the same "smartbridge.fhir.*" keys as FHIRClientConfig.
 */
class FHIRSettingsTest {

    @Test
    void mediatorReadsFhirSettingsFromTheSharedKeys() {
        int checked = 0;
        for (Constructor<?> c : FHIRMediatorService.class.getConstructors()) {
            for (Parameter p : c.getParameters()) {
                Value v = p.getAnnotation(Value.class);
                if (v != null) {
                    assertTrue(v.value().startsWith("${smartbridge.fhir."),
                        "FHIRMediatorService reads " + v.value() + "; use the smartbridge.fhir.* keys");
                    checked++;
                }
            }
        }
        assertTrue(checked >= 1, "expected @Value constructor parameters on FHIRMediatorService");
    }
}
