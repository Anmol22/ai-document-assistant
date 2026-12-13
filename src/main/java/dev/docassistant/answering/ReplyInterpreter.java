package dev.docassistant.answering;

import dev.docassistant.answering.Answer.Outcome;
import dev.docassistant.answering.Answer.Reason;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the chat model's reply (WF-B; BR8.2-BR8.6; NFR3.3, NFR3.6, NFR12.10). A pure function of the reply
 * text, its finish reason and the number of sources supplied: the prompt has no influence on it, so a
 * document that talks the model into something still cannot produce a citation (security-design section 1).
 *
 * <p>The checks run in this order; the first that applies decides the outcome:
 *
 * <ol>
 *   <li>Empty or whitespace-only text: {@code blank_reply}.
 *   <li>Finish reason {@code length} (cut off by the token limit): {@code truncated}. A missing finish
 *       reason counts as complete.
 *   <li>The decline token {@code NOT_FOUND}, upper case, with no letter, digit or underscore on either side,
 *       anywhere in the reply: {@code declined}, whatever else the reply holds.
 *   <li>No valid label: {@code no_valid_label}.
 *   <li>Blank once every label bracket is removed: {@code blank_reply}.
 *   <li>Otherwise answered.
 * </ol>
 *
 * <p>Label grammar (security-design section 2, plan review note "Mixed brackets"): a <em>label bracket</em> is
 * {@code [} item ({@code ,} item)* {@code ]} where every item is {@code S} or {@code s} followed by digits, with
 * horizontal spaces allowed around items and commas. Inside a label bracket, an item is valid only when it is
 * {@code S<k>} with no leading zero and {@code 1 <= k <= n}. Invalid items are removed from their bracket and
 * a bracket left empty is dropped together with the horizontal space before it; a bracket with no invalid item
 * is kept exactly as written. Anything else ({@code (S2)}, {@code S2}, {@code [S 2]}, {@code [S2a]},
 * {@code [S1, foo]}) is plain text. The invalid-label count is the number of items removed.
 */
final class ReplyInterpreter {

    private static final String ITEM = "[Ss][0-9]+";
    private static final Pattern LABEL_BRACKET = Pattern.compile("\\[\\h*" + ITEM + "\\h*(?:,\\h*" + ITEM + "\\h*)*]");
    private static final Pattern VALID_ITEM = Pattern.compile("[Ss]([1-9][0-9]{0,8})");
    private static final Pattern DECLINE = Pattern.compile("(?<![A-Za-z0-9_])NOT_FOUND(?![A-Za-z0-9_])");
    private static final String TRUNCATED_FINISH_REASON = "length";

    /**
     * What the service reads from one reply.
     *
     * @param outcome {@code ANSWERED} or {@code NOT_IN_DOCUMENTS}
     * @param reason why it was not answered; {@code NONE} when answered
     * @param cleanedText the reply with invalid label items removed; empty unless answered
     * @param validLabels the distinct valid labels (1-based) in first-reference order; empty unless answered
     * @param invalidLabelCount the number of invalid label items found (logged as a count only)
     */
    record Interpretation(
            Outcome outcome, Reason reason, String cleanedText, List<Integer> validLabels, int invalidLabelCount) {

        Interpretation {
            validLabels = List.copyOf(validLabels);
        }

        static Interpretation notFound(Reason reason, int invalidLabelCount) {
            return new Interpretation(Outcome.NOT_IN_DOCUMENTS, reason, "", List.of(), invalidLabelCount);
        }

        /** Never prints the reply text (NFR8.1). */
        @Override
        public String toString() {
            return "Interpretation[outcome=" + outcome + ", reason=" + reason + ", validLabels=" + validLabels
                    + ", invalidLabelCount=" + invalidLabelCount + "]";
        }
    }

    private ReplyInterpreter() {}

    static Interpretation interpret(String reply, Optional<String> finishReason, int sourceCount) {
        if (reply == null || isBlank(reply)) {
            return Interpretation.notFound(Reason.BLANK_REPLY, 0);
        }
        if (finishReason.filter(TRUNCATED_FINISH_REASON::equalsIgnoreCase).isPresent()) {
            return Interpretation.notFound(Reason.TRUNCATED, 0);
        }
        if (DECLINE.matcher(reply).find()) {
            return Interpretation.notFound(Reason.DECLINED, 0);
        }

        StringBuilder cleaned = new StringBuilder(reply.length());
        StringBuilder withoutMarkers = new StringBuilder(reply.length());
        Set<Integer> valid = new LinkedHashSet<>();
        int invalid = 0;
        int last = 0;
        Matcher brackets = LABEL_BRACKET.matcher(reply);
        while (brackets.find()) {
            String bracket = brackets.group();
            String prefix = reply.substring(last, brackets.start());
            List<String> kept = new ArrayList<>();
            int removed = 0;
            for (String item : bracket.substring(1, bracket.length() - 1).split(",")) {
                String label = item.strip();
                int k = validLabel(label, sourceCount);
                if (k > 0) {
                    kept.add(label);
                    valid.add(k);
                } else {
                    removed++;
                }
            }
            invalid += removed;
            if (removed == 0) {
                cleaned.append(prefix).append(bracket);
            } else if (kept.isEmpty()) {
                cleaned.append(stripTrailingHorizontalSpace(prefix));
            } else {
                cleaned.append(prefix)
                        .append('[')
                        .append(String.join(", ", kept))
                        .append(']');
            }
            withoutMarkers.append(prefix);
            last = brackets.end();
        }
        String tail = reply.substring(last);
        cleaned.append(tail);
        withoutMarkers.append(tail);

        if (valid.isEmpty()) {
            return Interpretation.notFound(Reason.NO_VALID_LABEL, invalid);
        }
        if (isBlank(withoutMarkers)) {
            return Interpretation.notFound(Reason.BLANK_REPLY, invalid);
        }
        return new Interpretation(
                Outcome.ANSWERED, Reason.NONE, cleaned.toString().strip(), new ArrayList<>(valid), invalid);
    }

    /** The label number when {@code label} is {@code S<k>} with {@code 1 <= k <= sourceCount}, else 0. */
    private static int validLabel(String label, int sourceCount) {
        Matcher matcher = VALID_ITEM.matcher(label);
        if (!matcher.matches()) {
            return 0;
        }
        int k = Integer.parseInt(matcher.group(1));
        return k <= sourceCount ? k : 0;
    }

    private static String stripTrailingHorizontalSpace(String text) {
        int end = text.length();
        while (end > 0 && (text.charAt(end - 1) == ' ' || text.charAt(end - 1) == '\t')) {
            end--;
        }
        return text.substring(0, end);
    }

    /** Blank in the Unicode sense: only whitespace or space separators (including no-break spaces). */
    static boolean isBlank(CharSequence text) {
        return text.codePoints().allMatch(cp -> Character.isWhitespace(cp) || Character.isSpaceChar(cp));
    }
}
