package com.smartbridge.core.ucs.event;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * A UCS (OpenSRP) event as returned by {@code /rest/event/sync}. Only the fields the bridge reads
 * are kept. Read the answers through {@link EventFields}, never from {@link #getObs()} directly, so
 * the §6.4 rules apply everywhere.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class UCSEvent {

    public static final String SCREENING = "Diabetes and Hypertension Screening";
    public static final String REFERRAL = "Referral Registration";
    public static final String FOLLOWUP = "Diabetes and Hypertension Screening Followup";
    public static final String CONFIRMATION = "Diabetes and Hypertension Screening Confirmation";

    private String eventType;
    private String formSubmissionId;
    private String baseEntityId;
    private String providerId;
    private String locationId;
    private String eventDate;
    private String dateCreated;
    private long serverVersion;
    private List<UCSObs> obs = new ArrayList<>();

    public String getEventType() {
        return eventType;
    }

    public void setEventType(String eventType) {
        this.eventType = eventType;
    }

    public String getFormSubmissionId() {
        return formSubmissionId;
    }

    public void setFormSubmissionId(String formSubmissionId) {
        this.formSubmissionId = formSubmissionId;
    }

    public String getBaseEntityId() {
        return baseEntityId;
    }

    public void setBaseEntityId(String baseEntityId) {
        this.baseEntityId = baseEntityId;
    }

    public String getProviderId() {
        return providerId;
    }

    public void setProviderId(String providerId) {
        this.providerId = providerId;
    }

    public String getLocationId() {
        return locationId;
    }

    public void setLocationId(String locationId) {
        this.locationId = locationId;
    }

    /** When the CHW filled the form, as the server renders it. Use {@link EventFields#clinicalTime()}. */
    public String getEventDate() {
        return eventDate;
    }

    public void setEventDate(String eventDate) {
        this.eventDate = eventDate;
    }

    /** When the server received the event. Never clinical time (§6.4 rule 8). */
    public String getDateCreated() {
        return dateCreated;
    }

    public void setDateCreated(String dateCreated) {
        this.dateCreated = dateCreated;
    }

    /** An opaque, increasing sync bookmark. Never a time (§6.4 rule 8). */
    public long getServerVersion() {
        return serverVersion;
    }

    public void setServerVersion(long serverVersion) {
        this.serverVersion = serverVersion;
    }

    public List<UCSObs> getObs() {
        return obs;
    }

    public void setObs(List<UCSObs> obs) {
        this.obs = obs == null ? new ArrayList<>() : obs;
    }
}
