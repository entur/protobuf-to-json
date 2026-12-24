package no.entur.protobuf.json.test;

import static com.google.common.truth.Truth.assertThat;

import com.google.protobuf.Message;
import com.google.protobuf.util.JsonFormat;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class PayloadFilesTest {

    private static final JsonFormat.Printer PRINTER = JsonFormat.printer()
            .usingTypeRegistry(RandomMessages.createTypeRegistry())
            .omittingInsignificantWhitespace();

    @Test
    public void payloadsAreTheSameEveryTime() {
        for (String name : BenchmarkPayloads.NAMES) {
            assertThat(BenchmarkPayloads.create(name).toByteArray())
                    .isEqualTo(BenchmarkPayloads.create(name).toByteArray());
        }
    }

    @Test
    public void writesBenchmarkPayloadsAsBinaryAndJson(@TempDir Path directory) throws Exception {
        PayloadFiles.write(directory);

        for (String name : BenchmarkPayloads.NAMES) {
            Message message = BenchmarkPayloads.create(name);
            byte[] binary = Files.readAllBytes(directory.resolve(name + ".binpb"));
            assertThat(message.getParserForType().parseFrom(binary)).isEqualTo(message);

            // not parsed, as JSON does not round-trip, i.e. a Value without a kind is written as null
            String json = Files.readString(directory.resolve(name + ".json"), StandardCharsets.UTF_8);
            assertThat(json).isEqualTo(PRINTER.print(message));
        }
    }

    @Test
    public void writesALinePerRandomAndFilterMessage(@TempDir Path directory) throws Exception {
        PayloadFiles.write(directory);

        assertThat(readLines(directory, PayloadFiles.RANDOM_MESSAGES_FILE)).hasSize(PayloadFiles.RANDOM_MESSAGES);
        assertThat(readLines(directory, PayloadFiles.FILTER_MESSAGES_FILE))
                .hasSize(3 + FilterTestMessages.create().size() + 10);
    }

    @Test
    public void writesNameTypeBinaryAndJsonPerLine(@TempDir Path directory) throws Exception {
        PayloadFiles.write(directory);

        List<String> lines = readLines(directory, PayloadFiles.PROTOBUF_JACKSON_FILE);
        Map<String, Message> messages = ProtobufJacksonTestMessages.create();
        assertThat(lines).hasSize(messages.size());

        Iterator<String> lineIterator = lines.iterator();
        for (Map.Entry<String, Message> entry : messages.entrySet()) {
            Message message = entry.getValue();
            String type = message.getDescriptorForType().getFullName();
            String binary = Base64.getEncoder().encodeToString(message.toByteArray());

            String[] columns = lineIterator.next().split("\t", -1);
            assertThat(columns).hasLength(5);
            assertThat(List.of(columns).subList(0, 4))
                    .containsExactly(entry.getKey(), type, binary, PRINTER.print(message))
                    .inOrder();
        }
    }

    private static List<String> readLines(Path directory, String file) throws IOException {
        return Files.readAllLines(directory.resolve(file), StandardCharsets.UTF_8);
    }
}
