package dev.docassistant.answering;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The question endpoint of contract C1 ({@code POST /api/v1/questions}).
 *
 * <p>Documented responses (u4's springdoc annotations take these over):
 *
 * <ul>
 *   <li>{@code 200}: answered ({@code answered=true}, at least one citation) or not-found ({@code
 *       answered=false}, a fixed message, no citations). Both are 200. No similarity score anywhere.
 *   <li>{@code 400}: {@code INVALID_QUESTION} (blank or over 2,000 characters; {@code documentIds} empty or over
 *       100), {@code UNKNOWN_DOCUMENT_IDS} (with {@code unknownDocumentIds}), {@code MALFORMED_REQUEST} (not
 *       JSON, a wrongly typed field such as a non-UUID ID, or a body over 64 KB).
 *   <li>{@code 401}: missing or wrong API key.
 *   <li>{@code 429}: {@code LLM_BUSY}, with {@code Retry-After: 5}; the chat model was busy with another
 *       question for the whole queue wait (u2 contract C1 addition).
 *   <li>{@code 503}: {@code LLM_UNAVAILABLE}; the question's embedding or chat call failed or timed out.
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/questions")
class QuestionController {

    private final QuestionAnswering questionAnswering;

    QuestionController(QuestionAnswering questionAnswering) {
        this.questionAnswering = questionAnswering;
    }

    @PostMapping
    AnswerResponse ask(@Valid @RequestBody QuestionRequest request) {
        return AnswerResponse.from(questionAnswering.answer(request));
    }
}
