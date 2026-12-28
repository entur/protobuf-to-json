package no.entur.protobuf.json.path;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;

/**
 * Lets the wildcards of an {@linkplain ExpressionNode} tree also apply to the named nodes next to them. For example,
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
 * <br><br>
 * The number of nodes can double for each level with a wildcard, so there is a limit. If all the nodes below a node do not
 * fit, none of them are merged, and the node is marked as overlapping: {@linkplain OverlappingStarPathItem} then follows
 * all the matching expressions while filtering.
 * <br><br>
 * Ported from json-log-filter (Apache-2.0).
 */
class WildcardMerger {

    private int remainingCopies;

    /**
     * @param maxCopies maximum number of nodes to add to the tree
     */
    WildcardMerger(int maxCopies) {
        this.remainingCopies = maxCopies;
    }

    void merge(ExpressionNode root) {
        Queue<ExpressionNode> nodes = new ArrayDeque<>();
        nodes.add(root);
        while (!nodes.isEmpty()) {
            ExpressionNode node = nodes.remove();
            ExpressionNode star = node.find(PathExpressions.STAR);
            if (star != null && node.getChildren().size() > 1) {
                mergeBelow(node, star);
            } else {
                nodes.addAll(node.getChildren());
            }
        }
    }

    /**
     * Merge the wildcards at all levels below a node, or mark it as overlapping if there is not room for that.
     */
    private void mergeBelow(ExpressionNode node, ExpressionNode star) {
        if (star.hasFilterType()) {
            // does not add nodes, so there is always room
            applyWildcard(star, node.getChildren(), 0);
            return;
        }
        ExpressionNode merged = node.copy();
        int copies = mergeAllLevels(merged, remainingCopies);
        if (copies > remainingCopies) {
            node.setOverlapping(true);
        } else {
            remainingCopies -= copies;
            node.setChildren(merged.getChildren());
        }
    }

    /**
     * @return the number of nodes added; if this is more than the maximum, the merge was stopped halfway
     */
    private static int mergeAllLevels(ExpressionNode top, int maxCopies) {
        int copies = 0;
        Queue<ExpressionNode> nodes = new ArrayDeque<>();
        nodes.add(top);
        while (!nodes.isEmpty()) {
            ExpressionNode node = nodes.remove();
            ExpressionNode star = node.find(PathExpressions.STAR);
            if (star != null) {
                copies += applyWildcard(star, node.getChildren(), maxCopies - copies);
                if (copies > maxCopies) {
                    return copies;
                }
            }
            nodes.addAll(node.getChildren());
        }
        return copies;
    }

    /**
     * @return the number of nodes added; if this is more than the maximum, only some of the siblings are done
     */
    private static int applyWildcard(ExpressionNode star, List<ExpressionNode> siblings, int maxCopies) {
        int copies = 0;
        for (ExpressionNode sibling : siblings) {
            if (sibling == star) {
                continue;
            }
            if (star.hasFilterType()) {
                sibling.cover(star.getFilterType());
                continue;
            }
            for (ExpressionNode starChild : star.getChildren()) {
                copies += sibling.countAppend(starChild);
                if (copies > maxCopies) {
                    return copies;
                }
                sibling.append(starChild);
            }
        }
        return copies;
    }
}
