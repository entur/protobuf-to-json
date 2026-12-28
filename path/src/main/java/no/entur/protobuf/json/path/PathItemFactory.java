package no.entur.protobuf.json.path;

import java.util.ArrayList;
import java.util.List;

/**
 * Builds the {@linkplain PathItem} state machine from an {@linkplain ExpressionNode} tree.
 * <br><br>
 * Ported from json-log-filter (Apache-2.0).
 */
class PathItemFactory {

    PathItem create(ExpressionNode root) {
        // index 1 ... n so that easier to use in filters
        return create(null, root, 1);
    }

    PathItem create(PathItem parent, ExpressionNode node, int level) {
        if (node.hasFilterType()) {
            return new EndPathItem(level, parent, node.getFilterType());
        }
        if (node.isOverlapping()) {
            return new OverlappingStarPathItem(level, node, parent);
        }
        List<ExpressionNode> children = node.getChildren();
        if (children.size() == 1) {
            return createForSingleChild(parent, children.get(0), level);
        }

        List<String> keys = new ArrayList<>();
        for (ExpressionNode child : children) {
            keys.add(child.getPath());
        }
        int starIndex = keys.indexOf(PathExpressions.STAR);
        if (starIndex == -1) {
            return createMulti(parent, children, keys, level);
        }
        keys.remove(starIndex);

        // copy, so that the expression tree is not modified
        List<ExpressionNode> namedChildren = new ArrayList<>(children);
        ExpressionNode starChild = namedChildren.remove(starIndex);
        return createStarMulti(parent, namedChildren, keys, starChild, level);
    }

    private PathItem createForSingleChild(PathItem parent, ExpressionNode child, int level) {
        if (child.getPath().equals(PathExpressions.STAR)) {
            StarPathItem starPathItem = new StarPathItem(level, parent);
            starPathItem.setNext(create(starPathItem, child, level + 1));
            return starPathItem;
        }
        SinglePathItem singlePathItem = new SinglePathItem(level, child.getPath(), parent);
        singlePathItem.setNext(create(singlePathItem, child, level + 1));
        return singlePathItem;
    }

    private PathItem createMulti(PathItem parent, List<ExpressionNode> children, List<String> keys, int level) {
        MultiPathItem multiPathItem = new MultiPathItem(keys, level, parent);
        for (int i = 0; i < children.size(); i++) {
            multiPathItem.setNext(create(multiPathItem, children.get(i), level + 1), i);
        }
        return multiPathItem;
    }

    private PathItem createStarMulti(
            PathItem parent,
            List<ExpressionNode> namedChildren,
            List<String> keys,
            ExpressionNode starChild,
            int level) {
        StarMultiPathItem multiPathItem = new StarMultiPathItem(keys, level, parent);
        for (int i = 0; i < namedChildren.size(); i++) {
            multiPathItem.setNext(create(multiPathItem, namedChildren.get(i), level + 1), i);
        }
        multiPathItem.setAny(create(multiPathItem, starChild, level + 1));
        return multiPathItem;
    }
}
