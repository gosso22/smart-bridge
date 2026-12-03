package com.smartbridge.mediators.cht;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartbridge.core.interfaces.MediatorException;
import com.smartbridge.core.model.cht.CHTChangesResponse;
import com.smartbridge.core.model.cht.CHTContact;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.*;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.DefaultResponseErrorHandler;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestTemplate;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Client for interacting with the CHT (Community Health Toolkit) API.
 * Supports Basic Authentication (CHT standard) and optional direct CouchDB access
 * for the {@code _changes} feed.
 *
 * <p>Redirects are never followed. CHT and CouchDB answer a bad or missing login with
 * HTTP 302 to {@code /medic/login} and a plain-text or HTML body; following it would end in
 * a confusing JSON parse error. A redirect, 401 or 403 is reported as "CHT login failed".</p>
 */
public class CHTApiClient {

    private static final Logger logger = LoggerFactory.getLogger(CHTApiClient.class);
    private static final String COMPONENT = "CHT_CLIENT";

    /** Body of the {@code _changes} request: only person documents. */
    static final String CHANGES_SELECTOR_BODY = "{\"selector\":{\"type\":\"person\"}}";

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;
    private final String baseUrl;
    private final String username;
    private final String password;
    private final String couchdbUrl;

    /**
     * @param baseUrl   CHT API base URL (e.g., http://localhost:5988)
     * @param username  CHT Basic Auth username
     * @param password  CHT Basic Auth password
     * @param couchdbUrl Optional direct CouchDB URL for _changes feed; null to use CHT API proxy
     */
    public CHTApiClient(String baseUrl, String username, String password, String couchdbUrl) {
        this.baseUrl = baseUrl;
        this.username = username;
        this.password = password;
        this.couchdbUrl = couchdbUrl;
        this.restTemplate = createRestTemplate();
        this.objectMapper = new ObjectMapper();
        objectMapper.findAndRegisterModules();
    }

