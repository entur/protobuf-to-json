package no.entur.protobuf.json.path;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

// ported from json-log-filter
public class PathItemFactoryTest {

    private final ExpressionNodeFactory expressionNodeFactory = new ExpressionNodeFactory();
    private final PathItemFactory factory = new PathItemFactory();

    private PathItem create(String[] expressions, FilterType... types) {
        return factory.create(expressionNodeFactory.toExpressionNode(expressions, types));
    }

    /**
     * Follow a path from the root item, one level per name.
     */
    private static PathItem walk(PathItem root, String... names) {
        PathItem item = root;
        for (int i = 0; i < names.length; i++) {
            item = item.matchPath(i + 1, names[i]);
        }
        return item;
    }

    private static FilterType typeOf(PathItem root, String... names) {
        return walk(root, names).getType();
    }

    @Test
    public void singlePath() {
        PathItem root = create(new String[] {"$.a.b.c"}, FilterType.ANON);

        assertThat(typeOf(root, "a", "b", "c")).isEqualTo(FilterType.ANON);
        // no match keeps the current item
        assertThat(root.matchPath(1, "x")).isSameInstanceAs(root);
        // wrong level keeps the current item
        assertThat(root.matchPath(2, "a")).isSameInstanceAs(root);
    }

    @Test
    public void pathsWithTheSameParent() {
        PathItem root = create(new String[] {"$.a.b", "$.a.c"}, FilterType.ANON, FilterType.PRUNE);
        assertThat(typeOf(root, "a", "b")).isEqualTo(FilterType.ANON);
        assertThat(typeOf(root, "a", "c")).isEqualTo(FilterType.PRUNE);
    }

    @Test
    public void pathsWithTheSameGrandparent() {
        PathItem root = create(new String[] {"$.a.b.c", "$.a.b.d"}, FilterType.ANON, FilterType.ANON);
        assertThat(typeOf(root, "a", "b", "c")).isEqualTo(FilterType.ANON);
        assertThat(typeOf(root, "a", "b", "d")).isEqualTo(FilterType.ANON);
    }

    @Test
    public void wildcardWithSeveralChildren() {
        PathItem root = create(new String[] {"$.a.*.c", "$.a.*.d"}, FilterType.ANON, FilterType.ANON);
        assertThat(typeOf(root, "a", "b", "c")).isEqualTo(FilterType.ANON);
        assertThat(typeOf(root, "a", "b", "d")).isEqualTo(FilterType.ANON);
    }

    @Test
    public void wildcardNextToName() {
        PathItem root = create(new String[] {"$.a.b.c", "$.a.*.d"}, FilterType.ANON, FilterType.PRUNE);
        assertThat(typeOf(root, "a", "x", "d")).isEqualTo(FilterType.PRUNE);
        assertThat(typeOf(root, "a", "b", "c")).isEqualTo(FilterType.ANON);
        // the explicit branch also contains the wildcard branch
        assertThat(typeOf(root, "a", "b", "d")).isEqualTo(FilterType.PRUNE);
    }

    @Test
    public void wildcardAtTheEnd() {
        PathItem root = create(new String[] {"$.*"}, FilterType.ANON);
        assertThat(typeOf(root, "a")).isEqualTo(FilterType.ANON);
    }

    @Test
    public void overlappingWildcards() {
        PathItem root = create(new String[] {"$.a.*.c.d", "$.a.*.*.c"}, FilterType.ANON, FilterType.PRUNE);
        assertThat(typeOf(root, "a", "b", "c", "d")).isEqualTo(FilterType.ANON);
        assertThat(typeOf(root, "a", "b", "c", "c")).isEqualTo(FilterType.PRUNE);
    }

    @Test
    public void levels() {
        PathItem root = create(new String[] {"$.a.*.c", "$.a.*.d"}, FilterType.ANON, FilterType.ANON);
        assertThat(root.getLevel()).isEqualTo(1);
        assertThat(root.matchPath(1, "a").getLevel()).isEqualTo(2);
        assertThat(walk(root, "a", "b").getLevel()).isEqualTo(3);
    }

