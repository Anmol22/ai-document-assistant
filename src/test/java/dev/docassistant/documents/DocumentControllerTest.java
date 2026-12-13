package dev.docassistant.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.docassistant.operations.ErrorCode;
import dev.docassistant.security.ApiKeyFilter;
import dev.docassistant.security.ApiKeyProperties;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.request.ConfigurableSmartRequestBuilder;
import org.springframework.util.unit.DataSize;

/** The document endpoints over a mocked library, behind the real API key filter. */
@WebMvcTest(DocumentController.class)
@Import(DocumentControllerTest.KeyFilter.class)
class DocumentControllerTest {

    private static final String KEY = "controller-test-key";
    private static final String FILE_SENTINEL = "SENTINEL-FILENAME-7f3a.pdf";

    @TestConfiguration(proxyBeanMethods = false)
    static class KeyFilter {

        @Bean
        ApiKeyFilter apiKeyFilter() {
            return new ApiKeyFilter(new ApiKeyProperties(KEY));
        }
    }

    @Autowired
    MockMvc mvc;

    @MockitoBean
    DocumentLibrary library;

    @Test
    void uploadReturns202WithBodyAndLocation() throws Exception {
        UUID id = UUID.randomUUID();
        when(library.accept(any())).thenReturn(document(id, "report.pdf", Document.Status.PENDING));

        mvc.perform(withKey(multipart("/api/v1/documents")
                        .file(new MockMultipartFile("file", "report.pdf", "application/pdf", new byte[] {1, 2, 3}))))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Location", "/api/v1/documents/" + id))
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.status").value("pending"))
                .andExpect(jsonPath("$.fileName").value("report.pdf"));
    }

    @Test
    void anUploadWithoutTheFilePartReachesTheLibraryAsMissing() throws Exception {
        when(library.accept(isNull())).thenThrow(UploadRejectedException.of(ErrorCode.MISSING_FILE));

        mvc.perform(withKey(multipart("/api/v1/documents")
                        .file(new MockMultipartFile("other", FILE_SENTINEL, "application/pdf", new byte[] {1}))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MISSING_FILE"));
    }

    @Test
    void everyUploadRejectionRendersItsCodeWithoutTheFileName() throws Exception {
        List<RuntimeException> rejections = List.of(
                UploadRejectedException.of(ErrorCode.EMPTY_UPLOAD),
                UploadRejectedException.tooLarge(DataSize.ofMegabytes(50)),
                UploadRejectedException.of(ErrorCode.UNSUPPORTED_MEDIA_TYPE),
                new DuplicateDocumentException(UUID.fromString("00000000-0000-0000-0000-0000000000bb")),
                new UploadStorageException(new java.io.IOException(FILE_SENTINEL)));
        List<Integer> statuses = List.of(400, 413, 415, 409, 500);
        for (int i = 0; i < rejections.size(); i++) {
            doThrow(rejections.get(i)).when(library).accept(any());

            MvcResult result = mvc.perform(withKey(multipart("/api/v1/documents")
                            .file(new MockMultipartFile("file", FILE_SENTINEL, "application/pdf", new byte[] {1}))))
                    .andExpect(status().is(statuses.get(i)))
                    .andReturn();

            assertThat(result.getResponse().getContentAsString()).doesNotContain(FILE_SENTINEL);
        }
        mvc.perform(withKey(multipart("/api/v1/documents")
                        .file(new MockMultipartFile("file", "a.pdf", "application/pdf", new byte[] {1}))))
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));
    }

