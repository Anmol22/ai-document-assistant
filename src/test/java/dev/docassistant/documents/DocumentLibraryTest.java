package dev.docassistant.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import dev.docassistant.fixtures.TestPdfs;
import dev.docassistant.index.ChunkToStore;
import dev.docassistant.index.KnowledgeIndex;
import dev.docassistant.ingestion.IngestionProperties;
import dev.docassistant.ingestion.IngestionQueue;
import dev.docassistant.operations.CatalogueException;
import dev.docassistant.operations.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.unit.DataSize;

@ExtendWith(OutputCaptureExtension.class)
class DocumentLibraryTest {

    private static final String FILE_SENTINEL = "SENTINEL-FILENAME-7f3a.pdf";
    private static final byte[] PDF = TestPdfs.pdf(List.of("Public sample page."));
    private static final ChunkToStore CHUNK = new ChunkToStore("a.pdf", 1, 0, "text", new float[] {1f}, "m");

    private final DocumentRepository repository = mock(DocumentRepository.class);
    private final KnowledgeIndex index = mock(KnowledgeIndex.class);
    private final UploadStore uploads = mock(UploadStore.class);
    private final IngestionQueue queue = mock(IngestionQueue.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private DocumentLibrary library;

    @BeforeEach
    void setUp() {
        IngestionProperties properties = new IngestionProperties(
                1000, 150, 1, DataSize.ofMegabytes(1), null, 2000, 20_000_000, Duration.ofMinutes(5));
        library = new DocumentLibrary(
                repository, index, uploads, queue, new TransactionTemplate(transactionManager), properties);
        when(repository.findActiveByHash(anyString())).thenReturn(Optional.empty());
    }

    // --- accept (WF-U) -------------------------------------------------------------------------------------

    @Test
    void acceptChecksHashesInsertsMovesThenEnqueuesInThatOrder(CapturedOutput output) {
        MockMultipartFile file = pdf(FILE_SENTINEL, PDF);

        Document accepted = library.accept(file);

        ArgumentCaptor<Document> inserted = ArgumentCaptor.forClass(Document.class);
        InOrder order = inOrder(repository, uploads, queue);
        order.verify(repository).findActiveByHash(anyString());
        order.verify(repository).insert(inserted.capture());
        order.verify(uploads).moveIn(file, accepted.id());
        order.verify(queue).enqueue(accepted.id());
        Document row = inserted.getValue();
        assertThat(row.status()).isEqualTo(Document.Status.PENDING);
        assertThat(row.fileName()).isEqualTo(FILE_SENTINEL);
        assertThat(row.sizeBytes()).isEqualTo(PDF.length);
        assertThat(row.contentHash()).hasSize(64).matches("[0-9a-f]+");
        assertThat(row.chunkCount()).isNull();
        assertThat(output.getAll())
                .containsPattern("document\\.accepted documentId=" + accepted.id() + " sizeBytes=" + PDF.length
                        + " durationMs=\\d+")
                .doesNotContain(FILE_SENTINEL);
    }

    @Test
    void identicalBytesGiveTheSameHashAndABlankNameIsUnnamed() {
        library.accept(pdf("   ", PDF));
        library.accept(pdf(null, PDF));

        ArgumentCaptor<Document> inserted = ArgumentCaptor.forClass(Document.class);
        verify(repository, times(2)).insert(inserted.capture());
        assertThat(inserted.getAllValues()).extracting(Document::fileName).containsOnly(DocumentLibrary.UNNAMED);
        assertThat(inserted.getAllValues().get(0).contentHash())
                .isEqualTo(inserted.getAllValues().get(1).contentHash());
    }

    @Test
    void aMissingPartIsMissingFileAndLeavesNothingBehind(CapturedOutput output) {
        assertRejected(() -> library.accept(null), ErrorCode.MISSING_FILE);
        assertThat(output.getAll()).contains("document.rejected code=MISSING_FILE sizeBytes=-");
    }

    @Test
    void anEmptyFileIsEmptyUpload() {
        assertRejected(() -> library.accept(pdf("a.pdf", new byte[0])), ErrorCode.EMPTY_UPLOAD);
    }

    @Test
    void aFileOverTheLimitIsFileTooLargeNamingTheLimit(CapturedOutput output) {
        byte[] big = new byte[1024 * 1024 + 1];
        System.arraycopy(PDF, 0, big, 0, PDF.length);

        assertThatThrownBy(() -> library.accept(pdf(FILE_SENTINEL, big)))
                .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                    assertThat(e.code()).isEqualTo(ErrorCode.FILE_TOO_LARGE);
                    assertThat(e.detail()).hasValue("The file is larger than the 1 MB limit.");
                });
        assertNothingStored();
        assertThat(output.getAll())
                .contains("document.rejected code=FILE_TOO_LARGE sizeBytes=" + big.length)
                .doesNotContain(FILE_SENTINEL);
    }

    @Test
    void bytesWithoutThePdfSignatureAreUnsupportedBeforeAnyHashLookup() {
        byte[] docx = "PK\u0003\u0004 renamed docx".getBytes(StandardCharsets.ISO_8859_1);

        assertRejected(() -> library.accept(pdf("report.pdf", docx)), ErrorCode.UNSUPPORTED_MEDIA_TYPE);
        verify(repository, never()).findActiveByHash(anyString());
    }

    @Test
    void anActiveDocumentWithTheSameHashIsADuplicate(CapturedOutput output) {
        UUID existing = UUID.randomUUID();
        when(repository.findActiveByHash(anyString())).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> library.accept(pdf(FILE_SENTINEL, PDF)))
                .isInstanceOfSatisfying(DuplicateDocumentException.class, e -> {
                    assertThat(e.code()).isEqualTo(ErrorCode.DUPLICATE_DOCUMENT);
                    assertThat(e.existingDocumentId()).isEqualTo(existing);
                    assertThat(e.properties()).containsEntry("existingDocumentId", existing);
                });
        assertNothingStored();
        assertThat(output.getAll())
                .contains("document.rejected code=DUPLICATE_DOCUMENT")
                .doesNotContain(FILE_SENTINEL);
    }

    @Test
    void aConcurrentDuplicateLosingTheInsertAnswersWithTheWinner() {
        UUID winner = UUID.randomUUID();
        when(repository.findActiveByHash(anyString())).thenReturn(Optional.empty(), Optional.of(winner));
        doThrow(new DuplicateKeyException("violates unique constraint \"documents_active_hash_uq\""))
                .when(repository)
                .insert(any());

        assertThatThrownBy(() -> library.accept(pdf("a.pdf", PDF)))
                .isInstanceOfSatisfying(
                        DuplicateDocumentException.class,
                        e -> assertThat(e.existingDocumentId()).isEqualTo(winner));
        verifyNoInteractions(uploads, queue);
    }

    @Test
    void aWinnerThatAlreadyLeftFreesTheHashAndTheInsertIsRetriedOnce() {
        doThrow(new DuplicateKeyException("violates unique constraint \"documents_active_hash_uq\""))
                .doNothing()
                .when(repository)
                .insert(any());

        Document accepted = library.accept(pdf("a.pdf", PDF));

        verify(repository, times(2)).insert(any());
        verify(queue).enqueue(accepted.id());
    }

    @Test
    void anotherUniqueViolationIsNotADuplicate() {
        doThrow(new DuplicateKeyException("violates unique constraint \"documents_pkey\""))
                .when(repository)
                .insert(any());

        assertThatThrownBy(() -> library.accept(pdf("a.pdf", PDF))).isInstanceOf(DuplicateKeyException.class);
        verifyNoInteractions(uploads, queue);
    }

    @Test
    void aFailedMoveRemovesTheRowAndIsNotQueued() {
        doThrow(new UploadStorageException(new java.io.IOException("disk full")))
                .when(uploads)
                .moveIn(any(), any());

        assertThatThrownBy(() -> library.accept(pdf("a.pdf", PDF)))
                .isInstanceOfSatisfying(
                        UploadStorageException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INTERNAL_ERROR));

        ArgumentCaptor<Document> inserted = ArgumentCaptor.forClass(Document.class);
        verify(repository).insert(inserted.capture());
        verify(repository).delete(inserted.getValue().id());
        verifyNoInteractions(queue);
    }

    // --- DocumentLifecycle ---------------------------------------------------------------------------------

    @Test
    void completeReadyStoresChunksAndTheChunkCountWhenStillProcessing() {
        UUID id = UUID.randomUUID();
        when(repository.lockStatus(id)).thenReturn(Optional.of(Document.Status.PROCESSING));

        assertThat(library.completeReady(id, 3, List.of(CHUNK, CHUNK))).isTrue();

        verify(index).storeAll(id, List.of(CHUNK, CHUNK));
        verify(repository).markReady(eq(id), eq(3), eq(2), any());
        verify(transactionManager).commit(any());
    }

    @Test
    void completeReadyStoresNothingWhenTheDocumentIsGoneOrNoLongerProcessing() {
        UUID gone = UUID.randomUUID();
        UUID failed = UUID.randomUUID();
        when(repository.lockStatus(gone)).thenReturn(Optional.empty());
        when(repository.lockStatus(failed)).thenReturn(Optional.of(Document.Status.FAILED));

        assertThat(library.completeReady(gone, 2, List.of(CHUNK))).isFalse();
        assertThat(library.completeReady(failed, 2, List.of(CHUNK))).isFalse();

        verify(index, never()).storeAll(any(), anyList());
        verify(repository, never()).markReady(any(), anyInt(), anyInt(), any());
    }

    @Test
    void aStorageFailureInTheReadyTransactionRollsBackAndPropagates() {
        UUID id = UUID.randomUUID();
        when(repository.lockStatus(id)).thenReturn(Optional.of(Document.Status.PROCESSING));
        doThrow(new IllegalStateException("db down")).when(index).storeAll(eq(id), anyList());

        assertThatThrownBy(() -> library.completeReady(id, 1, List.of(CHUNK)))
                .isInstanceOf(IllegalStateException.class);

        verify(transactionManager).rollback(any());
        verify(repository, never()).markReady(any(), anyInt(), anyInt(), any());
    }

    @Test
    void completeReadyRejectsANonPositivePageCount() {
        assertThatThrownBy(() -> library.completeReady(UUID.randomUUID(), 0, List.of(CHUNK)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void claimStatusFileNameAndMarkFailedDelegateToTheRepository() {
        UUID id = UUID.randomUUID();
        when(repository.transition(eq(id), eq(Document.Status.PENDING), eq(Document.Status.PROCESSING), any()))
                .thenReturn(true);
        when(repository.findStatus(id)).thenReturn(Optional.of(Document.Status.PROCESSING));
        when(repository.findFileName(id)).thenReturn(Optional.of("a.pdf"));
        when(repository.markFailed(eq(id), eq(Document.FailureReason.UNREADABLE_PDF), any()))
                .thenReturn(true);

        assertThat(library.claim(id)).isTrue();
        assertThat(library.stillProcessing(id)).isTrue();
        assertThat(library.fileName(id)).hasValue("a.pdf");
        assertThat(library.markFailed(id, Document.FailureReason.UNREADABLE_PDF))
                .isTrue();

        UUID other = UUID.randomUUID();
        when(repository.findStatus(other)).thenReturn(Optional.of(Document.Status.READY));
        assertThat(library.stillProcessing(other)).isFalse();
        assertThat(library.stillProcessing(UUID.randomUUID())).isFalse();
        assertThat(library.markFailed(other, Document.FailureReason.INTERRUPTED))
                .isFalse();
    }

    @Test
    void failAllUnfinishedRemovesTheChunksOfEveryInterruptedDocument() {
        UUID pending = UUID.randomUUID();
        UUID processing = UUID.randomUUID();
        when(repository.failAllUnfinished(any())).thenReturn(List.of(pending, processing));

        assertThat(library.failAllUnfinished()).containsExactly(pending, processing);

        verify(index).removeAll(pending);
        verify(index).removeAll(processing);
        verify(transactionManager).commit(any());
    }

    // --- library management (WF-L) ---------------------------------------------------------------------------

    @Test
    void deleteRemovesTheRowThenTheFileAndLogsTheCount(CapturedOutput output) {
        UUID id = UUID.randomUUID();
        when(repository.lockStatus(id)).thenReturn(Optional.of(Document.Status.PROCESSING));
        when(repository.countChunks(id)).thenReturn(0);

        library.delete(id);

        InOrder order = inOrder(repository, uploads);
        order.verify(repository).lockStatus(id);
        order.verify(repository).delete(id);
        order.verify(uploads).delete(id);
        assertThat(output.getAll())
                .contains("document.deleted documentId=" + id + " statusAtDeletion=processing chunksRemoved=0");
    }

    @Test
    void deletingAnUnknownDocumentIsNotFoundAndTouchesNoFile() {
        UUID id = UUID.randomUUID();
        when(repository.lockStatus(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> library.delete(id)).isInstanceOf(DocumentNotFoundException.class);

        verify(repository, never()).delete(any());
        verifyNoInteractions(uploads);
    }

    @Test
    void listAndGetComeFromTheRepository() {
        UUID known = UUID.randomUUID();
        Document document = document(known);
        when(repository.findAllNewestFirst()).thenReturn(List.of(document));
        when(repository.findById(any(UUID.class)))
                .thenAnswer(invocation ->
                        known.equals(invocation.getArgument(0)) ? Optional.of(document) : Optional.empty());

        assertThat(library.list()).containsExactly(document);
        assertThat(library.get(known)).isEqualTo(document);
        assertThatThrownBy(() -> library.get(UUID.randomUUID())).isInstanceOf(DocumentNotFoundException.class);
        assertThat(document.toString()).doesNotContain("secret-name");
    }

    // --- u2 readiness lookups (unchanged) ----------------------------------------------------------------------

    @Test
    void existingIdsReturnsOnlyTheIdsTheRepositoryKnows() {
        UUID known = UUID.randomUUID();
        UUID unknown = UUID.randomUUID();
        when(repository.existingIds(Set.of(known, unknown))).thenReturn(new HashSet<>(List.of(known)));

        assertThat(library.existingIds(Set.of(known, unknown))).containsExactly(known);
    }

    @Test
    void readyIdsSkipsDocumentsThatAreNotReady() {
        UUID ready = UUID.randomUUID();
        UUID processing = UUID.randomUUID();
        when(repository.readyIds(Set.of(ready, processing))).thenReturn(new HashSet<>(List.of(ready)));

        Set<UUID> result = library.readyIds(Set.of(ready, processing));

        assertThat(result).containsExactly(ready);
        assertThatThrownBy(() -> result.add(processing)).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void allReadyIdsMayBeEmpty() {
        when(repository.allReadyIds()).thenReturn(new HashSet<>());

        assertThat(library.allReadyIds()).isEmpty();
    }

    @Test
    void anEmptyInputSetIsPassedThroughAndGivesNothing() {
        when(repository.existingIds(Set.of())).thenReturn(Set.of());
        when(repository.readyIds(Set.of())).thenReturn(Set.of());

        assertThat(library.existingIds(Set.of())).isEmpty();
        assertThat(library.readyIds(Set.of())).isEmpty();
    }

    private void assertRejected(Runnable call, ErrorCode code) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(
                        CatalogueException.class, e -> assertThat(e.code()).isEqualTo(code));
        assertNothingStored();
    }

    private void assertNothingStored() {
        verify(repository, never()).insert(any());
        verifyNoInteractions(uploads, queue);
    }

    private static MockMultipartFile pdf(String name, byte[] bytes) {
        return new MockMultipartFile("file", name, "application/octet-stream", bytes);
    }

    private static Document document(UUID id) {
        Instant now = Instant.now();
        return new Document(id, "secret-name.pdf", "h", 1, Document.Status.READY, null, 2, 4, now, now);
    }
}
