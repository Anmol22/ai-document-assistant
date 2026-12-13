package dev.docassistant.answering;

import dev.docassistant.documents.DocumentLibrary;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Resolves the documents a question may search, before any model call (WF-A steps A4-A5; BR7.1-BR7.3). It
 * reads document status through {@link DocumentLibrary} only and never writes.
 *
 * <ul>
 *   <li>No {@code documentIds}: every ready document in the library.
 *   <li>With {@code documentIds}: any ID that names no document raises {@link UnknownDocumentIdsException}
 *       listing them in request order; otherwise the ready ones among them. Existing documents that are not
 *       ready are skipped silently.
 * </ul>
 *
 * The result may be empty, which means nothing in scope is searchable.
 */
final class ScopeResolver {

    private final DocumentLibrary library;

    ScopeResolver(DocumentLibrary library) {
        this.library = library;
    }

    Set<UUID> resolve(Optional<Set<UUID>> documentIds) {
        if (documentIds.isEmpty()) {
            return library.allReadyIds();
        }
        Set<UUID> requested = documentIds.get();
        Set<UUID> existing = library.existingIds(requested);
        List<UUID> unknown = new ArrayList<>();
        for (UUID id : requested) {
            if (!existing.contains(id)) {
                unknown.add(id);
            }
        }
        if (!unknown.isEmpty()) {
            throw new UnknownDocumentIdsException(unknown);
        }
        return library.readyIds(requested);
    }
}
