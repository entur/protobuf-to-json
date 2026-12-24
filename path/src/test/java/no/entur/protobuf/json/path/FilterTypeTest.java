package no.entur.protobuf.json.path;

import static com.google.common.truth.Truth.assertThat;

import org.junit.jupiter.api.Test;

public class FilterTypeTest {

    @Test
    public void pruneTakesPrecedence() {
        assertThat(FilterType.strongest(FilterType.ANON, FilterType.PRUNE)).isEqualTo(FilterType.PRUNE);
        assertThat(FilterType.strongest(FilterType.PRUNE, FilterType.ANON)).isEqualTo(FilterType.PRUNE);
        assertThat(FilterType.strongest(FilterType.ANON, FilterType.ANON)).isEqualTo(FilterType.ANON);
    }

    @Test
    public void nullIsWeakest() {
        assertThat(FilterType.strongest(null, FilterType.ANON)).isEqualTo(FilterType.ANON);
        assertThat(FilterType.strongest(FilterType.ANON, null)).isEqualTo(FilterType.ANON);
        assertThat(FilterType.strongest(null, null)).isNull();
    }
}
