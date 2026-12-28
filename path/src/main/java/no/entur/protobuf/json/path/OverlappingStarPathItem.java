package no.entur.protobuf.json.path;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Matches overlapping wildcard expressions which would take too much memory if all the combinations were created up front,
 * see {@linkplain WildcardMerger}. Keeps all the expression nodes which match so far, and creates the next item when a field
 * name matches, so memory use is limited by the number of expressions and the depth of the document.
 * <br><br>
 * Ported from json-log-filter (Apache-2.0).
 */
class OverlappingStarPathItem extends PathItem {

    /** The nodes which match so far, none of which have a filter type. They are shared, and not modified. */
    private final List<ExpressionNode> nodes;

    OverlappingStarPathItem(int level, ExpressionNode node, PathItem parent) {
        this(level, Collections.singletonList(node), parent);
    }

    private OverlappingStarPathItem(int level, List<ExpressionNode> nodes, PathItem parent) {
        super(level, parent);
        this.nodes = nodes;
    }

    @Override
    PathItem matchPath(int level, String fieldName) {
        if (level != this.level) {
            return this;
        }
        List<ExpressionNode> matches = findMatches(nodes, fieldName);
        if (matches.isEmpty()) {
            return this;
        }
        FilterType type = getFilterType(matches);
        if (type != null) {
            // filtered as a whole, which covers anything below
            return new EndPathItem(level + 1, this, type);
        }
        return new OverlappingStarPathItem(level + 1, matches, this);
    }

    @Override
    FilterType getTypeWithin(String[] excluded) {
        return getTypeBelow(nodes, excluded);
    }

    @Override
    FilterType getStrongestType() {
        return getTypeBelow(nodes, new String[0]);
    }

    private static FilterType getTypeBelow(List<ExpressionNode> nodes, String[] excluded) {
        FilterType type = null;
        for (ExpressionNode node : nodes) {
            for (ExpressionNode child : node.getChildren()) {
                if (!contains(excluded, child.getPath())) {
                    type = FilterType.strongest(type, getStrongestType(child, findMatches(nodes, child.getPath())));
                }
            }
        }
        return type;
    }

    /**
     * Get the strongest filter type of the expressions through a node, except those which are covered by a shorter
     * expression. Follows each expression by itself, as the number of combinations of expressions is not limited.
     *
     * @param node    node to go on from
     * @param matches all the nodes which match the same path, including the node itself
     */
    private static FilterType getStrongestType(ExpressionNode node, List<ExpressionNode> matches) {
        FilterType type = getFilterType(matches);
        if (type != null) {
            return type;
        }
        for (ExpressionNode child : node.getChildren()) {
            type = FilterType.strongest(type, getStrongestType(child, findMatches(matches, child.getPath())));
        }
        return type;
    }

    /**
     * Find the children which match a field name. {@linkplain PathExpressions#STAR} is only matched by the wildcards, like
     * any other field name which is not in the expressions.
     */
    private static List<ExpressionNode> findMatches(List<ExpressionNode> nodes, String fieldName) {
        List<ExpressionNode> matches = new ArrayList<>();
        for (ExpressionNode node : nodes) {
            for (ExpressionNode child : node.getChildren()) {
                if (child.getPath().equals(fieldName) || child.getPath().equals(PathExpressions.STAR)) {
                    matches.add(child);
                }
            }
        }
        return matches;
    }

    private static FilterType getFilterType(List<ExpressionNode> nodes) {
        FilterType type = null;
        for (ExpressionNode node : nodes) {
            type = FilterType.strongest(type, node.getFilterType());
        }
        return type;
    }
}
