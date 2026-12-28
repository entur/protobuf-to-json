package no.entur.protobuf.json.plan;

import static com.google.common.truth.Truth.assertThat;

import java.io.StringWriter;
import java.util.List;
import no.entur.protobuf.json.TestSupport;
import no.entur.protobuf.json.filter.JsonFilter;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.io.SerializedString;

public class FilteredJsonValuesTest {

    /** the base64 of more bytes than this is longer than an int */
    private static final int MAX_LENGTH = 1_610_612_733;

    @Test
    public void truncatesBase64LongerThanAnInt() {
        assertThat(writeBase64(8, 128, MAX_LENGTH)).isEqualTo("{\"data\":\"AAAAAAAA... + 2147483636\"}");
        assertThat(writeBase64(8, 128, MAX_LENGTH + 1)).isEqualTo("{\"data\":\"AAAAAAAA... + 2147483640\"}");
    }

    @Test
    public void base64LongerThanAnIntExceedsMaxSize() {
        assertThat(writeBase64(-1, 128, MAX_LENGTH)).isEqualTo("{}");
        assertThat(writeBase64(-1, 128, MAX_LENGTH + 1)).isEqualTo("{}");
    }

    /**
     * Write bytes with a length they do not have: only the start is read if the value is truncated or does not fit.
     */
    private static String writeBase64(int maxStringLength, int maxSize, int length) {
        JsonFilter filter =
                new JsonFilter(maxStringLength, maxSize, List.of(), List.of(), "\"*\"", "\"[removed]\"", "... + ");
        StringWriter output = new StringWriter();
        try (JsonGenerator generator = TestSupport.MAPPER.createGenerator(output)) {
            FilteredJsonValues values = new FilteredJsonValues(filter, generator);
            values.startObject(null, 0);
            values.writeBase64(new SerializedString("data"), 7, new byte[16], 0, length);
            values.endObject();
        }
        return output.toString();
    }
}
