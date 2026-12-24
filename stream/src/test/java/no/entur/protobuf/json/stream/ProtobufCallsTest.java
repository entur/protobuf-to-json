package no.entur.protobuf.json.stream;

import static com.google.common.truth.Truth.assertWithMessage;

import com.google.protobuf.DynamicMessage;
import com.google.protobuf.Message;
import com.google.protobuf.RuntimeVersion;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Compares how protobuf writes messages to a CodedOutputStream with what the stream writers were made for. When a protobuf upgrade
 * fails this test, the difference shows what changed; see docs/protobuf-upgrades.md.
 * <br><br>
 * Each file in src/test/resources/protobuf-calls has the calls of the protobuf version in its name, and of later versions until the
 * next file.
 */
public class ProtobufCallsTest {

    private static final Path EXPECTED_DIRECTORY = Path.of("src/test/resources/protobuf-calls");
    private static final Path ACTUAL_FILE = Path.of("target/protobuf-calls.txt");

    @Test
    public void protobufWritesMessagesAsExpected() throws Exception {
        List<String> actual = recordProbes();
        Files.createDirectories(ACTUAL_FILE.getParent());
        Files.write(ACTUAL_FILE, actual);

        Path expectedFile = findExpectedFile();
        assertWithMessage(
                        "Protobuf %s.%s.%s writes messages in another way than in %s. The actual calls are in stream/%s. "
                                + "See docs/protobuf-upgrades.md",
                        RuntimeVersion.MAJOR, RuntimeVersion.MINOR, RuntimeVersion.PATCH, expectedFile, ACTUAL_FILE)
                .that(String.join("\n", actual))
                .isEqualTo(String.join("\n", Files.readAllLines(expectedFile)));
    }

    private static List<String> recordProbes() throws IOException {
        List<String> lines = new ArrayList<>();
        for (Message probe : ConventionProbes.create()) {
            String name = probe.getDescriptorForType().getFullName();
            lines.add("# " + name + ", generated code");
            lines.addAll(CallRecorder.record(probe));
            lines.add("");
            lines.add("# " + name + ", DynamicMessage");
            lines.addAll(CallRecorder.record(
                    DynamicMessage.parseFrom(probe.getDescriptorForType(), probe.toByteString())));
            lines.add("");
        }
        return lines;
    }

    /**
     * Find the file with the highest version which is not after the version of protobuf at runtime.
     */
    private static Path findExpectedFile() throws IOException {
        int runtimeVersion = toComparable(RuntimeVersion.MAJOR, RuntimeVersion.MINOR);
        try (Stream<Path> files = Files.list(EXPECTED_DIRECTORY)) {
            return files.filter(file -> getVersion(file) <= runtimeVersion)
                    .max(Comparator.comparingInt(ProtobufCallsTest::getVersion))
                    .orElseThrow();
        }
    }

    private static int getVersion(Path file) {
        String[] parts = file.getFileName().toString().split("\\.");
        return toComparable(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]));
    }

    private static int toComparable(int major, int minor) {
        return major * 1000 + minor;
    }
}
