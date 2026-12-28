package no.entur.protobuf.json.path.any;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import no.entur.protobuf.json.path.FilterType;
import org.junit.jupiter.api.Test;

public class AnyPathFiltersTest {

    private static AnyPathFilter anonymize(String name) {
        return new AnyPathFilter(name, FilterType.ANON);
    }

    private static AnyPathFilter prune(String name) {
        return new AnyPathFilter(name, FilterType.PRUNE);
    }

    @Test
    public void match() {
        AnyPathFilters filters = AnyPathFilters.create(anonymize("a"), prune("b"));

        assertThat(filters.matchPath("a")).isEqualTo(FilterType.ANON);
        assertThat(filters.matchPath("b")).isEqualTo(FilterType.PRUNE);
        assertThat(filters.matchPath("c")).isNull();
        assertThat(filters.matchPath("")).isNull();
    }

    @Test
    public void prunePrecedence() {
        AnyPathFilters filters = AnyPathFilters.create(anonymize("a"), prune("a"), anonymize("a"));

        assertThat(filters.matchPath("a")).isEqualTo(FilterType.PRUNE);
    }

    @Test
    public void strongestType() {
        assertThat(AnyPathFilters.create(anonymize("a")).getStrongestType()).isEqualTo(FilterType.ANON);
        assertThat(AnyPathFilters.create(anonymize("a"), prune("b")).getStrongestType())
                .isEqualTo(FilterType.PRUNE);
        assertThat(AnyPathFilters.create().getStrongestType()).isNull();
    }

    @Test
    public void starIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new AnyPathFilter("*", FilterType.ANON));
    }
}
