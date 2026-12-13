package dev.docassistant.answering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import dev.docassistant.answering.Answer.Outcome;
import dev.docassistant.answering.Answer.Reason;
import dev.docassistant.documents.DocumentLibrary;
import dev.docassistant.gateway.ChatReply;
import dev.docassistant.gateway.ModelBusyException;
import dev.docassistant.gateway.ModelUnavailableException;
import dev.docassistant.index.KnowledgeIndex;
import dev.docassistant.index.RetrievedChunk;
import dev.docassistant.index.ScanSettings;
import dev.docassistant.operations.ErrorCode;
import dev.docassistant.support.FakeModelGateway;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class QuestionAnsweringTest {

    private static final UUID DOC = UUID.randomUUID();
    private static final UUID OTHER = UUID.randomUUID();

    private final FakeModelGateway gateway = new FakeModelGateway();
    private final KnowledgeIndex index = mock(KnowledgeIndex.class);
    private final DocumentLibrary library = mock(DocumentLibrary.class);
    private final QuestionAnswering answering = new QuestionAnswering(
            gateway, index, library, new PromptBuilder(), new CitationAssembler(200), AnsweringProperties.defaults());

    @BeforeEach
    void wholeLibraryIsReady() {
        when(library.allReadyIds()).thenReturn(Set.of(DOC, OTHER));
    }

    @Test
    void answeredQuestionEmbedsOnceChatsOnceAndCitesTheReferencedSource() {
        retrieves(chunk(1, "Intro text.", 0.70), chunk(2, "The launch is on 14 March 2027.", 0.90));
        gateway.answerWith((system, user) -> "It launches on 14 March 2027 [S2].");

        Answer answer = answering.answer(new QuestionRequest("When is the launch?", null));

        assertThat(calls()).containsExactly(1, 1);
        assertThat(answer.outcome()).isEqualTo(Outcome.ANSWERED);
        assertThat(answer.answered()).isTrue();
        assertThat(answer.answer()).isEqualTo("It launches on 14 March 2027 [S2].");
        assertThat(answer.citations()).extracting(Citation::page).containsExactly(2);
        assertThat(answer.citations().get(0).documentId()).isEqualTo(DOC);
    }

    @Test
    void invalidLabelsAreStrippedFromAnAnsweredReply() {
        retrieves(chunk(1, "a", 0.8), chunk(2, "b", 0.7));
        gateway.answerWith((system, user) -> "Fact [S2][S9].");

        Answer answer = answering.answer(new QuestionRequest("q", null));

        assertThat(answer.answer()).isEqualTo("Fact [S2].");
        assertThat(answer.citations()).extracting(Citation::page).containsExactly(2);
    }

    @Test
    void searchIsBoundedByTopKAndScopedToTheReadyDocumentsWithTheScanSettings() {
        retrieves(chunk(1, "a", 0.8));

        answering.answer(new QuestionRequest("q", null));

        verify(index).search(any(), eq(5), eq(Set.of(DOC, OTHER)), eq(ScanSettings.DEFAULTS));
    }

    @Test
    void scopedQuestionPassesOnlyTheReadyIdsToTheSearch() {
        UUID processing = UUID.randomUUID();
        when(library.existingIds(Set.of(DOC, processing))).thenReturn(Set.of(DOC, processing));
        when(library.readyIds(Set.of(DOC, processing))).thenReturn(Set.of(DOC));
        retrieves(chunk(1, "a", 0.8));

        Answer answer = answering.answer(new QuestionRequest("q", List.of(DOC, processing, DOC)));

        assertThat(answer.answered()).isTrue();
        verify(index).search(any(), eq(5), eq(Set.of(DOC)), any());
        verify(library, never()).allReadyIds();
    }

    @Test
    void anAllProcessingFilterGivesTheNoSearchableAnswerWithoutAnyModelCall() {
        UUID processing = UUID.randomUUID();
        when(library.existingIds(Set.of(processing))).thenReturn(Set.of(processing));
        when(library.readyIds(Set.of(processing))).thenReturn(Set.of());

        Answer answer = answering.answer(new QuestionRequest("q", List.of(processing)));

        assertNoSearchable(answer);
        assertThat(calls()).containsExactly(0, 0);
        verifyNoInteractions(index);
    }

    @Test
    void anEmptyLibraryGivesTheNoSearchableAnswerWithoutAnyModelCall() {
        when(library.allReadyIds()).thenReturn(Set.of());

        Answer answer = answering.answer(new QuestionRequest("q", null));

        assertNoSearchable(answer);
        assertThat(calls()).containsExactly(0, 0);
    }

    @Test
    void unknownIdsAreRejectedBeforeAnyModelCall() {
        UUID unknown = UUID.randomUUID();
        when(library.existingIds(Set.of(DOC, unknown))).thenReturn(Set.of(DOC));

        assertThatThrownBy(() -> answering.answer(new QuestionRequest("q", List.of(DOC, unknown))))
                .isInstanceOfSatisfying(UnknownDocumentIdsException.class, e -> {
                    assertThat(e.code()).isEqualTo(ErrorCode.UNKNOWN_DOCUMENT_IDS);
                    assertThat(e.unknownIds()).containsExactly(unknown);
                    assertThat(e.properties()).containsEntry("unknownDocumentIds", List.of(unknown));
                });
        assertThat(calls()).containsExactly(0, 0);
        verifyNoInteractions(index);
    }

    @Test
    void noChunkAtTheThresholdGivesNotInDocumentsWithoutAChatCall() {
        retrieves(chunk(1, "a", 0.5499), chunk(2, "b", -0.2));

        Answer answer = answering.answer(new QuestionRequest("Unrelated question?", null));

        assertNotInDocuments(answer, Reason.BELOW_THRESHOLD);
        assertThat(calls()).containsExactly(1, 0);
    }

    @Test
    void zeroRetrievedChunksGivesNotInDocumentsWithoutAChatCall() {
        retrieves();

        Answer answer = answering.answer(new QuestionRequest("q", null));

        assertNotInDocuments(answer, Reason.BELOW_THRESHOLD);
        assertThat(calls()).containsExactly(1, 0);
    }

    @Test
    void aScoreOfExactlyTheThresholdQualifiesAndOnlyQualifyingChunksAreSources() {
        retrieves(chunk(1, "Exactly at the threshold.", 0.55), chunk(2, "Just below the threshold.", 0.5499));
        String[] prompt = new String[1];
        gateway.answerWith((system, user) -> {
            prompt[0] = user;
            return "Answer [S1].";
        });

        Answer answer = answering.answer(new QuestionRequest("q", null));

        assertThat(answer.answered()).isTrue();
        assertThat(prompt[0])
                .contains("<source id=\"S1\">\nExactly at the threshold.")
                .doesNotContain("Just below")
                .doesNotContain("S2");
    }

    @Test
    void aDeclineGivesTheFixedMessageAndNoneOfTheModelsText() {
        retrieves(chunk(1, "a", 0.8));
        gateway.answerWith((system, user) -> "Probably June [S1]. NOT_FOUND");

        Answer answer = answering.answer(new QuestionRequest("q", null));

        assertNotInDocuments(answer, Reason.DECLINED);
        assertThat(answer.answer()).doesNotContain("June");
        assertThat(calls()).containsExactly(1, 1);
    }

    @Test
    void aReplyCitingOnlyAnUnsuppliedLabelIsNotFound() {
        retrieves(chunk(1, "a", 0.8));
        gateway.answerWith((system, user) -> "Made up [S9].");

        Answer answer = answering.answer(new QuestionRequest("q", null));

        assertNotInDocuments(answer, Reason.NO_VALID_LABEL);
        assertThat(answer.answer()).doesNotContain("Made up");
    }

    @Test
    void aTruncatedReplyIsNotFound() {
        retrieves(chunk(1, "a", 0.8));
        gateway.replyWith((system, user) -> new ChatReply("It is [S1] and then", Optional.of("length")));

        Answer answer = answering.answer(new QuestionRequest("q", null));

        assertNotInDocuments(answer, Reason.TRUNCATED);
    }

    @Test
    void promptCarriesTheStrippedQuestionAndTheLabelledSources() {
        retrieves(chunk(4, "Chunk body four.", 0.9));
        String[] seen = new String[2];
        gateway.answerWith((system, user) -> {
            seen[0] = system;
            seen[1] = user;
            return "ok [S1]";
        });

        answering.answer(new QuestionRequest("  What is in chunk four?  ", null));

        assertThat(seen[0]).isEqualTo(new PromptBuilder().systemPrompt());
        assertThat(seen[1])
                .contains("<source id=\"S1\">")
                .contains("Chunk body four.")
                .endsWith("Question: What is in chunk four?\n");
    }

    @Test
    void invalidQuestionIsRejectedBeforeAnyLookup() {
        assertThatThrownBy(() -> answering.answer(new QuestionRequest("   ", null)))
                .isInstanceOfSatisfying(
                        InvalidQuestionException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_QUESTION));
        verifyNoInteractions(library, index);
    }

    @Test
    void withTheModelDownTheNoModelPathsStillWorkAndAnEmbeddedQuestionGets503() {
        gateway.failEveryCallWith(
                () -> new ModelUnavailableException(ModelUnavailableException.Kind.CONNECTION, "down", null));
        UUID unknown = UUID.randomUUID();
        when(library.existingIds(Set.of(unknown))).thenReturn(Set.of());
        UUID processing = UUID.randomUUID();
        when(library.existingIds(Set.of(processing))).thenReturn(Set.of(processing));
        when(library.readyIds(Set.of(processing))).thenReturn(Set.of());

        assertThatThrownBy(() -> answering.answer(new QuestionRequest(" ", null)))
                .isInstanceOf(InvalidQuestionException.class);
        assertThatThrownBy(() -> answering.answer(new QuestionRequest("q", List.of(unknown))))
                .isInstanceOf(UnknownDocumentIdsException.class);
        assertNoSearchable(answering.answer(new QuestionRequest("q", List.of(processing))));
        assertThatThrownBy(() -> answering.answer(new QuestionRequest("q", null)))
                .isInstanceOfSatisfying(
                        ModelUnavailableException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.LLM_UNAVAILABLE));
        verify(index, never()).search(any(), anyInt(), any(), any());
    }

    @Test
    void aChatFailureSurfacesAsModelUnavailable() {
        retrieves(chunk(1, "a", 0.8));
        gateway.replyWith((system, user) -> {
            throw new ModelUnavailableException(ModelUnavailableException.Kind.TIMEOUT, "timed out", null);
        });

        assertThatThrownBy(() -> answering.answer(new QuestionRequest("q", null)))
                .isInstanceOf(ModelUnavailableException.class);
    }

    @Test
    void aBusyChatModelSurfacesAsModelBusy() {
        retrieves(chunk(1, "a", 0.8));
        gateway.replyWith((system, user) -> {
            throw new ModelBusyException("busy");
        });

        assertThatThrownBy(() -> answering.answer(new QuestionRequest("q", null)))
                .isInstanceOfSatisfying(
                        ModelBusyException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.LLM_BUSY));
        assertThat(calls()).containsExactly(1, 1);
    }

    @Test
    void answerNeverPrintsItsText() {
        Answer answer = Answer.answered("secret answer [S1]", List.of(new Citation(DOC, "f.pdf", 1, "x")));

        assertThat(answer.toString()).doesNotContain("secret");
        assertThatThrownBy(() -> Answer.answered("no citations", List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Answer(Outcome.NOT_IN_DOCUMENTS, Reason.NONE, "x", List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private void retrieves(RetrievedChunk... chunks) {
        when(index.search(any(), anyInt(), any(), any())).thenReturn(List.of(chunks));
    }

    private List<Integer> calls() {
        return List.of(gateway.embedQueryCalls(), gateway.chatCalls());
    }

    private static void assertNotInDocuments(Answer answer, Reason reason) {
        assertThat(answer.outcome()).isEqualTo(Outcome.NOT_IN_DOCUMENTS);
        assertThat(answer.reason()).isEqualTo(reason);
        assertThat(answer.answered()).isFalse();
        assertThat(answer.answer()).isEqualTo(QuestionAnswering.NOT_FOUND_MESSAGE);
        assertThat(answer.citations()).isEmpty();
    }

    private static void assertNoSearchable(Answer answer) {
        assertThat(answer.outcome()).isEqualTo(Outcome.NO_SEARCHABLE_DOCUMENTS);
        assertThat(answer.answered()).isFalse();
        assertThat(answer.answer()).isEqualTo(QuestionAnswering.NO_SEARCHABLE_MESSAGE);
        assertThat(answer.citations()).isEmpty();
    }

    private static RetrievedChunk chunk(int page, String text, double score) {
        return new RetrievedChunk(UUID.randomUUID(), DOC, "doc.pdf", page, text, score);
    }
}
