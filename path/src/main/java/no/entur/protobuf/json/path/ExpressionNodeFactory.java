package no.entur.protobuf.json.path;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds an {@linkplain ExpressionNode} tree from absolute path expressions.
 * <br><br>
 * Ported from json-log-filter (Apache-2.0).
 */
class ExpressionNodeFactory {

    ExpressionNode toExpressionNode(String[] expressions, FilterType[] types) {
        // if the same path is both pruned and anonymized, prune takes precedence
        Map<List<String>, FilterType> typesByPath = new LinkedHashMap<>();
        for (int i = 0; i < expressions.length; i++) {
            List<String> path = Arrays.asList(parse(expressions[i]));
            typesByPath.merge(path, types[i], FilterType::strongest);
        }

        ExpressionNode root = new ExpressionNode();
        for (List<String> path : removeCoveredPaths(typesByPath.keySet())) {
            addPath(root, path, typesByPath.get(path));
        }
        applyWildcardsToSiblings(root);
        return root;
    }

    private static void addPath(ExpressionNode root, List<String> path, FilterType type) {
        ExpressionNode current = root;
        for (int level = 0; level < path.size(); level++) {
            if (current.hasFilterType()) {
                // an ancestor is filtered as a whole, which covers this path
                return;
            }
            current = findOrAddChild(current, path.get(level), level);
        }
        current.setFilterType(type);
    }

    private static ExpressionNode findOrAddChild(ExpressionNode parent, String name, int level) {
        ExpressionNode child = parent.find(name);
        if (child == null) {
            child = new ExpressionNode();
            child.setIndex(level);
            child.setPath(name);
            parent.add(child);
        }
        return child;
    }

    /**
     * Let the wildcards also apply to the named nodes next to them, level by level. For example,
     * <pre>
     * $.one.two.three.five
     * $.one.two.*.three1
     * </pre>
     * is logically the same as
     * <pre>
     * $.one.two.three.five
     * $.one.two.three.three1
     * $.one.two.*.three1
     * </pre>
     * so the children of a wildcard are added to its siblings. Likewise,
     * <pre>
     * $.one.two.three.five
     * $.one.two.* (anonymize)
     * </pre>
     * is logically the same as
     * <pre>
     * $.one.two.three (anonymize)
     * $.one.two.* (anonymize)
     * </pre>
     * so a wildcard leaf covers its siblings as a whole.
     */
    private static void applyWildcardsToSiblings(ExpressionNode root) {
        List<ExpressionNode> nodes = Collections.singletonList(root);
        while (!nodes.isEmpty()) {
            List<ExpressionNode> nextNodes = new ArrayList<>();
            for (ExpressionNode node : nodes) {
                nextNodes.addAll(node.getChildren());

                ExpressionNode star = node.find(PathExpressions.STAR);
                if (star != null) {
                    applyWildcard(star, node.getChildren());
                }
            }
            nodes = nextNodes;
        }
    }

    private static void applyWildcard(ExpressionNode star, List<ExpressionNode> siblings) {
        for (ExpressionNode sibling : siblings) {
            if (sibling == star) {
                continue;
            }
            if (star.hasFilterType()) {
                sibling.cover(star.getFilterType());
            } else {
                for (ExpressionNode starChild : star.getChildren()) {
                    sibling.append(starChild);
                }
            }
        }
    }

    /**
     * Remove the paths which extend another path, as that path already covers them. For example,
     * <pre>
     * $.one.two.three
     * $.one.two.three.four   (removed)
     * $.one.two.threes.fours (kept)
     * </pre>
     *
     * @return the remaining paths, shortest first
     */
    private static List<List<String>> removeCoveredPaths(Collection<List<String>> paths) {
        List<List<String>> shortestFirst = new ArrayList<>(paths);
        shortestFirst.sort((first, second) -> Integer.compare(first.size(), second.size()));

        List<List<String>> remaining = new ArrayList<>(shortestFirst.size());
        for (List<String> path : shortestFirst) {
            if (!isCovered(path, remaining)) {
                remaining.add(path);
            }
        }
        return remaining;
    }

    private static boolean isCovered(List<String> path, List<List<String>> shorterPaths) {
        for (List<String> shorterPath : shorterPaths) {
            if (isExtensionOf(path, shorterPath)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isExtensionOf(List<String> path, List<String> prefix) {
        return prefix.size() < path.size() && path.subList(0, prefix.size()).equals(prefix);
    }

    static String[] parse(String expression) {
        if (expression.startsWith("$")) {
            expression = expression.substring(1);
        }
        String[] split = expression.split("\\.");
        String[] elementPath = new String[split.length - 1];
        for (int k = 0; k < elementPath.length; k++) {
            elementPath[k] = PathExpressions.intern(split[k + 1]);
        }
        return elementPath;
    }

    ExpressionNode toExpressionNode(List<String> pathsList, List<FilterType> typesList) {
        return toExpressionNode(pathsList.toArray(new String[0]), typesList.toArray(new FilterType[0]));
    }
}
