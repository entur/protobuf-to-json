package no.entur.protobuf.json.stream;

import static com.google.common.truth.Truth.assertWithMessage;

/**
 * If the stream writers cannot handle a protobuf version, they delegate to the transcoding writers, which write the same JSON. Their
 * tests would then pass without testing them.
 */
public final class StreamingAssertions {

    private StreamingAssertions() {}

    public static void assertStreamWritersDoNotDelegate() {
        for (SinkType sinkType : SinkType.values()) {
            assertWithMessage("The %s stream writers write JSON themselves, see docs/protobuf-upgrades.md", sinkType)
                    .that(JsonCodedOutputStreamFactory.isAvailable(sinkType))
                    .isTrue();
        }
    }
}
