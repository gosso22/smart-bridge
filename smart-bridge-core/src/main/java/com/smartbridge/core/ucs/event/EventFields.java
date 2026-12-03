package com.smartbridge.core.ucs.event;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The one way to read a UCS event's answers. It applies the spec §6.4 reading rules, so every
 * mapper gets the same answer for the same event:
 *
 * <ol>
 *   <li>Answers are keyed on {@code formSubmissionField}, never on {@code fieldCode} or {@code entityType}.</li>
 *   <li>Renamed fields are read under one name ({@link #ALIASES}).</li>
 *   <li>Times are in {@code Africa/Dar_es_Salaam}; the true clock is the form's {@code start} / {@code end}.</li>
 *   <li>Yes/no answers accept English and Kiswahili ({@link #bool}).</li>
 *   <li>Yes/no is never read through a CIEL {@code fieldCode}: the app's forms invert them.</li>
 *   <li>{@code values} is always a list, and multi-select answers are split ({@link #all}).</li>
 *   <li>(rule 8) {@code serverVersion} and {@code dateCreated} are never used as clinical time.</li>
 * </ol>
 */
public final class EventFields {

    public static final ZoneId ZONE = ZoneId.of("Africa/Dar_es_Salaam");

    /** §6.4 rule 2 and rule 9: the field name in some events → the one name the mappers use. */
    public static final Map<String, String> ALIASES = Map.of(
        "systolic", "systolic_bp",
        "diastolic", "diastolic_bp",
        "diabetes_risk_score", "diabetes_risk_score_output",
        "family_history_of_dm", "family_history_diabetes",
        "diabetes_result", "diabetes_test_result",
        "hypertension_result", "hypertension_test_result"
    );

    private static final Set<String> YES = Set.of("yes", "ndio", "ndiyo", "true", "1");
    private static final Set<String> NO = Set.of("no", "hapana", "false", "0");
    private static final DateTimeFormatter FORM_CLOCK = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter DAY_MONTH_YEAR = DateTimeFormatter.ofPattern("dd-MM-yyyy");

    private final UCSEvent event;
    private final Map<String, List<String>> values = new LinkedHashMap<>();
    private final Map<String, List<String>> readable = new LinkedHashMap<>();

    private EventFields(UCSEvent event) {
        this.event = event;
        for (UCSObs obs : event.getObs()) {
            String field = obs.getFormSubmissionField();
            if (field == null || field.isBlank()) {
                continue;
            }
            String name = canonical(field);
            values.computeIfAbsent(name, k -> new ArrayList<>()).addAll(strings(obs.getValues()));
            readable.computeIfAbsent(name, k -> new ArrayList<>()).addAll(strings(obs.getHumanReadableValues()));
        }
    }

    public static EventFields of(UCSEvent event) {
        return new EventFields(event);
    }

    public static String canonical(String field) {
        return ALIASES.getOrDefault(field, field);
    }

    public UCSEvent event() {
        return event;
    }

    public boolean has(String field) {
        return first(field).isPresent();
    }

    /** The first non-blank value of a field, as text. */
    public Optional<String> first(String field) {
        return values.getOrDefault(canonical(field), List.of()).stream().findFirst();
    }

    /** Every value of a field. A multi-select answer stored as "a,b" counts as two values (rule 6). */
    public List<String> all(String field) {
        List<String> out = new ArrayList<>();
        for (String v : values.getOrDefault(canonical(field), List.of())) {
            for (String part : v.split(",")) {
                if (!part.isBlank()) {
                    out.add(part.trim());
                }
            }
        }
        return Collections.unmodifiableList(out);
    }

    /** The first non-blank human-readable value (for example a facility name next to its id). */
    public Optional<String> label(String field) {
        return readable.getOrDefault(canonical(field), List.of()).stream().findFirst();
    }

    /** A yes/no answer in English or Kiswahili (rule 4). Anything else is empty, never a guess. */
    public Optional<Boolean> bool(String field) {
        return first(field).map(v -> v.toLowerCase(Locale.ROOT)).flatMap(v ->
            YES.contains(v) ? Optional.of(Boolean.TRUE)
                : NO.contains(v) ? Optional.of(Boolean.FALSE)
                : Optional.empty());
    }

    /** A number, or empty when the answer is missing or not a number. */
    public Optional<BigDecimal> number(String field) {
        return first(field).flatMap(v -> {
            try {
                return Optional.of(new BigDecimal(v));
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
        });
    }

    /** A {@code dd-mm-yyyy} date such as {@code referral_appointment_date} on the screening. */
    public Optional<LocalDate> dayMonthYear(String field) {
        return first(field).flatMap(v -> {
            try {
                return Optional.of(LocalDate.parse(v, DAY_MONTH_YEAR));
            } catch (DateTimeParseException e) {
                return Optional.empty();
            }
        });
    }

    /** The form's own clock ({@code start} or {@code end}), read as Dar es Salaam time (rule 3). */
    public Optional<ZonedDateTime> formClock(String field) {
        return first(field).flatMap(v -> {
            try {
                return Optional.of(LocalDateTime.parse(v, FORM_CLOCK).atZone(ZONE));
            } catch (DateTimeParseException e) {
                return Optional.empty();
            }
        });
    }

    /**
     * When the CHW did this (rules 3 and 8): the form's {@code end}, else its {@code start}, else
     * {@code eventDate} in Dar es Salaam. Never {@code dateCreated} or {@code serverVersion}.
     */
    public Optional<ZonedDateTime> clinicalTime() {
        Optional<ZonedDateTime> clock = formClock("end").or(() -> formClock("start"));
        if (clock.isPresent()) {
            return clock;
        }
        String eventDate = event.getEventDate();
        if (eventDate == null || eventDate.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(OffsetDateTime.parse(eventDate).atZoneSameInstant(ZONE));
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }

    private static List<String> strings(List<Object> raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) {
            return out;
        }
        for (Object o : raw) {
            if (o == null) {
                continue;
            }
            String s = o instanceof BigDecimal b ? b.toPlainString() : String.valueOf(o).trim();
            if (!s.isEmpty()) {
                out.add(s);
            }
        }
        return out;
    }
}