    private static RestTemplate createRestTemplate() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory() {
            @Override
            protected void prepareConnection(HttpURLConnection connection, String httpMethod) throws IOException {
                super.prepareConnection(connection, httpMethod);
                connection.setInstanceFollowRedirects(false);
            }
        };
        RestTemplate template = new RestTemplate(factory);
        template.setErrorHandler(new DefaultResponseErrorHandler() {
            @Override
            public boolean hasError(ClientHttpResponse response) throws IOException {
                return response.getStatusCode().is3xxRedirection() || super.hasError(response);
            }

            @Override
            public void handleError(ClientHttpResponse response) throws IOException {
                if (response.getStatusCode().is3xxRedirection()) {
                    throw new HttpClientErrorException(response.getStatusCode(), "redirect");
                }
                super.handleError(response);
            }
        });
        return template;
    }

    /**
     * List person contacts with pagination.
     * GET /api/v1/person?limit={limit}&skip={skip}
     */
    public List<CHTContact> listPersons(int limit, int skip) throws MediatorException {
        String url = baseUrl + "/api/v1/person?limit=" + limit + "&skip=" + skip;
        logger.info("Listing persons from CHT: limit={}, skip={}", limit, skip);

        ResponseEntity<String> response = exchangeForJson(
            HttpMethod.GET, url, null, "Failed to list persons from CHT", "LIST_PERSONS");
        try {
            List<CHTContact> contacts = objectMapper.readValue(
                response.getBody(),
                objectMapper.getTypeFactory().constructCollectionType(List.class, CHTContact.class));
            logger.info("Retrieved {} persons from CHT", contacts.size());
            return contacts;
        } catch (Exception e) {
            logger.error("Error reading persons from CHT: {}", e.getClass().getSimpleName());
            throw new MediatorException(
                "Unexpected error listing persons from CHT: " + e.getClass().getSimpleName(),
                e, COMPONENT, "LIST_PERSONS", 500);
        }
    }

    /**
     * Get a single contact by ID.
     * GET /api/v1/contact/{id}
     */
    public CHTContact getContact(String id) throws MediatorException {
        String url = baseUrl + "/api/v1/contact/" + id;

        try {
            logger.info("Retrieving contact from CHT");

            HttpEntity<Void> request = new HttpEntity<>(buildHeaders());
            ResponseEntity<CHTContact> response = restTemplate.exchange(
                url, HttpMethod.GET, request, CHTContact.class);

            logger.info("Successfully retrieved contact from CHT");
            return response.getBody();

        } catch (HttpStatusCodeException e) {
            logger.error("HTTP error retrieving contact from CHT: status={}", e.getStatusCode());
            throw httpFailure("Failed to retrieve contact from CHT", "GET_CONTACT", e);
        } catch (Exception e) {
            logger.error("Error retrieving contact from CHT: {}", e.getMessage(), e);
            throw new MediatorException(
                "Unexpected error retrieving contact from CHT: " + e.getMessage(),
                e, COMPONENT, "GET_CONTACT", 500);
        }
    }

    /**
     * Create a new person contact.
     * POST /api/v1/people
     */
    public CHTContact createPerson(CHTContact contact) throws MediatorException {
        String url = baseUrl + "/api/v1/people";

        try {
            logger.info("Creating person in CHT");

            HttpEntity<CHTContact> request = new HttpEntity<>(contact, buildHeaders());
            ResponseEntity<CHTContact> response = restTemplate.exchange(
                url, HttpMethod.POST, request, CHTContact.class);

            logger.info("Successfully created person in CHT: status={}", response.getStatusCode());
            return response.getBody();

        } catch (HttpStatusCodeException e) {
            logger.error("HTTP error creating person in CHT: status={}", e.getStatusCode());
            throw httpFailure("Failed to create person in CHT", "CREATE_PERSON", e);
        } catch (Exception e) {
            logger.error("Error creating person in CHT: {}", e.getMessage(), e);
            throw new MediatorException(
                "Unexpected error creating person in CHT: " + e.getMessage(),
                e, COMPONENT, "CREATE_PERSON", 500);
        }
    }

    /**
     * Update an existing person contact.
     * PUT /api/v1/people/{id}
     */
    public CHTContact updatePerson(String id, CHTContact contact) throws MediatorException {
        String url = baseUrl + "/api/v1/people/" + id;

        try {
            logger.info("Updating person in CHT");

            HttpEntity<CHTContact> request = new HttpEntity<>(contact, buildHeaders());
            ResponseEntity<CHTContact> response = restTemplate.exchange(
                url, HttpMethod.PUT, request, CHTContact.class);

            logger.info("Successfully updated person in CHT: status={}", response.getStatusCode());
            return response.getBody();

        } catch (HttpStatusCodeException e) {
            logger.error("HTTP error updating person in CHT: status={}", e.getStatusCode());
            throw httpFailure("Failed to update person in CHT", "UPDATE_PERSON", e);
        } catch (Exception e) {
            logger.error("Error updating person in CHT: {}", e.getMessage(), e);
            throw new MediatorException(
                "Unexpected error updating person in CHT: " + e.getMessage(),
                e, COMPONENT, "UPDATE_PERSON", 500);
        }
    }

    /**
     * Export contacts by type.
     * GET /api/v1/export/contacts?type={contactType}
     */
    public String listPlaces(String contactType) throws MediatorException {
        String url = baseUrl + "/api/v1/export/contacts?type=" + contactType;

        try {
            logger.info("Exporting places from CHT: contactType={}", contactType);

            HttpEntity<Void> request = new HttpEntity<>(buildHeaders());
            ResponseEntity<String> response = restTemplate.exchange(
                url, HttpMethod.GET, request, String.class);

            logger.info("Successfully exported places from CHT");
            return response.getBody();

        } catch (HttpStatusCodeException e) {
            logger.error("HTTP error exporting places from CHT: status={}", e.getStatusCode());
            throw httpFailure("Failed to export places from CHT", "LIST_PLACES", e);
        } catch (Exception e) {
            logger.error("Error exporting places from CHT: {}", e.getMessage(), e);
            throw new MediatorException(
                "Unexpected error exporting places from CHT: " + e.getMessage(),
                e, COMPONENT, "LIST_PLACES", 500);
        }
    }

    /**
     * Export reports, optionally filtered by form type.
     * GET /api/v1/export/reports
     */
    public String exportReports(String formType) throws MediatorException {
        String url = baseUrl + "/api/v1/export/reports";
        if (formType != null && !formType.isEmpty()) {
            url += "?form=" + formType;
        }

        try {
            logger.info("Exporting reports from CHT: formType={}", formType);

            HttpEntity<Void> request = new HttpEntity<>(buildHeaders());
            ResponseEntity<String> response = restTemplate.exchange(
                url, HttpMethod.GET, request, String.class);

            logger.info("Successfully exported reports from CHT");
            return response.getBody();

        } catch (HttpStatusCodeException e) {
            logger.error("HTTP error exporting reports from CHT: status={}", e.getStatusCode());
            throw httpFailure("Failed to export reports from CHT", "EXPORT_REPORTS", e);
        } catch (Exception e) {
            logger.error("Error exporting reports from CHT: {}", e.getMessage(), e);
            throw new MediatorException(
                "Unexpected error exporting reports from CHT: " + e.getMessage(),
                e, COMPONENT, "EXPORT_REPORTS", 500);
        }
    }

    /**
     * Fetch incremental changes (person documents only) from the CouchDB _changes feed.
     * Uses direct CouchDB URL when configured, otherwise falls back to CHT API proxy.
     * POST medic/_changes?filter=_selector&include_docs=true&limit={limit}&since={sinceSeq}
     * with body {@code {"selector":{"type":"person"}}}
     */
    public CHTChangesResponse getChanges(String sinceSeq, int limit) throws MediatorException {
        String url = changesBaseUrl() + "/medic/_changes?filter=_selector&include_docs=true&limit=" + limit;
        if (sinceSeq != null && !sinceSeq.isEmpty()) {
            url += "&since=" + sinceSeq;
        }

        logger.info("Fetching changes from CHT: sinceSeq={}, limit={}", sinceSeq, limit);
        ResponseEntity<String> response = exchangeForJson(
            HttpMethod.POST, url, CHANGES_SELECTOR_BODY,
            "Failed to fetch changes from CHT", "GET_CHANGES");

        try {
            CHTChangesResponse body = objectMapper.readValue(response.getBody(), CHTChangesResponse.class);
            int resultCount = (body != null && body.getResults() != null) ? body.getResults().size() : 0;
            logger.info("Fetched {} changes from CHT, last_seq={}", resultCount,
                body != null ? body.getLastSeq() : "null");
            return body;
        } catch (Exception e) {
            logger.error("Error reading changes from CHT: {}", e.getClass().getSimpleName());
            throw new MediatorException(
                "Unexpected error reading changes from CHT: " + e.getClass().getSimpleName(),
                e, COMPONENT, "GET_CHANGES", 500);
        }
    }

    /**
     * Fetch one document by id (a household place, or the household head person).
     * GET medic/{id}. Empty when the document does not exist (404).
     */
    public Optional<Map<String, Object>> getDocument(String id) throws MediatorException {
        String url = changesBaseUrl() + "/medic/{id}";
        try {
            ResponseEntity<String> response = exchangeForJson(
                HttpMethod.GET, url, null, "Failed to fetch document from CHT", "GET_DOCUMENT", id);
            Map<String, Object> doc = objectMapper.readValue(
                response.getBody(), new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() { });
            return Optional.ofNullable(doc);
        } catch (MediatorException e) {
            if (e.getHttpStatusCode() == 404) {
                return Optional.empty();
            }
            throw e;
        } catch (Exception e) {
            throw new MediatorException(
                "Unexpected error reading document from CHT: " + e.getClass().getSimpleName(),
                e, COMPONENT, "GET_DOCUMENT", 500);
        }
    }

    /**
     * Test the connection to the CHT API.
     * GET /api/v1/health
     */
    public boolean testConnection() {
        try {
            String url = baseUrl + "/api/v1/health";
            HttpEntity<Void> request = new HttpEntity<>(buildHeaders());

            ResponseEntity<String> response = restTemplate.exchange(
                url, HttpMethod.GET, request, String.class);

            return response.getStatusCode().is2xxSuccessful();
        } catch (Exception e) {
            logger.warn("CHT connection test failed: {}", e.getMessage());
            return false;
        }
    }

    // ==================== Helpers ====================

    private String changesBaseUrl() {
        return (couchdbUrl != null && !couchdbUrl.isEmpty()) ? couchdbUrl : baseUrl;
    }

    /**
     * Send a request that must answer with a 2xx JSON body. Anything else becomes a
     * {@link MediatorException} with a clear message; the response body is never put in it.
     */
    private ResponseEntity<String> exchangeForJson(HttpMethod method, String url, String body,
                                                   String failurePrefix, String operation,
                                                   Object... uriVariables) throws MediatorException {
        try {
            HttpHeaders headers = buildHeaders();
            headers.setAccept(List.of(MediaType.APPLICATION_JSON));
            HttpEntity<String> request = new HttpEntity<>(body, headers);
            ResponseEntity<String> response = restTemplate.exchange(
                url, method, request, String.class, uriVariables);

            int status = response.getStatusCode().value();
            if (!response.getStatusCode().is2xxSuccessful()) {
                logger.error("HTTP error from CHT: operation={}, status={}", operation, status);
                throw new MediatorException(failureMessage(failurePrefix, status),
                    COMPONENT, operation, status);
            }
            MediaType contentType = response.getHeaders().getContentType();
            if (!isJson(contentType)) {
                logger.error("CHT answered with a non-JSON response: operation={}, contentType={}",
                    operation, contentType);
                throw new MediatorException(
                    failurePrefix + ": CHT answered HTTP " + status + " with content type "
                        + contentType + " instead of JSON",
                    COMPONENT, operation, 502);
            }
            return response;
        } catch (MediatorException e) {
            throw e;
        } catch (HttpStatusCodeException e) {
            logger.error("HTTP error from CHT: operation={}, status={}", operation, e.getStatusCode());
            throw httpFailure(failurePrefix, operation, e);
        } catch (Exception e) {
            logger.error("Error calling CHT: operation={}, error={}", operation, e.getMessage());
            throw new MediatorException(
                "Unexpected error calling CHT (" + operation + "): " + e.getMessage(),
                e, COMPONENT, operation, 500);
        }
    }

    private static boolean isJson(MediaType contentType) {
        return contentType != null
            && (MediaType.APPLICATION_JSON.isCompatibleWith(contentType)
                || "json".equalsIgnoreCase(contentType.getSubtype())
                || contentType.getSubtype().toLowerCase().endsWith("+json"));
    }

    private static MediatorException httpFailure(String failurePrefix, String operation,
                                                 HttpStatusCodeException e) {
        int status = e.getStatusCode().value();
        return new MediatorException(failureMessage(failurePrefix, status), e, COMPONENT, operation, status);
    }

    /** 302, 401 and 403 mean the login was refused; any other status is named. */
    static String failureMessage(String failurePrefix, int status) {
        if (status == 302 || status == 401 || status == 403) {
            return "CHT login failed (HTTP " + status + "): check the CHT username and password. "
                + failurePrefix;
        }
        return failurePrefix + ": HTTP " + status;
    }

    private HttpHeaders buildHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        String auth = username + ":" + password;
        String encodedAuth = Base64.getEncoder().encodeToString(auth.getBytes());
        headers.set("Authorization", "Basic " + encodedAuth);

        return headers;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public String getCouchdbUrl() {
        return couchdbUrl;
    }
}
