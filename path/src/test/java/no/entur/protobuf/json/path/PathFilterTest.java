package no.entur.protobuf.json.path;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

public class PathFilterTest {

    private static final String[] ANY_FIELDS = {"@type", "@value"};

    /**
     * Walk a document given as field names per level, i.e. a, b, c visits a at level 1, b at level 2 and c at level 3,
     * stepping like the writers do.
     */
    private static FilterType match(PathFilter filter, String... names) {
        PathMatcher matcher = filter.newMatcher();
        int last = names.length - 1;
        for (int i = 0; i < last; i++) {
            if (matcher.matchName(i + 1, names[i]) != null) {
                // the whole value is filtered, so the writers do not go on into it
                return null;
            }
        }
        return matcher.matchName(last + 1, names[last]);
    }

    /**
     * Walk to an object, given as the field names to it, and get the type of the paths which go on into it other than
     * through the given field names.
     */
    private static FilterType typeWithin(PathFilter filter, List<String> names, String... fieldNames) {
        PathMatcher matcher = filter.newMatcher();
        for (int i = 0; i < names.size(); i++) {
            assertThat(matcher.matchName(i + 1, names.get(i))).isNull();
        }
        return matcher.matchOpaque(names.size() + 1, fieldNames);
    }

    /**
     * The type of the paths which go on into the object at $.a.b, other than through @type and @value.
     */
    private static FilterType typeWithinAny(PathFilter filter) {
        return typeWithin(filter, Arrays.asList("a", "b"), ANY_FIELDS);
    }

    private static PathFilter anonymize(String... expressions) {
        return PathFilter.create(Arrays.asList(expressions), null);
    }

    private static PathFilter prune(String... expressions) {
        return PathFilter.create(null, Arrays.asList(expressions));
    }

    private static PathFilter anonymizeAndPrune(String anonymize, String prune) {
        return PathFilter.create(Collections.singletonList(anonymize), Collections.singletonList(prune));
    }

    @Test
    public void typeWithinIgnoresTheGivenFieldNames() {
        assertThat(typeWithinAny(anonymize("$.a.b.@type", "$.a.b.@value.x", "$.a.c.x", "$.x")))
                .isNull();
    }

    @Test
    public void typeWithinIgnoresPathsToOtherObjects() {
        assertThat(typeWithin(anonymize("$.a.b.x"), Arrays.asList("a", "c"), ANY_FIELDS))
                .isNull();
    }

    @Test
    public void typeWithinCountsOtherFieldNamesAtAnyDepth() {
        assertThat(typeWithinAny(anonymize("$.a.b.x"))).isEqualTo(FilterType.ANON);
        assertThat(typeWithinAny(anonymizeAndPrune("$.a.b.x", "$.a.b.y.z"))).isEqualTo(FilterType.PRUNE);
        assertThat(typeWithinAny(prune("$.a.*.y", "$.a.b.@type"))).isEqualTo(FilterType.PRUNE);
    }

    @Test
    public void typeWithinCountsWildcards() {
        assertThat(typeWithinAny(anonymize("$.a.b.*"))).isEqualTo(FilterType.ANON);
        assertThat(typeWithinAny(anonymizeAndPrune("$.a.b.@type", "$.a.b.*.x"))).isEqualTo(FilterType.PRUNE);
        assertThat(typeWithinAny(anonymize("$.*.*.x"))).isEqualTo(FilterType.ANON);
    }

    @Test
    public void typeWithinIgnoresPathsCoveredByShorterPaths() {
        assertThat(typeWithinAny(anonymizeAndPrune("$.a.b.x", "$.a.b.x.y"))).isEqualTo(FilterType.ANON);
        assertThat(typeWithinAny(anonymizeAndPrune("$.a.b.*", "$.a.b.x.y"))).isEqualTo(FilterType.ANON);
    }

    @Test
    public void typeWithinTheRoot() {
        assertThat(typeWithin(anonymize("$.x"), Collections.emptyList(), ANY_FIELDS))
                .isEqualTo(FilterType.ANON);
        assertThat(typeWithin(anonymize("$.@value"), Collections.emptyList(), ANY_FIELDS))
                .isNull();
    }

    @Test
    public void typeWithinOnlyCountsAtTheLevelOfTheMatcher() {
        assertThat(anonymize("$.a.b.x").newMatcher().matchOpaque(2, ANY_FIELDS)).isNull();
    }

    @Test
    public void absoluteAndAnyPaths() {
        PathFilter filter =
                PathFilter.create(Arrays.asList("$.a.b", "$..secret"), Collections.singletonList("$.c.*.d"));

        assertThat(filter.hasAbsolutePaths()).isTrue();
        assertThat(filter.hasAnyPaths()).isTrue();

        assertThat(match(filter, "a", "b")).isEqualTo(FilterType.ANON);
        assertThat(match(filter, "a", "c")).isNull();
        assertThat(match(filter, "x", "y", "secret")).isEqualTo(FilterType.ANON);
        assertThat(match(filter, "secret")).isEqualTo(FilterType.ANON);
        assertThat(match(filter, "c", "x", "d")).isEqualTo(FilterType.PRUNE);
        assertThat(match(filter, "c", "x", "e")).isNull();
    }

    @Test
    public void matcherFollowsTheDocument() {
        PathMatcher matcher = anonymize("$.a.b").newMatcher();

        assertThat(matcher.matchName(1, "a")).isNull();
        assertThat(matcher.matchName(2, "x")).isNull();
        assertThat(matcher.matchName(2, "b")).isEqualTo(FilterType.ANON);
        assertThat(matcher.matchName(1, "b")).isNull();
        assertThat(matcher.matchName(1, "a")).isNull();
        assertThat(matcher.matchName(2, "b")).isEqualTo(FilterType.ANON);
    }

    @Test
    public void anyPathPrunePrecedence() {
        List<String> anonymizes = Arrays.asList("$..a", "$.b");
        List<String> prunes = Arrays.asList("$..a", "$..b");
        PathFilter filter = PathFilter.create(anonymizes, prunes);

        assertThat(match(filter, "a")).isEqualTo(FilterType.PRUNE);
        assertThat(match(filter, "b")).isEqualTo(FilterType.PRUNE);
    }

    @Test
    public void slashIsPartOfTheName() {
        PathFilter filter = anonymize("$.a/b.c", "$..x/y");

        assertThat(match(filter, "a/b", "c")).isEqualTo(FilterType.ANON);
        assertThat(match(filter, "a", "b", "c")).isNull();
        assertThat(match(filter, "q", "x/y")).isEqualTo(FilterType.ANON);
        assertThat(match(filter, "x", "y")).isNull();
    }

    @Test
    public void onlyAnyPaths() {
        PathFilter filter = anonymize("$..a");
        assertThat(filter.hasAbsolutePaths()).isFalse();
        assertThat(match(filter, "x", "a")).isEqualTo(FilterType.ANON);
        assertThat(match(filter, "x", "b")).isNull();
    }

    @Test
    public void noPaths() {
        PathFilter filter = PathFilter.create(null, null);
        assertThat(filter.hasAbsolutePaths()).isFalse();
        assertThat(filter.hasAnyPaths()).isFalse();
        assertThat(match(filter, "a", "b", "c")).isNull();
    }

    @Test
    public void invalidExpressions() {
        assertThrows(IllegalArgumentException.class, () -> anonymize("a.b"));
        assertThrows(IllegalArgumentException.class, () -> prune("$.a[0]"));
    }
}
