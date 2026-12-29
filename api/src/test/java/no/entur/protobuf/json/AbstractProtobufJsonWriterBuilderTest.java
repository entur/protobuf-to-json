package no.entur.protobuf.json;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import no.entur.protobuf.json.filter.JsonFilter;
import no.entur.protobuf.json.path.FilterType;
import org.junit.jupiter.api.Test;

public class AbstractProtobufJsonWriterBuilderTest {

    private static class Builder extends AbstractProtobufJsonWriterBuilder<Builder> {
        JsonFilter build() {
            return buildFilter();
        }
    }

    @Test
    public void noFilter() {
        assertThat(new Builder().build()).isNull();
    }

    @Test
    public void options() {
        JsonFilter filter = new Builder()
                .withMaxStringLength(10)
                .withMaxSize(100)
                .withAnonymizeKeys("password")
                .withPrunePaths("$.a.b")
                .build();

        assertThat(filter.getMaxStringLength()).isEqualTo(10);
        assertThat(filter.hasMaxStringLength()).isTrue();
        assertThat(filter.getMaxSize()).isEqualTo(100);
        assertThat(filter.hasMaxSize()).isTrue();
        assertThat(filter.hasPaths()).isTrue();
        assertThat(filter.getPathFilter().newMatcher().matchName(3, "password")).isEqualTo(FilterType.ANON);
        assertThat(filter.getAnonymizeRawJsonValue()).isEqualTo("\"*\"");
        assertThat(filter.getPruneRawJsonValue()).isEqualTo("\"[removed]\"");
        assertThat(filter.getTruncateMessage()).isEqualTo("... + ");
    }

    @Test
    public void messagesAreEscaped() {
        JsonFilter filter = new Builder()
                .withMaxStringLength(10)
                .withAnonymizeMessage("x\"y")
                .withPruneMessage("gone\n")
                .withTruncateMessage("..\"")
                .build();

        assertThat(filter.getAnonymizeRawJsonValue()).isEqualTo("\"x\\\"y\"");
        assertThat(filter.getPruneRawJsonValue()).isEqualTo("\"gone\\n\"");
        assertThat(filter.getTruncateMessage()).isEqualTo("..\"");
        assertThat(filter.newContext(false).getTruncateMessageSize()).isEqualTo(4);
        assertThat(filter.getAnonymizeSize(false)).isEqualTo(6);
        assertThat(filter.getPruneSize(true)).isEqualTo(8);
    }

    @Test
    public void truncateMessageSize() {
        JsonFilter filter =
                new Builder().withMaxStringLength(10).withTruncateMessage("…😀").build();

        assertThat(filter.newContext(false).getTruncateMessageSize()).isEqualTo(3);
        assertThat(filter.newContext(true).getTruncateMessageSize()).isEqualTo(3 + 4);
        assertThat(filter.newContext(true, true).getTruncateMessageSize()).isEqualTo(3 + 12);
    }

    @Test
    public void rawJsonValue() {
        JsonFilter filter =
                new Builder().withMaxSize(10).withAnonymizeRawJsonValue("null").build();

        assertThat(filter.getAnonymizeRawJsonValue()).isEqualTo("null");
    }

    @Test
    public void onlyMaxSize() {
        JsonFilter filter = new Builder().withMaxSize(10).build();

        assertThat(filter.hasMaxStringLength()).isFalse();
        assertThat(filter.hasPaths()).isFalse();
    }

    @Test
    public void invalidOptions() {
        assertThrows(IllegalArgumentException.class, () -> new Builder().withMaxStringLength(-2));
        assertThrows(IllegalArgumentException.class, () -> new Builder().withMaxSize(-2));
        // no room for an empty object
        assertThrows(IllegalArgumentException.class, () -> new Builder().withMaxSize(0));
        assertThrows(IllegalArgumentException.class, () -> new Builder().withMaxSize(1));
        assertThrows(
                IllegalArgumentException.class,
                () -> new Builder().withAnonymizePaths("a.b").build());
        assertThrows(
                IllegalArgumentException.class,
                () -> new Builder().withPrunePaths("$.a[0]").build());
        assertThrows(IllegalArgumentException.class, () -> new Builder().withUnresolvedAny(null));
        // half of a surrogate pair
        assertThrows(IllegalArgumentException.class, () -> new Builder().withTruncateMessage("\ud83d..."));
        assertThrows(IllegalArgumentException.class, () -> new Builder().withTruncateMessage("...\ude00"));
    }
}
