package no.entur.protobuf.json.jsonformat;

import com.google.protobuf.MessageLite;
import com.google.protobuf.MessageOrBuilder;
import com.google.protobuf.util.JsonFormat;
import java.io.IOException;
import java.io.UncheckedIOException;
import no.entur.protobuf.json.ProtobufJsonWriter;
import tools.jackson.core.JsonGenerator;

/**
 * {@linkplain ProtobufJsonWriter} using {@linkplain JsonFormat}, for reference. Does not support filtering.
 */
public class JsonFormatProtobufJsonWriter implements ProtobufJsonWriter<MessageOrBuilder, JsonGenerator> {

    /**
     * @param typeRegistry types for resolving google.protobuf.Any
     * @return writer which omits insignificant whitespace
     */
    public static JsonFormatProtobufJsonWriter create(JsonFormat.TypeRegistry typeRegistry) {
        return new JsonFormatProtobufJsonWriter(
                JsonFormat.printer().usingTypeRegistry(typeRegistry).omittingInsignificantWhitespace());
    }

    private final JsonFormat.Printer printer;

    public JsonFormatProtobufJsonWriter(JsonFormat.Printer printer) {
        this.printer = printer;
    }

    @Override
    public boolean write(MessageOrBuilder message, JsonGenerator generator) {
        generator.writeRawValue(writeAsString(message));
        return true;
    }

    @Override
    public String writeAsString(MessageOrBuilder message) {
        StringBuilder builder = new StringBuilder(estimateLength(message));
        try {
            printer.appendTo(message, builder);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return builder.toString();
    }

    private static int estimateLength(MessageOrBuilder message) {
        if (message instanceof MessageLite messageLite) {
            return Math.max(messageLite.getSerializedSize() * 4, 32);
        }
        return 256;
    }

    public JsonFormat.Printer getPrinter() {
        return printer;
    }
}
