package dev.docassistant.answering;

import dev.docassistant.answering.Answer.Reason;
import dev.docassistant.answering.QuestionValidator.ValidQuestion;
import dev.docassistant.answering.ReplyInterpreter.Interpretation;
import dev.docassistant.documents.DocumentLibrary;
import dev.docassistant.gateway.ChatReply;
import dev.docassistant.gateway.ModelBusyException;
import dev.docassistant.gateway.ModelGateway;
import dev.docassistant.gateway.ModelUnavailableException;
import dev.docassistant.index.KnowledgeIndex;
import dev.docassistant.index.RetrievedChunk;
import dev.docassistant.index.ScanSettings;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Answers a question from the indexed chunks, following WF-A (u2 functional-spec). Every step before the
 * question embedding needs no model, so validation errors, unknown IDs and the no-searchable-documents answer
 * still work while LM Studio is down (BR9.3).
 *
 * <ol>
 *   <li>Validate the request (A2-A3), then resolve the scope to ready document IDs (A4-A5). An empty scope is
 *       the no-searchable-documents answer, with no model call (BR7.3).
 *   <li>Embed the question (A6), search up to {@code topK} chunks within the scope (A7), and keep those scoring
 *       at least the relevance threshold as Sources {@code S1..Sn} (A8). None is the not-in-documents answer,
 *       with no chat call (BR7.6).
 *   <li>Build the prompt (A9), call the chat model (A10), interpret the reply (A11) and build citations from the
 *       Sources' stored metadata (A12). A decline, no valid label, a blank or a truncated reply is the
 *       not-in-documents answer, with none of the model's text (BR8.7).
 * </ol>
 *
 * Model failures propagate: {@link ModelUnavailableException} is {@code 503 LLM_UNAVAILABLE} and {@link
 * ModelBusyException} is {@code 429 LLM_BUSY}; no partial answer is returned (BR9.1). Log lines carry IDs,
 * scores, counts and timings only, never question, chunk, reply or answer text (BR10.1).
 */
public class QuestionAnswering {

    /** The fixed not-in-documents message (contract C1 {@code AnswerResponse.answer}; FR4.11). */
    public static final String NOT_FOUND_MESSAGE = Answer.NOT_IN_DOCUMENTS_MESSAGE;

    /** The fixed no-searchable-documents message (FR4.12). */
    public static final String NO_SEARCHABLE_MESSAGE = Answer.NO_SEARCHABLE_MESSAGE;

    private static final Logger LOG = LoggerFactory.getLogger(QuestionAnswering.class);

    private final ModelGateway gateway;
    private final KnowledgeIndex index;
    private final PromptBuilder promptBuilder;
    private final CitationAssembler citationAssembler;
    private final QuestionValidator validator;
    private final ScopeResolver scopeResolver;
    private final int topK;
    private final double relevanceThreshold;
    private final ScanSettings scanSettings;

    public QuestionAnswering(
            ModelGateway gateway,
            KnowledgeIndex index,
            DocumentLibrary library,
            PromptBuilder promptBuilder,
            CitationAssembler citationAssembler,
            AnsweringProperties properties) {
        this.gateway = gateway;
        this.index = index;
        this.promptBuilder = promptBuilder;
        this.citationAssembler = citationAssembler;
        this.validator = new QuestionValidator(properties.maxDocumentIds());
        this.scopeResolver = new ScopeResolver(library);
        this.topK = properties.topK();
        this.relevanceThreshold = properties.relevanceThreshold();
        this.scanSettings = properties.search().toScanSettings();
    }

