package dev.docassistant.documents;

import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Document endpoints of contract C1 ({@code /api/v1/documents}): upload, list, status and delete. Every one sits
 * under the API key filter.
 */
@RestController
@RequestMapping("/api/v1/documents")
class DocumentController {

    private final DocumentLibrary library;

    DocumentController(DocumentLibrary library) {
        this.library = library;
    }

    /** The part is optional here so a missing part reaches the library's own {@code MISSING_FILE} (BR11.1). */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<DocumentResponse> upload(@RequestParam(value = "file", required = false) MultipartFile file) {
        Document document = library.accept(file);
        return ResponseEntity.accepted()
                .location(URI.create("/api/v1/documents/" + document.id()))
                .body(DocumentResponse.from(document));
    }

    /** Every document, newest first; an empty library is {@code []} (BR15.1). */
    @GetMapping
    List<DocumentResponse> list() {
        return library.list().stream().map(DocumentResponse::from).toList();
    }

    @GetMapping("/{id}")
    DocumentResponse get(@PathVariable UUID id) {
        return DocumentResponse.from(library.get(id));
    }

    /** {@code 204} in any state; {@code 404 DOCUMENT_NOT_FOUND} for an unknown ID (BR15.2). */
    @DeleteMapping("/{id}")
    ResponseEntity<Void> delete(@PathVariable UUID id) {
        library.delete(id);
        return ResponseEntity.noContent().build();
    }
}
