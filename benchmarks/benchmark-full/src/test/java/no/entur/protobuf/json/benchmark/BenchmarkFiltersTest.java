package no.entur.protobuf.json.benchmark;

import static com.google.common.truth.Truth.assertWithMessage;

import com.google.protobuf.Message;
import com.google.protobuf.util.JsonFormat;
import java.util.ArrayList;
import java.util.List;
import no.entur.protobuf.json.test.BenchmarkPayloads;
import no.entur.protobuf.json.test.RandomMessages;
import no.entur.protobuf.json.transcode.TranscodingProtobufJsonWriter;
import org.junit.jupiter.api.Test;

/**
 * Every path of the filters matches a field of its payload.
 */
public class BenchmarkFiltersTest {

    private static final JsonFormat.TypeRegistry TYPE_REGISTRY = RandomMessages.createTypeRegistry();

    private static TranscodingProtobufJsonWriter.Builder newBuilder() {
        return TranscodingProtobufJsonWriter.newBuilder().withTypeRegistry(TYPE_REGISTRY);
    }

    @Test
    public void everyPathMatches() throws Exception {
        for (String payload : BenchmarkPayloads.NAMES) {
            Message message = BenchmarkPayloads.create(payload);
            String unfiltered = newBuilder().build().writeAsString(message);

            List<String> anonymize = new ArrayList<>(BenchmarkFilters.ANY_PATHS.get(payload));
            anonymize.addAll(BenchmarkFilters.MIXED_ANONYMIZE.get(payload));
            for (String path : anonymize) {
                String filtered = newBuilder().withAnonymizePaths(path).build().writeAsString(message);
                assertWithMessage(payload + " " + path).that(filtered).isNotEqualTo(unfiltered);
            }
            for (String path : BenchmarkFilters.MIXED_PRUNE.get(payload)) {
                String filtered = newBuilder().withPrunePaths(path).build().writeAsString(message);
                assertWithMessage(payload + " " + path).that(filtered).isNotEqualTo(unfiltered);
            }
        }
    }
}