    public Answer answer(QuestionRequest request) {
        Timings timings = new Timings();

        ValidQuestion question;
        Set<UUID> scope;
        try {
            question = validator.validate(request);
            scope = scopeResolver.resolve(question.documentIds());
        } catch (InvalidQuestionException e) {
            LOG.info("question.rejected code={} field={}", e.code(), e.field());
            throw e;
        } catch (UnknownDocumentIdsException e) {
            LOG.info(
                    "question.rejected code={} unknownCount={}",
                    e.code(),
                    e.unknownIds().size());
            throw e;
        }
        timings.scopeMs = timings.lap();
        if (scope.isEmpty()) {
            return completed(Answer.noSearchableDocuments(), timings, 0, 0, 0);
        }

        float[] query;
        try {
            query = gateway.embedQuery(question.text());
        } catch (ModelUnavailableException e) {
            failed("embedding", e.kind().logValue(), timings);
            throw e;
        }
        timings.embedMs = timings.lap();

        List<RetrievedChunk> retrieved = index.search(query, topK, scope, scanSettings);
        timings.searchMs = timings.lap();
        List<RetrievedChunk> sources = qualifying(retrieved);
        if (sources.isEmpty()) {
            return completed(Answer.notInDocuments(Reason.BELOW_THRESHOLD), timings, retrieved.size(), 0, 0);
        }

        ChatReply reply;
        try {
            reply = gateway.chat(promptBuilder.systemPrompt(), promptBuilder.userPrompt(question.text(), sources));
        } catch (ModelBusyException e) {
            failed("chat_queue", "busy", timings);
            throw e;
        } catch (ModelUnavailableException e) {
            failed("chat", e.kind().logValue(), timings);
            throw e;
        }
        timings.chatMs = timings.lap();

        Interpretation interpretation = ReplyInterpreter.interpret(reply.text(), reply.finishReason(), sources.size());
        if (interpretation.outcome() != Answer.Outcome.ANSWERED) {
            return completed(
                    Answer.notInDocuments(interpretation.reason()),
                    timings,
                    retrieved.size(),
                    sources.size(),
                    interpretation.invalidLabelCount());
        }
        List<Citation> citations = citationAssembler.assemble(interpretation.validLabels(), sources);
        return completed(
                Answer.answered(interpretation.cleanedText(), citations),
                timings,
                retrieved.size(),
                sources.size(),
                interpretation.invalidLabelCount());
    }

    /** Sources are the retrieved chunks scoring at least the threshold, kept in score order (BR7.5). */
    private List<RetrievedChunk> qualifying(List<RetrievedChunk> retrieved) {
        List<RetrievedChunk> sources = new ArrayList<>(retrieved.size());
        for (RetrievedChunk chunk : retrieved) {
            if (chunk.score() >= relevanceThreshold) {
                sources.add(chunk);
                LOG.info(
                        "retrieval.source chunkId={} score={} label=S{}",
                        chunk.chunkId(),
                        score(chunk),
                        sources.size());
            } else {
                LOG.debug("retrieval.below_threshold chunkId={} score={}", chunk.chunkId(), score(chunk));
            }
        }
        return sources;
    }

    private static Answer completed(Answer answer, Timings timings, int retrieved, int qualifying, int invalidLabels) {
        LOG.info(
                "question.completed outcome={} reason={} retrieved={} qualifying={} cited={} invalidLabels={}"
                        + " scopeMs={} embedMs={} searchMs={} chatMs={} totalMs={}",
                answer.outcome(),
                answer.reason().logValue(),
                retrieved,
                qualifying,
                answer.citations().size(),
                invalidLabels,
                timings.scopeMs,
                timings.embedMs,
                timings.searchMs,
                timings.chatMs,
                timings.total());
        return answer;
    }

    private static void failed(String step, String kind, Timings timings) {
        LOG.warn("question.failed step={} kind={} durationMs={}", step, kind, timings.total());
    }

    private static String score(RetrievedChunk chunk) {
        return "%.4f".formatted(chunk.score());
    }

    /** Step timings in milliseconds (observability-design section 1); {@code chatMs} includes the queue wait. */
    private static final class Timings {
        private final long started = System.nanoTime();
        private long lapStarted = started;
        private long scopeMs;
        private long embedMs;
        private long searchMs;
        private long chatMs;

        long lap() {
            long now = System.nanoTime();
            long elapsed = (now - lapStarted) / 1_000_000;
            lapStarted = now;
            return elapsed;
        }

        long total() {
            return (System.nanoTime() - started) / 1_000_000;
        }
    }
}