    @Test
    public void constrain() {
        PathItem root = create(new String[] {"$.a.*.c", "$.a.*.d"}, FilterType.ANON, FilterType.ANON);

        PathItem matched = walk(root, "a", "b", "c");
        assertThat(matched.getLevel()).isEqualTo(4);
        assertThat(matched.constrain(4).getLevel()).isEqualTo(4);
        assertThat(matched.constrain(3).getLevel()).isEqualTo(3);
        assertThat(matched.constrain(2).getLevel()).isEqualTo(2);
        assertThat(matched.constrain(1)).isSameInstanceAs(root);
    }

    @Test
    public void constrainFromNameNextToWildcard() {
        PathItem root = create(
                new String[] {"$.a.*.c", "$.a.*.d", "$.a.1.e"}, FilterType.ANON, FilterType.ANON, FilterType.PRUNE);
        PathItem pruned = walk(root, "a", "1", "e");
        assertThat(pruned.getType()).isEqualTo(FilterType.PRUNE);
        assertThat(pruned.constrain(2)).isSameInstanceAs(root.matchPath(1, "a"));
    }

    @Test
    public void endPathItem() {
        PathItem end = new EndPathItem(3, null, FilterType.ANON);
        assertThat(end.hasType()).isTrue();
        assertThat(end.getType()).isEqualTo(FilterType.ANON);
        assertThrows(UnsupportedOperationException.class, () -> end.matchPath(3, "a"));
    }

    @Test
    public void singlePathItemHasNoType() {
        SinglePathItem single = new SinglePathItem(1, "a", null);
        assertThat(single.hasType()).isFalse();
        assertThat(single.getType()).isNull();
    }

    @Test
    public void handBuiltStateMachine() {
        // $.a.c.f, $.a.d.g and $.a.e.h
        SinglePathItem a = new SinglePathItem(1, "a", null);
        MultiPathItem cde = new MultiPathItem(new String[] {"c", "d", "e"}, 2, a);

        SinglePathItem f = new SinglePathItem(3, "f", cde);
        SinglePathItem g = new SinglePathItem(3, "g", cde);
        SinglePathItem h = new SinglePathItem(3, "h", cde);

        a.setNext(cde);
        cde.setNext(f, 0);
        cde.setNext(g, 1);
        cde.setNext(h, 2);

        f.setNext(new EndPathItem(4, f, FilterType.ANON));
        g.setNext(new EndPathItem(4, g, FilterType.ANON));
        h.setNext(new EndPathItem(4, h, FilterType.ANON));

        assertThat(a.matchPath(1, "a")).isSameInstanceAs(cde);
        assertThat(cde.matchPath(2, "c")).isSameInstanceAs(f);
        assertThat(typeOf(a, "a", "d", "g")).isEqualTo(FilterType.ANON);
        assertThat(typeOf(a, "a", "e", "h")).isEqualTo(FilterType.ANON);
        assertThat(cde.matchPath(2, "x")).isSameInstanceAs(cde);
    }

    @Test
    public void starMultiPathItem() {
        StarMultiPathItem item = new StarMultiPathItem(new String[] {"a", "b"}, 1, null);
        PathItem a = new EndPathItem(2, item, FilterType.ANON);
        PathItem b = new EndPathItem(2, item, FilterType.PRUNE);
        PathItem any = new EndPathItem(2, item, FilterType.ANON);
        item.setNext(a, 0);
        item.setNext(b, 1);
        item.setAny(any);

        assertThat(item.matchPath(1, "a")).isSameInstanceAs(a);
        assertThat(item.matchPath(1, "b")).isSameInstanceAs(b);
        assertThat(item.matchPath(1, "c")).isSameInstanceAs(any);
        assertThat(item.matchPath(2, "a")).isSameInstanceAs(item);
    }
}
