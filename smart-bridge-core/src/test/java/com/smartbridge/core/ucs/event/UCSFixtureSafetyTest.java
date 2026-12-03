package com.smartbridge.core.ucs.event;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T6.0: the UCS fixtures sit in a public repo. Every value must be fake: a phone outside the fake
 * range, a UUID outside the fake range, an IP address or a client name that is not a demo name
 * fails the build, so a future fixture cannot slip real data in.
 */
class UCSFixtureSafetyTest {

    private static final Pattern UUID = Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Pattern FAKE_UUID = Pattern.compile("00000000-0000-4000-8000-\\d{12}");
    private static final Pattern TZ_MOBILE = Pattern.compile("(\\+?255|\\b0)[67]\\d{8}\\b");
    private static final Pattern FAKE_PHONE = Pattern.compile("\\+2557000\\d{5}");
    private static final Pattern IPV4 = Pattern.compile("\\b\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\b");

    @Test
    void everyFixtureValueIsFake() {
        List<String> problems = new ArrayList<>();
        for (String file : UCSFixtures.FILES) {
            scan(UCSFixtures.raw(file), file, problems);
        }
        assertTrue(problems.isEmpty(), "values that do not look fake: " + problems);
    }

    @Test
    void clientNamesAreDemoNames() {
        for (String file : UCSFixtures.FILES) {
            JsonNode client = UCSFixtures.raw(file).get("client");
            if (client == null || client.isNull()) {
                continue;
            }
            for (String key : List.of("firstName", "middleName", "lastName")) {
                JsonNode name = client.get(key);
                if (name != null && !name.asText().isBlank()) {
                    String n = name.asText();
                    assertTrue(n.startsWith("Demo") || n.equals("Family"), file + " " + key + " is not a demo name");
                }
            }
        }
    }

    @Test
    void everyFixtureParses() {
        for (String file : UCSFixtures.FILES) {
            UCSEvent e = UCSFixtures.event(file);
            assertNotNull(e.getEventType(), file);
            assertNotNull(e.getFormSubmissionId(), file);
            assertFalse(e.getObs().isEmpty(), file);
        }
    }

    @Test
    void theScanCatchesRealLookingValues() {
        List<String> problems = new ArrayList<>();
        JsonNode bad = UCSFixtures.JSON.valueToTree(Map.of(
            "phone", "0777 123 456",
            "id", "3f2a9c10-1b2c-4d5e-8f90-123456789abc",
            "host", "10.20.30.40"));
        scan(bad, "made-up", problems);
        assertEquals(3, problems.size(), problems.toString());
    }

    private static void scan(JsonNode node, String path, List<String> problems) {
        if (node.isObject()) {
            for (Iterator<Map.Entry<String, JsonNode>> it = node.fields(); it.hasNext(); ) {
                Map.Entry<String, JsonNode> e = it.next();
                scan(e.getValue(), path + "." + e.getKey(), problems);
            }
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                scan(node.get(i), path + "[" + i + "]", problems);
            }
        } else if (node.isTextual()) {
            String v = node.asText();
            if (UUID.matcher(v).find() && !FAKE_UUID.matcher(v).matches()) {
                problems.add(path + " (uuid)");
            }
            if (TZ_MOBILE.matcher(v.replaceAll("[\\s-]", "")).find() && !FAKE_PHONE.matcher(v).matches()) {
                problems.add(path + " (phone)");
            }
            if (IPV4.matcher(v).find()) {
                problems.add(path + " (ip address)");
            }
        }
    }
}
