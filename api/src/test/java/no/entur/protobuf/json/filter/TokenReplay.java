package no.entur.protobuf.json.filter;

import java.io.ByteArrayOutputStream;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import no.entur.protobuf.json.path.FilterType;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.ObjectReadContext;
import tools.jackson.core.ObjectWriteContext;
import tools.jackson.core.json.JsonFactory;

/**
 * Reference writer: copies a JSON document token by token, filtered via {@linkplain FilterContext} the same way as
 * the protobuf writers do.
 */
public final class TokenReplay {

    private static final JsonFactory FACTORY = new JsonFactory();

    private final JsonParser parser;
    private final JsonGenerator generator;
    private final FilterContext context;
    private final JsonFilter filter;

    private TokenReplay(JsonParser parser, JsonGenerator generator, FilterContext context) {
        this.parser = parser;
        this.generator = generator;
        this.context = context;
        this.filter = context.getFilter();
    }

    public static String toChars(String json, JsonFilter filter) {
        StringWriter output = new StringWriter();
        try (JsonParser parser = FACTORY.createParser(ObjectReadContext.empty(), json);
                JsonGenerator generator = FACTORY.createGenerator(ObjectWriteContext.empty(), output)) {
            new TokenReplay(parser, generator, filter.newContext(false)).writeRoot();
        }
        return output.toString();
    }

    public static String toBytes(String json, JsonFilter filter) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (JsonParser parser = FACTORY.createParser(ObjectReadContext.empty(), json);
                JsonGenerator generator = FACTORY.createGenerator(ObjectWriteContext.empty(), output)) {
            new TokenReplay(parser, generator, filter.newContext(true)).writeRoot();
        }
        return output.toString(StandardCharsets.UTF_8);
    }

    private void writeRoot() {
        writeValue(parser.nextToken(), null, false);
    }

    /**
     * Write the value at the current token.
     *
     * @param token     current token
     * @param name      field name, or null if the value is not a field value
     * @param anonymize whether to anonymize the value
     * @return false if writing stopped, as the max size is reached
     */
    private boolean writeValue(JsonToken token, String name, boolean anonymize) {
        if (token == JsonToken.START_OBJECT) {
            return writeObject(name, anonymize);
        }
        if (token == JsonToken.START_ARRAY) {
            return writeArray(name, anonymize);
        }
        if (anonymize) {
            return writeRawValue(name, context.getAnonymizeSize(), filter.getAnonymizeRawJsonValue());
        }
        if (token == JsonToken.VALUE_STRING) {
            return writeString(name, parser.getString());
        }
        return writeLiteral(token, name, parser.getString());
    }

    private boolean writeObject(String name, boolean anonymize) {
        if (!context.startObject(nameSize(name))) {
            parser.skipChildren();
            return false;
        }
        writeName(name);
        generator.writeStartObject();
        boolean writing = true;
        while (parser.nextToken() == JsonToken.PROPERTY_NAME) {
            String fieldName = parser.currentName();
            JsonToken valueToken = parser.nextToken();
            if (writing) {
                writing = writeField(valueToken, fieldName, anonymize);
            } else {
                parser.skipChildren();
            }
        }
        context.endObject();
        generator.writeEndObject();
        return writing;
    }

    private boolean writeField(JsonToken token, String name, boolean anonymize) {
        if (anonymize || !context.hasPaths()) {
            // paths are not matched within anonymized values
            return writeValue(token, name, anonymize);
        }
        FilterType type = context.matchName(name);
        if (type == FilterType.PRUNE) {
            parser.skipChildren();
            return writeRawValue(name, context.getPruneSize(), filter.getPruneRawJsonValue());
        }
        return writeValue(token, name, type == FilterType.ANON);
    }

    private boolean writeArray(String name, boolean anonymize) {
        if (!context.startArray(nameSize(name))) {
            parser.skipChildren();
            return false;
        }
        writeName(name);
        generator.writeStartArray();
        boolean writing = true;
        JsonToken next = parser.nextToken();
        while (next != JsonToken.END_ARRAY) {
            if (writing) {
                writing = writeValue(next, null, anonymize);
            } else {
                parser.skipChildren();
            }
            next = parser.nextToken();
        }
        context.endArray();
        generator.writeEndArray();
        return writing;
    }

    private boolean writeRawValue(String name, int size, String rawJsonValue) {
        if (!context.scalar(nameSize(name), size)) {
            return false;
        }
        writeName(name);
        generator.writeRawValue(rawJsonValue);
        return true;
    }

    private boolean writeString(String name, String text) {
        int keep = MaxStringLength.getTruncatedLength(
                text, filter.getMaxStringLength(), filter.getTruncateMessageLength());
        if (keep != -1) {
            return writeTruncated(name, text, keep);
        }
        int size = 0;
        if (context.isSizing()) {
            size = context.getQuotedSize(text);
        }
        if (!context.scalar(nameSize(name), size)) {
            return false;
        }
        writeName(name);
        generator.writeString(text);
        return true;
    }

    private boolean writeTruncated(String name, String text, int keep) {
        int removed = text.length() - keep;
        int size = 0;
        if (context.isSizing()) {
            size = context.getTruncatedSize(text, keep, removed);
        }
        if (!context.scalar(nameSize(name), size)) {
            return false;
        }
        char[] message = filter.getTruncateMessageChars();
        char[] buffer = new char[keep + message.length + 10];
        int length = MaxStringLength.fill(text, keep, message, removed, buffer);
        writeName(name);
        generator.writeString(buffer, 0, length);
        return true;
    }

    private boolean writeLiteral(JsonToken token, String name, String text) {
        if (!context.scalar(nameSize(name), text.length())) {
            return false;
        }
        writeName(name);
        switch (token) {
            case VALUE_NUMBER_INT, VALUE_NUMBER_FLOAT -> generator.writeNumber(text);
            case VALUE_TRUE -> generator.writeBoolean(true);
            case VALUE_FALSE -> generator.writeBoolean(false);
            case VALUE_NULL -> generator.writeNull();
            default -> throw new IllegalStateException("Unexpected " + token);
        }
        return true;
    }

    private int nameSize(String name) {
        if (name == null || !context.isSizing()) {
            return 0;
        }
        return context.getNameSize(name);
    }

    private void writeName(String name) {
        if (name != null) {
            generator.writeName(name);
        }
    }
}
