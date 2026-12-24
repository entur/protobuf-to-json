package no.entur.protobuf.json.plan;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.UnsafeByteOperations;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import no.entur.protobuf.json.filter.JsonTimes;
import no.entur.protobuf.json.plan.MessagePlan.EnumNames;
import no.entur.protobuf.json.plan.MessagePlan.FieldInfo;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.SerializableString;
import tools.jackson.core.io.SerializedString;
import tools.jackson.core.json.UTF8JsonGenerator;
import tools.jackson.core.util.JsonGeneratorDelegate;

/**
 * Write (scalar) field values from their wire format representation, using the
 * <a href="https://protobuf.dev/programming-guides/json/">ProtoJSON format</a>
 * (e.g. 64-bit integers as strings, unsigned integers as unsigned, bytes as base64).
 * <br><br>
 * Internal; shared by the JSON writer implementations.
 */
public final class JsonValues {

    static final String NAN = "NaN";

    /** the type URL of a google.protobuf.Any */
    public static final SerializableString TYPE_NAME = new SerializedString("@type");
    /** the value of a google.protobuf.Any of a well-known type */
    public static final SerializableString VALUE_NAME = new SerializedString("value");
    /** the payload of an unresolved google.protobuf.Any */
    public static final SerializableString UNRESOLVED_VALUE_NAME = new SerializedString("@value");

    /** strings up to this length are written from a buffer, see {@linkplain #writeString(JsonGenerator, String)} */
    private static final int MAX_BUFFERED_STRING_LENGTH = 1024;

    private static final ThreadLocal<char[]> STRING_BUFFERS = new ThreadLocal<>();

    private JsonValues() {}

    /**
     * Write a string. Jackson 3 generators write the characters of short strings one by one (with {@code charAt}), which is
     * slower than writing them from a {@code char[]}, so short strings are copied to a (per thread) buffer first.
     *
     * @param generator target
     * @param value     string
     */
    public static void writeString(JsonGenerator generator, String value) {
        int length = value.length();
        if (length > MAX_BUFFERED_STRING_LENGTH) {
            generator.writeString(value);
            return;
        }
        char[] buffer = STRING_BUFFERS.get();
        if (buffer == null || buffer.length < length) {
            buffer = new char[Math.min(MAX_BUFFERED_STRING_LENGTH, Math.max(64, Integer.highestOneBit(length) << 1))];
            STRING_BUFFERS.set(buffer);
        }
        value.getChars(0, length, buffer, 0);
        generator.writeString(buffer, 0, length);
    }

    /**
     * Write a varint-encoded value.
     *
     * @param generator target
     * @param field field
     * @param raw value as on the wire (i.e. zigzag-encoded for sint32 and sint64)
     */
    public static void writeVarint(JsonGenerator generator, FieldInfo field, long raw) {
        switch (field.type) {
            case INT32 -> generator.writeNumber((int) raw);
            case UINT32 -> generator.writeNumber(raw & 0xFFFFFFFFL);
            case SINT32 -> generator.writeNumber(CodedInputStream.decodeZigZag32((int) raw));
            case INT64 -> generator.writeString(Long.toString(raw));
            case UINT64 -> generator.writeString(Long.toUnsignedString(raw));
            case SINT64 -> generator.writeString(Long.toString(CodedInputStream.decodeZigZag64(raw)));
            case BOOL -> generator.writeBoolean(raw != 0);
            case ENUM -> writeEnum(generator, field.enumNames, (int) raw);
            default -> throw new IllegalStateException("Unexpected varint field type " + field.type);
        }
    }

    public static void writeFixed32(JsonGenerator generator, FieldInfo field, int raw) {
        switch (field.type) {
            case FIXED32 -> generator.writeNumber(raw & 0xFFFFFFFFL);
            case SFIXED32 -> generator.writeNumber(raw);
            case FLOAT -> writeFloat(generator, Float.intBitsToFloat(raw));
            default -> throw new IllegalStateException("Unexpected fixed32 field type " + field.type);
        }
    }

    public static void writeFixed64(JsonGenerator generator, FieldInfo field, long raw) {
        switch (field.type) {
            case FIXED64 -> generator.writeString(Long.toUnsignedString(raw));
            case SFIXED64 -> generator.writeString(Long.toString(raw));
            case DOUBLE -> writeDouble(generator, Double.longBitsToDouble(raw));
            default -> throw new IllegalStateException("Unexpected fixed64 field type " + field.type);
        }
    }

    public static void writeFloat(JsonGenerator generator, float value) {
        if (Float.isNaN(value)) {
            generator.writeString(NAN);
        } else if (Float.isInfinite(value)) {
            generator.writeString(getInfinityName(value));
        } else {
            generator.writeNumber(value);
        }
    }

    public static void writeDouble(JsonGenerator generator, double value) {
        if (Double.isNaN(value)) {
            generator.writeString(NAN);
        } else if (Double.isInfinite(value)) {
            generator.writeString(getInfinityName(value));
        } else {
            generator.writeNumber(value);
        }
    }