    @Test
    void theDuplicateResponseNamesTheExistingDocument() throws Exception {
        UUID existing = UUID.randomUUID();
        when(library.accept(any())).thenThrow(new DuplicateDocumentException(existing));

        mvc.perform(withKey(multipart("/api/v1/documents")
                        .file(new MockMultipartFile("file", "a.pdf", "application/pdf", new byte[] {1}))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_DOCUMENT"))
                .andExpect(jsonPath("$.existingDocumentId").value(existing.toString()));
    }

    @Test
    void theFileTooLargeDetailNamesTheLimit() throws Exception {
        when(library.accept(any())).thenThrow(UploadRejectedException.tooLarge(DataSize.ofMegabytes(50)));

        mvc.perform(withKey(multipart("/api/v1/documents")
                        .file(new MockMultipartFile("file", "a.pdf", "application/pdf", new byte[] {1}))))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.detail").value("The file is larger than the 50 MB limit."));
    }

    @Test
    void statusLookupReturnsTheDocumentWithItsChunkCount() throws Exception {
        UUID id = UUID.randomUUID();
        Document ready = new Document(
                id,
                "a.pdf",
                "h",
                3,
                Document.Status.READY,
                null,
                3,
                7,
                Instant.parse("2026-11-15T10:00:00Z"),
                Instant.now());
        when(library.get(id)).thenReturn(ready);

        mvc.perform(withKey(get("/api/v1/documents/{id}", id)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ready"))
                .andExpect(jsonPath("$.pageCount").value(3))
                .andExpect(jsonPath("$.chunkCount").value(7))
                .andExpect(jsonPath("$.uploadedAt").value("2026-11-15T10:00:00Z"));
    }

    @Test
    void unknownIdGives404WithTheCatalogueCode() throws Exception {
        UUID id = UUID.randomUUID();
        when(library.get(id)).thenThrow(new DocumentNotFoundException(id));

        mvc.perform(withKey(get("/api/v1/documents/{id}", id)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("DOCUMENT_NOT_FOUND"))
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void failedDocumentShowsItsReason() throws Exception {
        UUID id = UUID.randomUUID();
        Document failed = new Document(
                id,
                "a.pdf",
                "h",
                3,
                Document.Status.FAILED,
                Document.FailureReason.UNREADABLE_PDF,
                null,
                null,
                Instant.now(),
                Instant.now());
        when(library.get(id)).thenReturn(failed);

        mvc.perform(withKey(get("/api/v1/documents/{id}", id)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.failureReason").value("UNREADABLE_PDF"))
                .andExpect(jsonPath("$.chunkCount").doesNotExist());
    }

    @Test
    void malformedIdIsABadRequest() throws Exception {
        mvc.perform(withKey(get("/api/v1/documents/not-a-uuid"))).andExpect(status().isBadRequest());
        mvc.perform(withKey(delete("/api/v1/documents/not-a-uuid"))).andExpect(status().isBadRequest());
    }

    @Test
    void anEmptyLibraryListsAsAnEmptyArray() throws Exception {
        when(library.list()).thenReturn(List.of());

        MvcResult result = mvc.perform(withKey(get("/api/v1/documents")))
                .andExpect(status().isOk())
                .andReturn();

        assertThat(result.getResponse().getContentAsString()).isEqualTo("[]");
    }

    @Test
    void theListKeepsTheLibraryOrder() throws Exception {
        UUID newer = UUID.randomUUID();
        UUID older = UUID.randomUUID();
        when(library.list())
                .thenReturn(List.of(
                        document(newer, "new.pdf", Document.Status.READY),
                        document(older, "old.pdf", Document.Status.FAILED)));

        mvc.perform(withKey(get("/api/v1/documents")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(newer.toString()))
                .andExpect(jsonPath("$[1].id").value(older.toString()));
    }

    @Test
    void deleteIs204AndAnUnknownIdIs404() throws Exception {
        UUID known = UUID.randomUUID();
        UUID unknown = UUID.randomUUID();
        doThrow(new DocumentNotFoundException(unknown)).when(library).delete(unknown);

        mvc.perform(withKey(delete("/api/v1/documents/{id}", known))).andExpect(status().isNoContent());
        mvc.perform(withKey(delete("/api/v1/documents/{id}", unknown)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("DOCUMENT_NOT_FOUND"));
        verify(library).delete(known);
    }

    @Test
    void theNewEndpointsRequireTheApiKey() throws Exception {
        UUID id = UUID.randomUUID();

        mvc.perform(get("/api/v1/documents")).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/v1/documents/{id}", id)).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/v1/documents/{id}", id).header(ApiKeyFilter.HEADER, "wrong"))
                .andExpect(status().isUnauthorized());
        mvc.perform(multipart("/api/v1/documents")
                        .file(new MockMultipartFile("file", "a.pdf", "application/pdf", new byte[] {1})))
                .andExpect(status().isUnauthorized());
        verify(library, never()).delete(any());
        verify(library, never()).list();
    }

    private static RequestBuilder withKey(ConfigurableSmartRequestBuilder<?> request) {
        return request.with(httpRequest -> {
            httpRequest.addHeader(ApiKeyFilter.HEADER, KEY);
            return httpRequest;
        });
    }

    private static Document document(UUID id, String fileName, Document.Status status) {
        Instant now = Instant.now();
        Document.FailureReason reason = status == Document.Status.FAILED ? Document.FailureReason.INTERRUPTED : null;
        return new Document(id, fileName, "a".repeat(64), 3, status, reason, null, null, now, now);
    }
}
