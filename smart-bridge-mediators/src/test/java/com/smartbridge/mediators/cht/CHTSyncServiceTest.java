package com.smartbridge.mediators.cht;

import com.smartbridge.core.flow.CHTIngestionFlowService;
import com.smartbridge.core.flow.IngestionFlowService;
import com.smartbridge.core.model.cht.CHTChangesResponse;
import com.smartbridge.core.model.cht.CHTContact;
import com.smartbridge.core.transformation.CHTToFHIRPersonTransformer;
import org.hl7.fhir.r4.model.Patient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CHTSyncServiceTest {

    @Mock private CHTApiClient chtApiClient;
    @Mock private CHTIngestionFlowService ingestionFlowService;

    @TempDir Path tempDir;

    private CHTSyncService syncService;

    private String seqFile() {
        return tempDir.resolve("cht-since-seq.txt").toString();
    }

    @BeforeEach
    void setUp() throws IOException {
        // Sync enabled, changes feed mode, batch size 10; the cursor file lives in a temp dir
        syncService = new CHTSyncService(
            chtApiClient, ingestionFlowService, 10, true, true, seqFile());
    }

    // ==================== Incremental Sync Tests ====================

    @Test
    void incrementalSync_ProcessesChangesFromFeed() throws Exception {
        CHTChangesResponse response = createChangesResponse(
            List.of(
                createPersonChange("c1"),
                createReportChange("r1", "data_record")
            ),
            "100-seq", 0);

        when(chtApiClient.getChanges(any(), eq(10))).thenReturn(response);

        IngestionFlowService.IngestionFlowResult successResult = createSuccessResult();
        when(ingestionFlowService.processContactIngestion(any())).thenReturn(successResult);
        when(ingestionFlowService.processReportIngestion(any())).thenReturn(successResult);

        syncService.incrementalSync();

        verify(chtApiClient).getChanges("0", 10);
        verify(ingestionFlowService).processContactIngestion(any());
        verify(ingestionFlowService).processReportIngestion(any());
    }

    @Test
    void incrementalSync_SkipsWhenDisabled() {
        syncService = new CHTSyncService(
            chtApiClient, ingestionFlowService, 10, true, false, seqFile());

        syncService.incrementalSync();

        verifyNoInteractions(chtApiClient);
        verifyNoInteractions(ingestionFlowService);
    }

    @Test
    void incrementalSync_HandlesNullResponse() throws Exception {
        when(chtApiClient.getChanges(any(), eq(10))).thenReturn(null);

        syncService.incrementalSync();

        verifyNoInteractions(ingestionFlowService);
    }

    @Test
    void incrementalSync_HandlesEmptyResults() throws Exception {
        CHTChangesResponse response = new CHTChangesResponse();
        response.setResults(List.of());
        response.setLastSeq("0");

        when(chtApiClient.getChanges(any(), eq(10))).thenReturn(response);

        syncService.incrementalSync();

        verifyNoInteractions(ingestionFlowService);
    }

    @Test
    void incrementalSync_StopsWhenBatchSmallerThanLimit() throws Exception {
        // 2 results < batch size 10 → no second fetch
        CHTChangesResponse response = createChangesResponse(
            List.of(createPersonChange("c1")),
            "50-seq", null);

        when(chtApiClient.getChanges(any(), eq(10))).thenReturn(response);
        when(ingestionFlowService.processContactIngestion(any()))
            .thenReturn(createSuccessResult());

        syncService.incrementalSync();

        verify(chtApiClient, times(1)).getChanges(any(), eq(10));
    }

    @Test
    void incrementalSync_StopsWhenPendingZero() throws Exception {
        // 10 results = batch size but pending=0 → stop
        CHTChangesResponse response = createChangesResponse(
            createNPersonChanges(10),
            "200-seq", 0);

        when(chtApiClient.getChanges(any(), eq(10))).thenReturn(response);
        when(ingestionFlowService.processContactIngestion(any()))
            .thenReturn(createSuccessResult());

        syncService.incrementalSync();

        verify(chtApiClient, times(1)).getChanges(any(), eq(10));
    }

    @Test
    void incrementalSync_ContinuesWhenMorePending() throws Exception {
        // First batch: 10 results, pending=5 → fetch again
        CHTChangesResponse batch1 = createChangesResponse(
            createNPersonChanges(10), "100-seq", 5);
        // Second batch: 3 results < 10 → stop
        CHTChangesResponse batch2 = createChangesResponse(
            List.of(createPersonChange("extra-1")),
            "200-seq", 0);

        when(chtApiClient.getChanges(eq("0"), eq(10))).thenReturn(batch1);
        when(chtApiClient.getChanges(eq("100-seq"), eq(10))).thenReturn(batch2);
        when(ingestionFlowService.processContactIngestion(any()))
            .thenReturn(createSuccessResult());

        syncService.incrementalSync();

        verify(chtApiClient).getChanges("0", 10);
        verify(chtApiClient).getChanges("100-seq", 10);
    }

    // ==================== Bulk Sync Tests ====================

    @Test
    void bulkSync_ResetsSeqAndClearsCache() throws Exception {
        CHTChangesResponse response = createChangesResponse(
            List.of(createPersonChange("c1")),
            "50-seq", 0);

        when(chtApiClient.getChanges(eq("0"), eq(10))).thenReturn(response);
        when(ingestionFlowService.processContactIngestion(any()))
            .thenReturn(createSuccessResult());

        syncService.bulkSync();

        verify(ingestionFlowService).clearDeduplicationCache();
        verify(chtApiClient).getChanges("0", 10);
    }

    // ==================== Document Routing Tests ====================

    @Test
    void incrementalSync_RoutesPersonToContactIngestion() throws Exception {
        CHTChangesResponse response = createChangesResponse(
            List.of(createPersonChange("p1")),
            "10-seq", 0);

        when(chtApiClient.getChanges(any(), eq(10))).thenReturn(response);
        when(ingestionFlowService.processContactIngestion(any()))
            .thenReturn(createSuccessResult());

        syncService.incrementalSync();

        verify(ingestionFlowService).processContactIngestion(any());
        verify(ingestionFlowService, never()).processPlaceIngestion(any());
        verify(ingestionFlowService, never()).processReportIngestion(any());
    }

    @Test
    void incrementalSync_RoutesClinicToPlaceIngestion() throws Exception {
        CHTChangesResponse response = createChangesResponse(
            List.of(createPlaceChange("pl1", "clinic")),
            "10-seq", 0);

        when(chtApiClient.getChanges(any(), eq(10))).thenReturn(response);
        when(ingestionFlowService.processPlaceIngestion(any()))
            .thenReturn(createSuccessResult());

        syncService.incrementalSync();

        verify(ingestionFlowService).processPlaceIngestion(any());
        verify(ingestionFlowService, never()).processContactIngestion(any());
    }

    @Test
    void incrementalSync_RoutesHealthCenterToPlaceIngestion() throws Exception {
        CHTChangesResponse response = createChangesResponse(
            List.of(createPlaceChange("pl2", "health_center")),
            "10-seq", 0);

        when(chtApiClient.getChanges(any(), eq(10))).thenReturn(response);
        when(ingestionFlowService.processPlaceIngestion(any()))
            .thenReturn(createSuccessResult());

        syncService.incrementalSync();

        verify(ingestionFlowService).processPlaceIngestion(any());
    }

    @Test
    void incrementalSync_RoutesDataRecordToReportIngestion() throws Exception {
        CHTChangesResponse response = createChangesResponse(
            List.of(createReportChange("r1", "data_record")),
            "10-seq", 0);

        when(chtApiClient.getChanges(any(), eq(10))).thenReturn(response);
        when(ingestionFlowService.processReportIngestion(any()))
            .thenReturn(createSuccessResult());

        syncService.incrementalSync();

        verify(ingestionFlowService).processReportIngestion(any());
        verify(ingestionFlowService, never()).processContactIngestion(any());
    }

    @Test
    void incrementalSync_SkipsDeletedDocuments() throws Exception {
        CHTChangesResponse.CHTChangeResult deleted = new CHTChangesResponse.CHTChangeResult();
        deleted.setId("del-1");
        deleted.setDeleted(true);

        CHTChangesResponse response = createChangesResponse(List.of(deleted), "10-seq", 0);

        when(chtApiClient.getChanges(any(), eq(10))).thenReturn(response);

        syncService.incrementalSync();

        verifyNoInteractions(ingestionFlowService);
    }

    @Test
    void incrementalSync_SkipsNullDoc() throws Exception {
        CHTChangesResponse.CHTChangeResult noDoc = new CHTChangesResponse.CHTChangeResult();
        noDoc.setId("nd-1");
        // doc is null

        CHTChangesResponse response = createChangesResponse(List.of(noDoc), "10-seq", 0);

        when(chtApiClient.getChanges(any(), eq(10))).thenReturn(response);

        syncService.incrementalSync();

        verifyNoInteractions(ingestionFlowService);
    }

    @Test
    void incrementalSync_SkipsUnknownDocType() throws Exception {
        CHTChangesResponse.CHTChangeResult unknown = new CHTChangesResponse.CHTChangeResult();
        unknown.setId("u-1");
        unknown.setDoc(Map.of("type", "unknown_type", "_id", "u-1"));

        CHTChangesResponse response = createChangesResponse(List.of(unknown), "10-seq", 0);

        when(chtApiClient.getChanges(any(), eq(10))).thenReturn(response);

        syncService.incrementalSync();

        verifyNoInteractions(ingestionFlowService);
    }

    // ==================== REST API Fallback Tests ====================

    @Test
    void incrementalSync_FallsBackToRestApi() throws Exception {
        syncService = new CHTSyncService(
            chtApiClient, ingestionFlowService, 10, false, true, seqFile());

        List<CHTContact> persons = List.of(createTestContact("p1"), createTestContact("p2"));
        when(chtApiClient.listPersons(10, 0)).thenReturn(persons);
        when(ingestionFlowService.processContactIngestion(any()))
            .thenReturn(createSuccessResult());

        syncService.incrementalSync();

        verify(chtApiClient, never()).getChanges(any(), anyInt());
        verify(ingestionFlowService, times(2)).processContactIngestion(any());
    }

    @Test
    void restApiSync_StopsOnNullResult() throws Exception {
        syncService = new CHTSyncService(
            chtApiClient, ingestionFlowService, 10, false, true, seqFile());

        when(chtApiClient.listPersons(10, 0)).thenReturn(null);

        syncService.incrementalSync();

        verifyNoInteractions(ingestionFlowService);
    }

    @Test
    void restApiSync_PaginatesUntilPartialBatch() throws Exception {
        syncService = new CHTSyncService(
            chtApiClient, ingestionFlowService, 2, false, true, seqFile());

        List<CHTContact> page1 = List.of(createTestContact("p1"), createTestContact("p2"));
        List<CHTContact> page2 = List.of(createTestContact("p3")); // < batch size → last page
        when(chtApiClient.listPersons(2, 0)).thenReturn(page1);
        when(chtApiClient.listPersons(2, 2)).thenReturn(page2);
        when(ingestionFlowService.processContactIngestion(any()))
            .thenReturn(createSuccessResult());

        syncService.incrementalSync();

        verify(ingestionFlowService, times(3)).processContactIngestion(any());
    }

    // ==================== Since Seq Persistence Tests ====================

    @Test
    void loadSinceSeq_ReturnsZeroByDefault() {
        String seq = syncService.loadSinceSeq();
        assertEquals("0", seq);
    }

    @Test
    void saveSinceSeq_PersistsAndLoads() {
        syncService.saveSinceSeq("999-abc");
        String loaded = syncService.loadSinceSeq();
        assertEquals("999-abc", loaded);
    }

    // ==================== Error Handling Tests ====================

    @Test
    void incrementalSync_ContinuesOnIndividualDocumentFailure() throws Exception {
        CHTChangesResponse response = createChangesResponse(
            List.of(
                createPersonChange("ok-1"),
                createPersonChange("fail-1"),
                createPersonChange("ok-2")
            ),
            "50-seq", 0);

        when(chtApiClient.getChanges(any(), eq(10))).thenReturn(response);

        IngestionFlowService.IngestionFlowResult success = createSuccessResult();
        when(ingestionFlowService.processContactIngestion(any()))
            .thenReturn(success)
            .thenThrow(new RuntimeException("transient error"))
            .thenReturn(success);

        syncService.incrementalSync();

        verify(ingestionFlowService, times(3)).processContactIngestion(any());
    }

    // ==================== Cursor: saved only after the whole batch (T3.6) ====================

    @Test
    void cursor_SuccessfulBatch_IsSavedInTheConfiguredFile() throws Exception {
        when(chtApiClient.getChanges(any(), eq(10)))
            .thenReturn(createChangesResponse(List.of(createPersonChange("c1")), "50-new", 0));
        when(ingestionFlowService.processContactIngestion(any())).thenReturn(createSuccessResult());

        syncService.incrementalSync();

        assertEquals("50-new", syncService.loadSinceSeq());
        assertEquals("50-new", Files.readString(tempDir.resolve("cht-since-seq.txt")).trim());
    }

    @Test
    void cursor_FailureMidBatch_KeepsOldValue() throws Exception {
        syncService.saveSinceSeq("5-old");
        when(chtApiClient.getChanges(eq("5-old"), eq(10))).thenReturn(createChangesResponse(
            List.of(createPersonChange("ok-1"), createPersonChange("fail-1"), createPersonChange("ok-2")),
            "50-new", 0));
        when(ingestionFlowService.processContactIngestion(any()))
            .thenReturn(createSuccessResult())
            .thenThrow(new RuntimeException("transient error"))
            .thenReturn(createSuccessResult());

        syncService.incrementalSync();

        assertEquals("5-old", syncService.loadSinceSeq(),
            "A failure in the batch must leave the old cursor in place");
    }

    @Test
    void cursor_FailedIngestionResult_KeepsOldValue() throws Exception {
        // The ingestion flow reports failure in its result instead of throwing.
        syncService.saveSinceSeq("5-old");
        IngestionFlowService.IngestionFlowResult failed = new IngestionFlowService.IngestionFlowResult("tx-f");
        failed.setSuccess(false);
        failed.setErrorMessage("FHIR server unavailable");
        when(chtApiClient.getChanges(eq("5-old"), eq(10))).thenReturn(
            createChangesResponse(List.of(createPersonChange("c1")), "50-new", 0));
        when(ingestionFlowService.processContactIngestion(any())).thenReturn(failed);

        syncService.incrementalSync();

        assertEquals("5-old", syncService.loadSinceSeq());
    }

    @Test
    void badDocument_IsSkipped_AndTheCursorMovesOn() throws Exception {
        // A record that fails validation can never succeed, so it must not block the cursor forever.
        syncService.saveSinceSeq("5-old");
        IngestionFlowService.IngestionFlowResult bad = new IngestionFlowService.IngestionFlowResult("tx-bad");
        bad.setSuccess(false);
        bad.setPermanentFailure(true);
        bad.setErrorMessage("CHT contact validation failed");
        when(chtApiClient.getChanges(eq("5-old"), eq(10))).thenReturn(createChangesResponse(
            List.of(createPersonChange("ok-1"), createPersonChange("bad-1"), createPersonChange("ok-2")),
            "50-new", 0));
        when(ingestionFlowService.processContactIngestion(any()))
            .thenReturn(createSuccessResult()).thenReturn(bad).thenReturn(createSuccessResult());

        syncService.incrementalSync();

        verify(ingestionFlowService, times(3)).processContactIngestion(any());
        assertEquals("50-new", syncService.loadSinceSeq());
    }

    @Test
    void badDocument_WrongShape_IsSkipped_AndTheCursorMovesOn() throws Exception {
        syncService.saveSinceSeq("5-old");
        Map<String, Object> broken = new java.util.HashMap<>(Map.of("_id", "broken-1", "type", "person"));
        broken.put("parent", "not-an-object");
        when(chtApiClient.getChanges(eq("5-old"), eq(10))).thenReturn(
            createChangesResponse(List.of(docChange(broken)), "50-new", 0));

        syncService.incrementalSync();

        verifyNoInteractions(ingestionFlowService);
        assertEquals("50-new", syncService.loadSinceSeq());
    }

    @Test
    void outage_NotPermanent_HoldsTheCursor_EvenWithBadDocumentsInTheBatch() throws Exception {
        syncService.saveSinceSeq("5-old");
        IngestionFlowService.IngestionFlowResult bad = new IngestionFlowService.IngestionFlowResult("tx-bad");
        bad.setSuccess(false);
        bad.setPermanentFailure(true);
        IngestionFlowService.IngestionFlowResult down = new IngestionFlowService.IngestionFlowResult("tx-down");
        down.setSuccess(false);
        down.setErrorMessage("FHIR server unavailable");
        when(chtApiClient.getChanges(eq("5-old"), eq(10))).thenReturn(createChangesResponse(
            List.of(createPersonChange("bad-1"), createPersonChange("c2")), "50-new", 0));
        when(ingestionFlowService.processContactIngestion(any())).thenReturn(bad).thenReturn(down);

        syncService.incrementalSync();

        assertEquals("5-old", syncService.loadSinceSeq());
    }

    @Test
    void cursor_FailureInFirstBatch_DoesNotFetchTheNextBatch() throws Exception {
        syncService = new CHTSyncService(chtApiClient, ingestionFlowService, 2, true, true, seqFile());
        syncService.saveSinceSeq("5-old");
        when(chtApiClient.getChanges(eq("5-old"), eq(2))).thenReturn(createChangesResponse(
            List.of(createPersonChange("c1"), createPersonChange("c2")), "10-mid", 5));
        when(ingestionFlowService.processContactIngestion(any()))
            .thenThrow(new RuntimeException("boom"));

        syncService.incrementalSync();

        verify(chtApiClient, times(1)).getChanges(any(), eq(2));
        assertEquals("5-old", syncService.loadSinceSeq());
    }

    @Test
    void cursor_NewServiceInstance_ResumesFromSavedValue() throws Exception {
        when(chtApiClient.getChanges(eq("0"), eq(10)))
            .thenReturn(createChangesResponse(List.of(createPersonChange("c1")), "77-saved", 0));
        when(ingestionFlowService.processContactIngestion(any())).thenReturn(createSuccessResult());
        syncService.incrementalSync();

        CHTSyncService restarted = new CHTSyncService(
            chtApiClient, ingestionFlowService, 10, true, true, seqFile());
        when(chtApiClient.getChanges(eq("77-saved"), eq(10)))
            .thenReturn(createChangesResponse(List.of(), "77-saved", 0));
        restarted.incrementalSync();

        verify(chtApiClient).getChanges("77-saved", 10);
    }

    @Test
    void cursor_LoginFailure_KeepsOldValueAndProcessesNothing() throws Exception {
        syncService.saveSinceSeq("5-old");
        when(chtApiClient.getChanges(eq("5-old"), eq(10))).thenThrow(new com.smartbridge.core.interfaces.MediatorException(
            "CHT login failed (HTTP 302): check the CHT username and password.", "CHT_CLIENT", "GET_CHANGES", 302));

        syncService.incrementalSync();

        assertEquals("5-old", syncService.loadSinceSeq());
        verifyNoInteractions(ingestionFlowService);
    }

    // ==================== Household phone (T3.5) ====================

    @Test
    void phone_MemberAndHeadInOneBatch_GetTheSameE164Phone_HouseholdFetchedOnce() throws Exception {
        Map<String, Object> head = personDoc("head-1", "DemoFirst Head", "hh-1");
        head.put("phone", "0777000001");
        head.put("is_head_of_household", "yes");
        Map<String, Object> member1 = personDoc("member-1", "DemoFirst Member", "hh-1");
        Map<String, Object> member2 = personDoc("member-2", "DemoFirst Other", "hh-1");

        when(chtApiClient.getChanges(any(), eq(10))).thenReturn(createChangesResponse(
            List.of(docChange(head), docChange(member1), docChange(member2)), "9-seq", 0));
        when(chtApiClient.getDocument("hh-1")).thenReturn(Optional.of(
            Map.of("_id", "hh-1", "type", "clinic", "contact", Map.of("_id", "head-1"))));
        when(chtApiClient.getDocument("head-1")).thenReturn(Optional.of(
            Map.of("_id", "head-1", "type", "person", "phone", "0777000001")));
        when(ingestionFlowService.processContactIngestion(any())).thenReturn(createSuccessResult());

        syncService.incrementalSync();

        ArgumentCaptor<CHTContact> captor = ArgumentCaptor.forClass(CHTContact.class);
        verify(ingestionFlowService, times(3)).processContactIngestion(captor.capture());
        CHTToFHIRPersonTransformer transformer = new CHTToFHIRPersonTransformer();
        for (CHTContact contact : captor.getAllValues()) {
            Patient patient = transformer.transform(contact).getResource();
            assertEquals(1, patient.getTelecom().size(), contact.getName());
            assertEquals("+255777000001", patient.getTelecom().get(0).getValue(), contact.getName());
        }
        verify(chtApiClient, times(1)).getDocument("hh-1");
        verify(chtApiClient, times(1)).getDocument("head-1");
    }

    @Test
    void phone_HouseholdNotFound_NoTelecomAndNoError() throws Exception {
        when(chtApiClient.getChanges(any(), eq(10))).thenReturn(createChangesResponse(
            List.of(docChange(personDoc("member-1", "DemoFirst Member", "hh-gone"))), "9-seq", 0));
        when(chtApiClient.getDocument("hh-gone")).thenReturn(Optional.empty());
        when(ingestionFlowService.processContactIngestion(any())).thenReturn(createSuccessResult());

        syncService.incrementalSync();

        assertNoTelecomAndCursorAdvanced("9-seq");
    }

    @Test
    void phone_HouseholdWithoutHead_NoTelecomAndNoError() throws Exception {
        when(chtApiClient.getChanges(any(), eq(10))).thenReturn(createChangesResponse(
            List.of(docChange(personDoc("member-1", "DemoFirst Member", "hh-1"))), "9-seq", 0));
        when(chtApiClient.getDocument("hh-1")).thenReturn(Optional.of(Map.of("_id", "hh-1", "type", "clinic")));
        when(ingestionFlowService.processContactIngestion(any())).thenReturn(createSuccessResult());

        syncService.incrementalSync();

        assertNoTelecomAndCursorAdvanced("9-seq");
    }

    @Test
    void phone_HeadWithoutPhone_NoTelecomAndNoError() throws Exception {
        when(chtApiClient.getChanges(any(), eq(10))).thenReturn(createChangesResponse(
            List.of(docChange(personDoc("member-1", "DemoFirst Member", "hh-1"))), "9-seq", 0));
        when(chtApiClient.getDocument("hh-1")).thenReturn(Optional.of(
            Map.of("_id", "hh-1", "contact", Map.of("_id", "head-1"))));
        when(chtApiClient.getDocument("head-1")).thenReturn(Optional.of(Map.of("_id", "head-1")));
        when(ingestionFlowService.processContactIngestion(any())).thenReturn(createSuccessResult());

        syncService.incrementalSync();

        assertNoTelecomAndCursorAdvanced("9-seq");
    }

    @Test
    void phone_FetchFailure_FailsTheBatchAndKeepsTheCursor() throws Exception {
        syncService.saveSinceSeq("5-old");
        when(chtApiClient.getChanges(eq("5-old"), eq(10))).thenReturn(createChangesResponse(
            List.of(docChange(personDoc("member-1", "DemoFirst Member", "hh-1"))), "9-seq", 0));
        when(chtApiClient.getDocument("hh-1")).thenThrow(new com.smartbridge.core.interfaces.MediatorException(
            "CHT login failed (HTTP 302)", "CHT_CLIENT", "GET_DOCUMENT", 302));

        syncService.incrementalSync();

        verifyNoInteractions(ingestionFlowService);
        assertEquals("5-old", syncService.loadSinceSeq());
    }

    private void assertNoTelecomAndCursorAdvanced(String expectedCursor) throws Exception {
        ArgumentCaptor<CHTContact> captor = ArgumentCaptor.forClass(CHTContact.class);
        verify(ingestionFlowService).processContactIngestion(captor.capture());
        Patient patient = new CHTToFHIRPersonTransformer().transform(captor.getValue()).getResource();
        assertTrue(patient.getTelecom().isEmpty());
        assertEquals(expectedCursor, syncService.loadSinceSeq());
    }

    // ==================== Helpers ====================

    private Map<String, Object> personDoc(String id, String name, String householdId) {
        Map<String, Object> doc = new java.util.LinkedHashMap<>();
        doc.put("_id", id);
        doc.put("type", "person");
        doc.put("name", name);
        doc.put("parent", Map.of("_id", householdId));
        return doc;
    }

    private CHTChangesResponse.CHTChangeResult docChange(Map<String, Object> doc) {
        CHTChangesResponse.CHTChangeResult change = new CHTChangesResponse.CHTChangeResult();
        change.setId((String) doc.get("_id"));
        change.setDoc(doc);
        return change;
    }

    private CHTChangesResponse createChangesResponse(
            List<CHTChangesResponse.CHTChangeResult> results,
            String lastSeq, Integer pending) {
        CHTChangesResponse response = new CHTChangesResponse();
        response.setResults(results);
        response.setLastSeq(lastSeq);
        response.setPending(pending);
        return response;
    }

    private CHTChangesResponse.CHTChangeResult createPersonChange(String id) {
        CHTChangesResponse.CHTChangeResult change = new CHTChangesResponse.CHTChangeResult();
        change.setId(id);
        change.setDoc(Map.of(
            "_id", id,
            "type", "person",
            "name", "Test Person"
        ));
        return change;
    }

    private CHTChangesResponse.CHTChangeResult createPlaceChange(String id, String placeType) {
        CHTChangesResponse.CHTChangeResult change = new CHTChangesResponse.CHTChangeResult();
        change.setId(id);
        change.setDoc(Map.of(
            "_id", id,
            "type", placeType,
            "name", "Test Place"
        ));
        return change;
    }

    private CHTChangesResponse.CHTChangeResult createReportChange(String id, String type) {
        CHTChangesResponse.CHTChangeResult change = new CHTChangesResponse.CHTChangeResult();
        change.setId(id);
        change.setDoc(Map.of(
            "_id", id,
            "type", type,
            "form", "pregnancy_visit",
            "reported_date", 1700000000000L
        ));
        return change;
    }

    private List<CHTChangesResponse.CHTChangeResult> createNPersonChanges(int n) {
        return java.util.stream.IntStream.range(0, n)
            .mapToObj(i -> createPersonChange("c-" + i))
            .collect(java.util.stream.Collectors.toList());
    }

    private CHTContact createTestContact(String id) {
        CHTContact c = new CHTContact();
        c.setId(id);
        c.setName("Test Person");
        c.setType("person");
        return c;
    }

    private IngestionFlowService.IngestionFlowResult createSuccessResult() {
        IngestionFlowService.IngestionFlowResult result =
            new IngestionFlowService.IngestionFlowResult("test-tx");
        result.setSuccess(true);
        return result;
    }
}
