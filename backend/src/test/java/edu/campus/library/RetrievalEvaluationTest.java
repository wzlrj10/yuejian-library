package edu.campus.library;

import static org.assertj.core.api.Assertions.assertThat;

import edu.campus.library.RetrievalEvaluation.Candidate;
import edu.campus.library.RetrievalEvaluation.Policy;
import java.util.List;
import org.junit.jupiter.api.Test;

class RetrievalEvaluationTest {
    @Test
    void trimsWeakDistantResultsButKeepsStrongAndNearMatches() {
        var lead = new Candidate(1, "Lead", 0.73);
        var strong = new Candidate(2, "Strong", 0.53);
        var weak = new Candidate(3, "Weak", 0.47);
        var closeLead = new Candidate(4, "Close lead", 0.54);

        assertThat(new Policy(0.42, false, false).results(List.of(lead, strong, weak)))
                .containsExactly(lead, strong, weak);
        assertThat(new Policy(0.42, true, false).results(List.of(lead, strong, weak)))
                .containsExactly(lead, strong);
        assertThat(new Policy(0.42, true, false).results(List.of(closeLead, weak)))
                .containsExactly(closeLead, weak);
    }

    @Test
    void respectsTheThresholdAndReturnsAtMostThreeBooks() {
        var policy = new Policy(0.42, true, false);
        var weak = new Candidate(1, "Below threshold", 0.4199);
        var boundary = new Candidate(2, "On the threshold", 0.42);
        var otherBooks = List.of(new Candidate(3, "A", 0.62), new Candidate(4, "B", 0.60),
                new Candidate(5, "C", 0.57), new Candidate(6, "D", 0.55));

        assertThat(policy.results(List.of())).isEmpty();
        assertThat(policy.results(List.of(weak))).isEmpty();
        assertThat(policy.results(List.of(boundary, weak))).containsExactly(boundary);
        assertThat(policy.results(otherBooks)).containsExactlyElementsOf(otherBooks.subList(0, 3));
    }
}
