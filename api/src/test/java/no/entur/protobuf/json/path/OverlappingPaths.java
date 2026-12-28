package no.entur.protobuf.json.path;

import static com.google.common.truth.Truth.assertWithMessage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Path expressions with so many overlapping wildcards that they are not merged into one tree, but resolved while filtering.
 */
public final class OverlappingPaths {

    private static final int COUNT = 40;

    private OverlappingPaths() {}

    /**
     * Create {@code $.section0.own0}, {@code $.*.key0}, {@code $.section1.own1}, {@code $.*.key1} and so on.
     *
     * @return expressions
     */
    public static List<String> create() {
        List<String> expressions = new ArrayList<>();
        for (int i = 0; i < COUNT; i++) {
            expressions.add("$.section" + i + ".own" + i);
            expressions.add("$.*.key" + i);
        }
        return expressions;
    }

    /**
     * Check that a filter resolves the wildcards at the root while filtering.
     *
     * @param anonymizes anonymize expressions
     * @param prunes     prune expressions
     */
    public static void assertNotMerged(List<String> anonymizes, List<String> prunes) {
        List<String> absolutePaths = new ArrayList<>();
        absolutePaths.addAll(anonymizes);
        absolutePaths.addAll(prunes);
        absolutePaths.removeIf(PathExpressions::hasAnyPrefix);

        List<FilterType> types = Collections.nCopies(absolutePaths.size(), FilterType.ANON);
        ExpressionNode root = new ExpressionNodeFactory().toExpressionNode(absolutePaths, types);
        assertWithMessage("overlapping " + absolutePaths)
                .that(root.isOverlapping())
                .isTrue();
    }
}
