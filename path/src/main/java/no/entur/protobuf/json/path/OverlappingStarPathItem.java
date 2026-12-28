package no.entur.protobuf.json.path;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Matches overlapping wildcard expressions which would take too much memory if all the combinations were created up front,
 * see {@linkplain WildcardMerger}. Keeps all the expression nodes which match so far, and creates the next item when a field
 * name matches, so memory use is limited by the number of expressions and the depth of the document. Matching takes longer
 * than with merged wildcards, as it goes through all the nodes which match so far.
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

    /**
     * Get the strongest filter type of the expressions which go on from the nodes, except those which are covered by a
     * shorter expression. Follows each expression by itself, as the number of combinations of expressions is not limited,
     * and only those which could give a stronger type than what is found so far.
     *
     * @param nodes    all the nodes which match the same path
     * @param excluded names of children which are not counted
     */
    private static FilterType getTypeBelow(List<ExpressionNode> nodes, String[] excluded) {
        FilterType type = null;
        for (ExpressionNode node : nodes) {
            for (ExpressionNode child : node.getChildren()) {
                if (!contains(excluded, child.getPath())) {
                    type = getStrongestTypeThrough(child, nodes, type);
                }
            }
        }
        return type;
    }

    /**
     * @param node    node to go through
     * @param parents all the nodes which match the path of the parent of the node, including the parent itself
     * @param type    strongest filter type so far, or null
     * @return the strongest of the given type and the types of the expressions through the node
     */
    private static FilterType getStrongestTypeThrough(
            ExpressionNode node, List<ExpressionNode> parents, FilterType type) {
        if (FilterType.strongest(type, node.getStrongestType()) == type) {
            return type;
        }
        List<ExpressionNode> matches = findMatches(parents, node.getPath());
        FilterType matchedType = getFilterType(matches);
        if (matchedType != null) {
            // covers anything below
            return FilterType.strongest(type, matchedType);
        }
        FilterType strongest = type;
        for (ExpressionNode child : node.getChildren()) {
            strongest = getStrongestTypeThrough(child, matches, strongest);
        }
        return strongest;
    }

    /**
     * Find the children which match a field name. {@linkplain PathExpressions#STAR} is only matched by the wildcards, like
     * any other field name which is not in the expressions.
     */
    private static List<ExpressionNode> findMatches(List<ExpressionNode> nodes, String fieldName) {
        List<ExpressionNode> matches = Collections.emptyList();
        for (ExpressionNode node : nodes) {
            for (ExpressionNode child : node.getChildren()) {
                if (child.getPath().equals(fieldName) || child.getPath().equals(PathExpressions.STAR)) {
                    if (matches.isEmpty()) {
                        matches = new ArrayList<>();
                    }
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
