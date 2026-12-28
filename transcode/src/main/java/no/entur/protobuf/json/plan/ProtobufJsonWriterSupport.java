package no.entur.protobuf.json.plan;

import com.google.protobuf.Message;
import com.google.protobuf.MessageLite;
import com.google.protobuf.MessageOrBuilder;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import no.entur.protobuf.json.ProtobufJsonWriter;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.ObjectWriteContext;
import tools.jackson.core.json.JsonFactory;

/**
 * Internal; shared by the JSON writer implementations.
 */
public final class ProtobufJsonWriterSupport {

    public static final JsonFactory JSON_FACTORY = JsonFactory.builder().build();

    private static final int MIN_BUFFER_SIZE = 32;
    private static final int DEFAULT_BUFFER_SIZE = 256;

    private ProtobufJsonWriterSupport() {}

    /**
     * Write a message as a JSON string.
     *
     * @param writer  writer
     * @param message message or builder
     * @return JSON
     * @throws java.io.UncheckedIOException if the message cannot be written, see {@linkplain ProtobufJsonWriter}
     */
    public static String writeAsString(
            ProtobufJsonWriter<MessageOrBuilder, JsonGenerator> writer, MessageOrBuilder message) {
        ByteArrayOutputStream output = new ByteArrayOutputStream(getInitialBufferSize(message));
        try (JsonGenerator generator = JSON_FACTORY.createGenerator(ObjectWriteContext.empty(), output)) {
            writer.write(message, generator);
        }
        return output.toString(StandardCharsets.UTF_8);
    }

    private static int getInitialBufferSize(MessageOrBuilder message) {
        if (message instanceof MessageLite messageLite) {
            // JSON is typically about twice as large as the binary format
            return Math.max(messageLite.getSerializedSize() * 2, MIN_BUFFER_SIZE);
        }
        return DEFAULT_BUFFER_SIZE;
    }

    /**
     * Get the message to write.
     *
     * @param messageOrBuilder message or builder
     * @return the message, or a message with the current contents of the builder; required fields may be missing
     */
    public static Message toMessage(MessageOrBuilder messageOrBuilder) {
        if (messageOrBuilder instanceof Message message) {
            return message;
        }
        return ((Message.Builder) messageOrBuilder).buildPartial();
    }
}
