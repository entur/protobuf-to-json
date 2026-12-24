package no.entur.protobuf.json.stream;

import com.google.protobuf.DynamicMessage;
import com.google.protobuf.Message;
import com.google.protobuf.Timestamp;
import com.google.protobuf.util.JsonFormat;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Locale;
import no.entur.protobuf.json.filter.JsonFilter;
import no.entur.protobuf.json.plan.FilteredJsonValues;
import no.entur.protobuf.json.plan.MessagePlan;
import no.entur.protobuf.json.plan.MessagePlan.Plans;
import no.entur.protobuf.json.plan.ProtobufJsonWriterSupport;
import no.entur.protobuf.json.transcode.FilteringTranscodingProtobufJsonWriter;
import no.entur.protobuf.json.transcode.TranscodingProtobufJsonWriter;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.ObjectWriteContext;

/**
 * Checks that the sinks handle how the protobuf version at runtime writes messages to a {@linkplain com.google.protobuf.CodedOutputStream}.
 * A protobuf upgrade which writes packed fields, maps, strings, bytes or nested messages through other methods, or in
 * another order, would otherwise make the stream writers drop or garble fields silently.
 * <br><br>
 * Probe messages bundled with protobuf-java are written by a sink, and must give the same JSON as the transcoding writers,
 * which read the binary format. The probes are written by their generated code, which calls the runtime's
 * helpers (e.g. for maps), and as {@linkplain DynamicMessage}s, whose reflection-based serialization is also used for
 * messages optimized for code size. See {@linkplain ConventionProbes} for what they cover.
 * No probe is skipped: the transcoding writers write all of them with every supported protobuf version, also the map probe
 * (google.protobuf.Struct, whose values have an enum field) without the custom enum names of protobuf-java-util 4.36.
 * So a probe which a sink fails on, or writes differently, always fails the check.
 * <br><br>
 * The check runs once for each sink, the first time a writer which uses it is created: the unfiltered writers only load and
 * check the unfiltered sink, and the filtering writers only the filtering sink (and the filter classes).
 */
final class CodedOutputStreamConventions {

    private static final JsonFormat.TypeRegistry TYPE_REGISTRY =
            JsonFormat.TypeRegistry.newBuilder().add(Timestamp.getDescriptor()).build();

    // in holders, so that each sink is checked the first time it is used
    private static final class Unfiltered {

        private static final Throwable FAILURE = check(SinkType.UNFILTERED);

        private Unfiltered() {}
    }

    private static final class Filtering {

        // matches no field of the probes, so that values are matched against a path but not filtered
        private static final JsonFilter FILTER = new JsonFilter(
                -1,
                -1,
                Collections.singletonList("$..none"),
                null,
                JsonFilter.DEFAULT_ANONYMIZE_RAW_JSON_VALUE,
                JsonFilter.DEFAULT_PRUNE_RAW_JSON_VALUE,
                JsonFilter.DEFAULT_TRUNCATE_MESSAGE);

        private static final Throwable FAILURE = check(SinkType.FILTERING);

        private Filtering() {}

        private static void verify(Message message, Plans plans, MessagePlan plan, byte[] bytes) throws IOException {
            FilteringTranscodingProtobufJsonWriter transcoder =
                    new FilteringTranscodingProtobufJsonWriter(plans, TYPE_REGISTRY, FILTER);
            String expected = write(generator -> transcoder.writeMessage(
                    bytes, 0, bytes.length, plan, new FilteredJsonValues(FILTER, generator), null, null, 0, false));
            compare(
                    message,
                    FilteringCodedOutputStreamJsonSink.class,
                    expected,
                    generator -> new FilteringCodedOutputStreamJsonSink(
                                    plans, transcoder, new FilteredJsonValues(FILTER, generator))
                            .write(message));
        }
    }

    private CodedOutputStreamConventions() {}

    /**
     * Check that a sink writes the probe messages correctly.
     *
     * @param sinkType the sink to check
     * @throws IllegalStateException if not
     */
    static void verify(SinkType sinkType) {
        Throwable failure = getFailure(sinkType);
        if (failure != null) {
            throw new IllegalStateException(
                    "The " + sinkType.name().toLowerCase(Locale.ROOT)
                            + " stream writers do not handle how this protobuf version writes messages to a CodedOutputStream",
                    failure);
        }
    }

    private static Throwable getFailure(SinkType sinkType) {
        if (sinkType == SinkType.FILTERING) {
            return Filtering.FAILURE;
        }
        return Unfiltered.FAILURE;
    }

    private static Throwable check(SinkType sinkType) {
        try {
            for (Message probe : ConventionProbes.create()) {
                verify(probe, probe, sinkType);
                verify(probe, DynamicMessage.parseFrom(probe.getDescriptorForType(), probe.toByteString()), sinkType);
            }
            return null;
        } catch (RuntimeException | IOException | LinkageError e) {
            return e;
        }
    }

    /**
     * Write a message with both sinks, and compare with what the transcoding writers write for a probe.
     *
     * @param probe   the probe, of which the binary form is transcoded
     * @param message the message the sinks write: the probe, or a message which writes the same fields
     * @throws IllegalStateException if a sink fails or writes different JSON
     * @throws IOException           if transcoding fails
     */
    static void verify(Message probe, Message message) throws IOException {
        verify(probe, message, SinkType.UNFILTERED);
        verify(probe, message, SinkType.FILTERING);
    }

    /**
     * Write a message with a sink, and compare with what the transcoding writer writes for a probe.
     *
     * @param probe    the probe, of which the binary form is transcoded
     * @param message  the message the sink writes: the probe, or a message which writes the same fields
     * @param sinkType the sink to check
     * @throws IllegalStateException if the sink fails or writes different JSON
     * @throws IOException           if transcoding fails
     */
    static void verify(Message probe, Message message, SinkType sinkType) throws IOException {
        Plans plans = new Plans();
        MessagePlan plan = plans.get(probe.getDescriptorForType());
        byte[] bytes = probe.toByteArray();

        // the transcoders write the probes as regular messages, like the sinks do
        if (sinkType == SinkType.FILTERING) {
            Filtering.verify(message, plans, plan, bytes);
        } else {
            TranscodingProtobufJsonWriter transcoder = new TranscodingProtobufJsonWriter(plans, TYPE_REGISTRY);
            String expected =
                    write(generator -> transcoder.writeMessage(bytes, 0, bytes.length, plan, generator, null));
            compare(
                    message,
                    CodedOutputStreamJsonSink.class,
                    expected,
                    generator -> new CodedOutputStreamJsonSink(plans, transcoder, generator).write(message));
        }
    }

    private static void compare(Message message, Class<?> sink, String expected, Write write) throws IOException {
        String name = message.getDescriptorForType().getFullName();
        String actual;
        try {
            actual = write(write);
        } catch (RuntimeException e) {
            // e.g. a method the sink does not handle, or an invalid JSON structure
            throw new IllegalStateException(sink.getSimpleName() + " failed to write " + name, e);
        }
        if (!expected.equals(actual)) {
            throw new IllegalStateException(
                    sink.getSimpleName() + " wrote " + name + " as " + actual + ", expected " + expected);
        }
    }

    private interface Write {
        void write(JsonGenerator generator) throws IOException;
    }

    private static String write(Write write) throws IOException {
        // as ProtobufJsonWriterSupport.writeAsString
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (JsonGenerator generator =
                ProtobufJsonWriterSupport.JSON_FACTORY.createGenerator(ObjectWriteContext.empty(), output)) {
            write.write(generator);
        }
        return output.toString(StandardCharsets.UTF_8);
    }
}
