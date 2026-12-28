package no.entur.protobuf.json.path;

import static com.google.common.truth.Truth.assertThat;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

// ported from json-log-filter
public class ExpressionNodeFactoryTest {

    private final ExpressionNodeFactory expressionNodeFactory = new ExpressionNodeFactory();

    private ExpressionNode create(String[] expressions, FilterType... types) {
        return expressionNodeFactory.toExpressionNode(expressions, types);
    }

    private String print(String expression, FilterType type) {
        return create(new String[] {expression}, type).print();
    }

    private String print(String expression1, FilterType type1, String expression2, FilterType type2) {
        return create(new String[] {expression1, expression2}, type1, type2).print();
    }

    @Test
    public void singlePath() {
        assertThat(print("$.a.b.c", FilterType.ANON)).isEqualTo("a\n b\n  c (ANON)");
    }

    @Test
    public void wildcard() {
        assertThat(print("$.a.*.c.d", FilterType.ANON, "$.a.*.*.c", FilterType.PRUNE))
                .isEqualTo("a\n" + " *\n" + "  c\n" + "   d (ANON)\n" + "   c (PRUNE)\n" + "  *\n" + "   c (PRUNE)");
    }

    @Test
    public void overlappingWildcards() {
        String[] sameLength = {"$.a.b.c.d.e", "$.a.*.*.*.f", "$.a.*.*.*.g"};
        assertThat(create(sameLength, FilterType.ANON, FilterType.PRUNE, FilterType.ANON))
                .isNotNull();

        String[] sameLengthAndLastName = {"$.a.b.c.d.e.i", "$.a.*.*.*.e.i", "$.a.*.*.*.g.i"};
        assertThat(create(sameLengthAndLastName, FilterType.ANON, FilterType.PRUNE, FilterType.ANON))
                .isNotNull();

        String[] differentLengths = {"$.a.*.*.*.*.e", "$.a.*.*.*.f"};
        assertThat(create(differentLengths, FilterType.ANON, FilterType.PRUNE)).isNotNull();
    }

    @Test
    public void duplicateExpressions() {
        assertThat(print("$.a.b.c", FilterType.ANON, "$.a.b.c", FilterType.PRUNE))
                .isEqualTo("a\n b\n  c (PRUNE)");
    }

    @Test
    public void dotNotation() {
        ExpressionNode expressionNode = create(new String[] {"$.a.b.c"}, FilterType.ANON);
        assertThat(expressionNode.print()).isEqualTo("a\n b\n  c (ANON)");
    }

    @Test
    public void listVariant() {
        ExpressionNode expressionNode =
                expressionNodeFactory.toExpressionNode(Arrays.asList("$.a.b.c"), Arrays.asList(FilterType.ANON));
        assertThat(expressionNode.print()).isEqualTo("a\n b\n  c (ANON)");
    }

    @Test
    public void prefixPathCoversExtension() {
        ExpressionNode expressionNode = create(new String[] {"$.one", "$.one.two"}, FilterType.ANON, FilterType.PRUNE);
        ExpressionNode oneNode = expressionNode.find("one");
        assertThat(oneNode).isNotNull();
        assertThat(oneNode.hasFilterType()).isTrue();
        assertThat(oneNode.getChildren()).isEmpty();
    }

    @Test
    public void samePathPrunePrecedence() {
        assertThat(print("$.a.b", FilterType.PRUNE, "$.a.b", FilterType.ANON)).isEqualTo("a\n b (PRUNE)");
        assertThat(print("$.a.b", FilterType.ANON, "$.a.b", FilterType.PRUNE)).isEqualTo("a\n b (PRUNE)");
        assertThat(print("$.a.b", FilterType.PRUNE, "$.a.b", FilterType.ANON)).isEqualTo("a\n b (PRUNE)");
    }

    @Test
    public void shorterPathCoversLongerPath() {
        assertThat(print("$.user.address", FilterType.PRUNE, "$.user.address.zip", FilterType.ANON))
                .isEqualTo("user\n address (PRUNE)");
        assertThat(print("$.user.address", FilterType.ANON, "$.user.address.zip", FilterType.PRUNE))
                .isEqualTo("user\n address (ANON)");
        assertThat(print("$.a.b", FilterType.ANON, "$.a.b", FilterType.PRUNE)).isEqualTo("a\n b (PRUNE)");
        assertThat(print("$.a.b", FilterType.PRUNE, "$.a.b", FilterType.ANON)).isEqualTo("a\n b (PRUNE)");
    }

    @Test
    public void wildcardLeafCoversSiblings() {
        // $.a.* matches $.a.b too, so b is anonymized as a whole
        assertThat(print("$.a.*", FilterType.ANON, "$.a.b.c", FilterType.ANON)).isEqualTo("a\n * (ANON)\n b (ANON)");
        assertThat(print("$.a.*", FilterType.ANON, "$.a.b", FilterType.PRUNE)).isEqualTo("a\n * (ANON)\n b (PRUNE)");
        assertThat(print("$.a.*", FilterType.PRUNE, "$.a.b", FilterType.ANON)).isEqualTo("a\n * (PRUNE)\n b (PRUNE)");
        // $.*.password matches $.user.password too, so it is pruned as a whole
        assertThat(print("$.*.password", FilterType.PRUNE, "$.user.password.x", FilterType.ANON))
                .isEqualTo("*\n password (PRUNE)\nuser\n password (PRUNE)");
    }
}
