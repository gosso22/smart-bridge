package com.smartbridge.core.ucs.ncd;

import org.hl7.fhir.r4.model.DomainResource;

/** One resource to upsert, with the identifier it is keyed on (the resource carries that identifier too). */
public record Keyed(String system, String value, DomainResource resource) {
}
