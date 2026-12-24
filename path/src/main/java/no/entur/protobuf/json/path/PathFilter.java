package no.entur.protobuf.json.path;

import java.util.ArrayList;
import java.util.List;

import no.entur.protobuf.json.path.any.AnyPathFilter;
import no.entur.protobuf.json.path.any.AnyPathFilters;

/**
 * Compiled anonymize and prune expressions: a state machine for absolute paths, and a lookup for any-paths.
 * Immutable, so it can be shared between threads; match the field names of a document with a {@linkplain PathMatcher}
 * from {@linkplain #newMatcher()}.
 */

public final class PathFilter {

    private static final PathItemFactory FACTORY = new PathItemFactory();
    private static final ExpressionNodeFactory NODE_FACTORY = new ExpressionNodeFactory();

    /**
     * Compile path expressions.
     *
     * @param anonymizes anonymize expressions, or null
     * @param prunes     prune expressions, or null
     * @return compiled expressions
     * @throws IllegalArgumentException if an expression is not valid
     */

    public static PathFilter create(List<String> anonymizes, List<String> prunes) {
        Builder builder = new Builder();
        if (prunes != null) {
            for (String prune : prunes) {
                PathExpressions.validatePruneExpression(prune);
                builder.add(prune, FilterType.PRUNE);
            }
        }
        if (anonymizes != null) {
            for (String anonymize : anonymizes) {
                PathExpressions.validateAnonymizeExpression(anonymize);
                builder.add(anonymize, FilterType.ANON);
            }
        }
        return builder.build();
    }

    /**
     * Collects validated expressions, the absolute paths and the any-paths separately.
     */

    private static final class Builder {

        private final List<String> absolutePaths = new ArrayList<>();
        private final List<FilterType> absolutePathTypes = new ArrayList<>();
        private final List<AnyPathFilter> anyPaths = new ArrayList<>();

        void add(String expression, FilterType type) {
            if (PathExpressions.hasAnyPrefix(expression)) {
                anyPaths.add(new AnyPathFilter(PathExpressions.removeAnyPrefix(expression), type));
            } else {
                absolutePaths.add(expression);
                absolutePathTypes.add(type);
            }
        }

        PathFilter build() {
            PathItem pathItem = null;
            if (!absolutePaths.isEmpty()) {
                pathItem = FACTORY.create(NODE_FACTORY.toExpressionNode(absolutePaths, absolutePathTypes));
            }
            AnyPathFilters anyPathFilters = null;
            if (!anyPaths.isEmpty()) {
                anyPathFilters = AnyPathFilters.create(anyPaths);
            }
            return new PathFilter(pathItem, anyPathFilters);
        }
    }

    private final PathItem pathItem;             // null without absolute paths
    private final AnyPathFilters anyPathFilters; // null without any-paths

    private PathFilter(PathItem pathItem, AnyPathFilters anyPathFilters) {
        this.pathItem = pathItem;
        this.anyPathFilters = anyPathFilters;
    }

    /**
     * Create a matcher, for matching the field names of one document.
     *
     * @return new matcher
     */

    public PathMatcher newMatcher() {
        return new PathMatcher(pathItem, anyPathFilters);
    }

    /**
     * Whether there are absolute paths, e.g. {@code $.a.b} or {@code $.a.*.b}.
     *
     * @return true if there are absolute paths
     */

    public boolean hasAbsolutePaths() {
        return pathItem != null;
    }

    /**
     * Whether there are any-paths, e.g. {@code $..b}.
     *
     * @return true if there are any-paths
     */

    public boolean hasAnyPaths() {
        return anyPathFilters != null;
    }
}
