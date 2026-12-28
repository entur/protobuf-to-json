package no.entur.protobuf.json.path;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.Truth.assertWithMessage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * Wildcards which are not merged into their siblings match the same as those which are.
 */
public class OverlappingStarPathItemTest {

    // the wildcard as a field name is not special, it is just another name which is not in the expressions
    private static final String[] NAMES = {"a", "b", "x", "other", "*"};
    private static final String[] SEGMENTS = {"a", "b", "x", "*", "*"};

    private static final int NOT_LIMITED = 1_000_000;
    private static final int MAX_DEPTH = 4;

    private static final String[] EXPRESSIONS = {
        "$.a.*.b.a", "$.*.b.*.x", "$.a.b.a", "$.*.*.y", "$.*.a.a.b", "$.b.a.a", "$.*.*.*.x", "$.x.*", "$.x.a", "$.x.b.a"
    };
    private static final FilterType[] TYPES = {
        FilterType.ANON,
        FilterType.ANON,
        FilterType.PRUNE,
        FilterType.ANON,
        FilterType.ANON,
        FilterType.ANON,
        FilterType.PRUNE,
        FilterType.ANON,
        FilterType.PRUNE,
        FilterType.PRUNE
    };

    private static PathItem create(int maxWildcardCopies, String[] expressions, FilterType[] types) {
        ExpressionNode root = new ExpressionNodeFactory(maxWildcardCopies).toExpressionNode(expressions, types);
        return new PathItemFactory().create(root);
    }

    @Test
    public void matchesLikeMergedWildcards() {
        PathItem overlapping = create(0, EXPRESSIONS, TYPES);
        assertThat(overlapping).isInstanceOf(OverlappingStarPathItem.class);

        assertSameMatches(create(NOT_LIMITED, EXPRESSIONS, TYPES), overlapping, 1, "$");
    }

    @Test
    public void randomExpressionsMatchLikeMergedWildcards() {
        Random random = new Random(1);
        int overlapping = 0;
        for (int i = 0; i < 2000; i++) {
            String[] expressions = new String[2 + random.nextInt(7)];
            FilterType[] types = new FilterType[expressions.length];
            for (int k = 0; k < expressions.length; k++) {
                expressions[k] = randomExpression(random);
                types[k] = FilterType.values()[random.nextInt(2)];
            }
            // some of the overlaps are merged, and some are not
            PathItem limited = create(random.nextInt(4), expressions, types);
            if (limited instanceof OverlappingStarPathItem) {
                overlapping++;
            }
            assertSameMatches(
                    create(NOT_LIMITED, expressions, types), limited, 1, String.join(" ", expressions) + ": $");
        }
        assertThat(overlapping).isGreaterThan(200);
    }

    private static String randomExpression(Random random) {
        StringBuilder builder = new StringBuilder("$");
        int length = 1 + random.nextInt(MAX_DEPTH);
        for (int i = 0; i < length; i++) {
            builder.append('.').append(SEGMENTS[random.nextInt(SEGMENTS.length)]);
        }
        return builder.toString();
    }

    private static void assertSameMatches(PathItem expected, PathItem actual, int level, String path) {
        assertWithMessage(path).that(actual.getLevel()).isEqualTo(expected.getLevel());
        assertWithMessage(path).that(actual.getType()).isEqualTo(expected.getType());
        assertWithMessage(path).that(actual.getStrongestType()).isEqualTo(expected.getStrongestType());
        if (expected.hasType() || expected.getLevel() != level) {
            return;
        }
        assertWithMessage(path)
                .that(actual.getTypeWithin(level, "a", "x"))
                .isEqualTo(expected.getTypeWithin(level, "a", "x"));
        for (String name : NAMES) {
            PathItem next = actual.matchPath(level, name);
            assertSameMatches(expected.matchPath(level, name), next, level + 1, path + "." + name);
            assertWithMessage(path).that(next.constrain(level)).isSameInstanceAs(actual);
        }
    }

    @Test
    public void otherLevelKeepsTheCurrentItem() {
        PathItem item = create(0, EXPRESSIONS, TYPES);
        assertThat(item.matchPath(2, "a")).isSameInstanceAs(item);
    }

    @Test
    public void noMatchKeepsTheCurrentItem() {
        PathItem root = create(0, EXPRESSIONS, TYPES);
        PathItem item = root.matchPath(1, "other").matchPath(2, "other").matchPath(3, "other");
        assertThat(item.getLevel()).isEqualTo(4);
        assertThat(item.matchPath(4, "other")).isSameInstanceAs(item);
    }

    /**
     * $.r.x.id, $.r.*.x.id, $.r.*.*.x.id and so on: merging them doubles the number of nodes for each level.
     */
    @Test
    public void manyLevelsOfWildcards() {
        List<String> anonymizes = new ArrayList<>();
        StringBuilder prefix = new StringBuilder("$.r");
        for (int i = 0; i < 100; i++) {
            anonymizes.add(prefix + ".x.id");
            prefix.append(".*");
        }
        PathFilter filter = PathFilter.create(anonymizes, Collections.singletonList("$.r.x.x.x.secret"));

        PathMatcher matcher = filter.newMatcher();
        assertThat(matcher.matchName(1, "r")).isNull();
        for (int level = 2; level <= 101; level++) {
            assertThat(matcher.matchName(level, "id")).isEqualTo(typeOfId(level));
            assertThat(matcher.matchName(level, "x")).isNull();
        }
        // deeper than the expressions
        assertThat(matcher.matchName(102, "id")).isEqualTo(FilterType.ANON);
        assertThat(matcher.matchName(102, "x")).isNull();
        assertThat(matcher.matchName(103, "id")).isNull();

        // the matcher goes back up
        assertThat(matcher.matchName(2, "x")).isNull();
        assertThat(matcher.matchOpaque(3)).isEqualTo(FilterType.PRUNE);
        assertThat(matcher.matchName(3, "y")).isNull();
        assertThat(matcher.matchOpaque(4)).isEqualTo(FilterType.ANON);
    }

    private static FilterType typeOfId(int level) {
        if (level == 2) {
            // $.r.id has no x above it
            return null;
        }
        return FilterType.ANON;
    }
}