    /**
     * @param infinity positive or negative infinity
     * @return how it is written
     */
    static String getInfinityName(double infinity) {
        if (infinity > 0) {
            return "Infinity";
        }
        return "-Infinity";
    }

    public static void writeEnum(JsonGenerator generator, EnumNames names, int number) {
        if (names.isNullValue()) {
            generator.writeNull();
            return;
        }
        SerializableString name = names.getName(number);
        if (name != null) {
            generator.writeString(name);
        } else {
            generator.writeNumber(number);
        }
    }

    /**
     * Write a valid timestamp, see {@linkplain JsonTimes#isValidTimestamp(long, int)}.
     *
     * @param generator target
     * @param seconds   seconds since the epoch
     * @param nanos     nanos
     */
    public static void writeTimestamp(JsonGenerator generator, long seconds, int nanos) {
        char[] buffer = new char[JsonTimes.MAX_TIMESTAMP_LENGTH];
        generator.writeString(buffer, 0, JsonTimes.formatTimestamp(seconds, nanos, buffer));
    }

    /**
     * Write a valid duration, see {@linkplain JsonTimes#isValidDuration(long, int)}.
     *
     * @param generator target
     * @param seconds   seconds
     * @param nanos     nanos
     */
    public static void writeDuration(JsonGenerator generator, long seconds, int nanos) {
        char[] buffer = new char[JsonTimes.MAX_DURATION_LENGTH];
        generator.writeString(buffer, 0, JsonTimes.formatDuration(seconds, nanos, buffer));
    }

    /**
     * Check whether a generator writes bytes, so that it supports writing UTF-8 strings directly.
     *
     * @param generator generator
     * @return true if UTF-8 strings can be written directly
     */
    public static boolean isUtf8(JsonGenerator generator) {
        while (generator instanceof JsonGeneratorDelegate delegate) {
            generator = delegate.delegate();
        }
        return generator instanceof UTF8JsonGenerator;
    }

    /**
     * Write a string field from its UTF-8 bytes, without decoding if possible.
     */
    public static void writeUtf8(JsonGenerator generator, FieldInfo field, byte[] bytes, int offset, int length) {
        if (!isUtf8(generator) || isMalformed(field.validateUtf8, bytes, offset, length)) {
            // decoding replaces malformed input, like protobuf does when decoding to a String
            generator.writeString(new String(bytes, offset, length, StandardCharsets.UTF_8));
        } else {
            generator.writeUTF8String(bytes, offset, length);
        }
    }

    /**
     * @param validateUtf8 whether the bytes might not be valid UTF-8, see {@linkplain FieldInfo#validateUtf8}
     * @return true if the bytes are not valid UTF-8
     */
    static boolean isMalformed(boolean validateUtf8, byte[] bytes, int offset, int length) {
        return validateUtf8
                && !UnsafeByteOperations.unsafeWrap(bytes, offset, length).isValidUtf8();
    }

    public static void writeBase64(JsonGenerator generator, byte[] bytes, int offset, int length) {
        ByteBuffer encoded = Base64.getEncoder().encode(ByteBuffer.wrap(bytes, offset, length));
        int encodedOffset = encoded.arrayOffset() + encoded.position();
        if (isUtf8(generator)) {
            // base64 never needs escaping
            generator.writeRawUTF8String(encoded.array(), encodedOffset, encoded.remaining());
        } else {
            generator.writeString(
                    new String(encoded.array(), encodedOffset, encoded.remaining(), StandardCharsets.ISO_8859_1));
        }
    }

    // map keys are always strings

    public static String varintKey(FieldInfo key, long raw) {
        return switch (key.type) {
            case INT32 -> Integer.toString((int) raw);
            case UINT32 -> Long.toString(raw & 0xFFFFFFFFL);
            case SINT32 -> Integer.toString(CodedInputStream.decodeZigZag32((int) raw));
            case INT64 -> Long.toString(raw);
            case UINT64 -> Long.toUnsignedString(raw);
            case SINT64 -> Long.toString(CodedInputStream.decodeZigZag64(raw));
            case BOOL -> Boolean.toString(raw != 0);
            default -> throw new IllegalStateException("Unexpected varint map key type " + key.type);
        };
    }

    public static String fixed32Key(FieldInfo key, int raw) {
        return switch (key.type) {
            case FIXED32 -> Long.toString(raw & 0xFFFFFFFFL);
            case SFIXED32 -> Integer.toString(raw);
            default -> throw new IllegalStateException("Unexpected fixed32 map key type " + key.type);
        };
    }

    public static String fixed64Key(FieldInfo key, long raw) {
        return switch (key.type) {
            case FIXED64 -> Long.toUnsignedString(raw);
            case SFIXED64 -> Long.toString(raw);
            default -> throw new IllegalStateException("Unexpected fixed64 map key type " + key.type);
        };
    }

    public static String defaultKey(FieldInfo key) {
        return switch (key.type) {
            case BOOL -> "false";
            case STRING -> "";
            default -> "0";
        };
    }
}
