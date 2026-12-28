package no.entur.protobuf.json.path;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds an {@linkplain ExpressionNode} tree from absolute path expressions.
 * <br><br>
 * Ported from json-log-filter (Apache-2.0).
 */
class ExpressionNodeFactory {

    /**
     * Default limit for the number of nodes added by merging wildcards into their siblings. Larger trees take more memory,
     * and are slow when they do not fit in the CPU caches.
     */
    static final int MAX_WILDCARD_COPIES = 1024;

    private final int maxWildcardCopies;

    ExpressionNodeFactory() {
        this(MAX_WILDCARD_COPIES);
    }

    ExpressionNodeFactory(int maxWildcardCopies) {
        this.maxWildcardCopies = maxWildcardCopies;
    }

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
        new WildcardMerger(maxWildcardCopies).merge(root);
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
