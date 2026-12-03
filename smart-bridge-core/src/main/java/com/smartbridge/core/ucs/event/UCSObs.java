package com.smartbridge.core.ucs.event;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.ArrayList;
import java.util.List;

/** One answer in a UCS (OpenSRP) event. Only the fields the bridge reads are kept. */
@JsonIgnoreProperties(ignoreUnknown = true)
public class UCSObs {

    private String formSubmissionField;
    private String fieldCode;
    private List<Object> values = new ArrayList<>();
    private List<Object> humanReadableValues = new ArrayList<>();

    public UCSObs() {
    }

    public UCSObs(String formSubmissionField, Object... values) {
        this.formSubmissionField = formSubmissionField;
        this.values = new ArrayList<>(java.util.Arrays.asList(values));
    }

    public String getFormSubmissionField() {
        return formSubmissionField;
    }

    public void setFormSubmissionField(String formSubmissionField) {
        this.formSubmissionField = formSubmissionField;
    }

    public String getFieldCode() {
        return fieldCode;
    }

    public void setFieldCode(String fieldCode) {
        this.fieldCode = fieldCode;
    }

    public List<Object> getValues() {
        return values;
    }

    public void setValues(List<Object> values) {
        this.values = values == null ? new ArrayList<>() : values;
    }

    public List<Object> getHumanReadableValues() {
        return humanReadableValues;
    }

    public void setHumanReadableValues(List<Object> humanReadableValues) {
        this.humanReadableValues = humanReadableValues == null ? new ArrayList<>() : humanReadableValues;
    }
}
