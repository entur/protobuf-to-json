package no.entur.protobuf.json.lite;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.SerializableString;
import com.google.protobuf.ByteString;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import no.entur.protobuf.json.filter.FilterContext;
import no.entur.protobuf.json.filter.JsonFilter;
import no.entur.protobuf.json.filter.JsonOutputSize;
import no.entur.protobuf.json.filter.MaxStringLength;
import no.entur.protobuf.json.path.FilterType;

/**
 * Writes JSON values for a single filtered write, with a Jackson 2 generator. Every token is checked with the
 * {@linkplain FilterContext} before it is written, so a field name is written together with its value, and nothing
 * is written once max size is reached. Long strings are truncated, but not strings which are not text: 64-bit integers,
 * enum names, timestamps, durations, and NaN and infinity.
 * <br><br>
 * The methods take the pending field name, either pre-encoded (a {@linkplain SerializableString}, for fields) or a
 * {@linkplain String} (map and struct keys), or null for array elements and the root value, and its size; they return
 * false if writing stopped because of max size.
 * <br><br>
 * Not thread-safe.
 */
final class FilteredJsonValues {

    // the fields of an unresolved google.protobuf.Any, which paths match as usual
    private static final String[] UNRESOLVED_ANY_NAMES = {
        LiteProtobufJsonWriter.TYPE_NAME, LiteProtobufJsonWriter.UNRESOLVED_VALUE_NAME
    };

    /** room for the number of characters removed */
    private static final int MAX_DIGITS = 10;

    private final JsonGenerator generator;
    private final JsonFilter filter;
    private final FilterContext context;

    private final boolean utf8;
    private final boolean sizing;
    private final boolean paths;
    private final int maxStringLength;
    private final int truncateMessageLength;

    private final String anonymizeRawJsonValue;
    private final String pruneRawJsonValue;
    private final int anonymizeSize;
    private final int pruneSize;

    private char[] charBuffer;
    private byte[] byteBuffer;

    FilteredJsonValues(JsonFilter filter, JsonGenerator generator) {
        this.generator = generator;
        this.filter = filter;
        this.utf8 = LiteJsonValues.isUtf8(generator);
        this.context = filter.newContext(utf8, utf8 && LiteJsonValues.isEscapeSurrogates(generator));

        this.sizing = context.isSizing();
        this.paths = context.hasPaths();
        this.maxStringLength = filter.getMaxStringLength();
        this.truncateMessageLength = filter.getTruncateMessageLength();

        this.anonymizeRawJsonValue = filter.getAnonymizeRawJsonValue();
        this.pruneRawJsonValue = filter.getPruneRawJsonValue();
        this.anonymizeSize = context.getAnonymizeSize();
        this.pruneSize = context.getPruneSize();
    }

    FilterContext getContext() {
        return context;
    }

    boolean isStopped() {
        return context.isStopped();
    }

    // ---- names and paths ----

    /**
     * @return size of the field name as written, or 0 if there is no max size
     */
    int getNameSize(LiteFieldInfo field) {
        if (sizing) {
            return field.getNameSize(utf8);
        }
        return 0;
    }

    int getNameSize(String name) {
        if (sizing) {
            return context.getNameSize(name);
        }
        return 0;
    }

    /**
     * Find how to filter the value of a field in the current object.
     *
     * @param anonymize whether all values of the current object are anonymized
     * @return prune, anonymize, or null
     */
    FilterType getFilterType(LiteFieldInfo field, boolean anonymize) {
        return getFilterType(field.jsonName, anonymize);
    }

    FilterType getFilterType(String name, boolean anonymize) {
        if (anonymize) {
            return FilterType.ANON;
        }
        if (paths) {
            return context.matchName(name);
        }
        return null;
    }

    /**
     * Match the paths which could reach into the payload of an unresolved google.protobuf.Any, in the current object,
     * which has only the {@code @type} and {@code @value} fields; see {@linkplain FilterContext#matchOpaque(String...)}.
     *
     * @return prune, anonymize, or null
     */
    FilterType matchUnresolvedAny() {
        if (paths) {
            return context.matchOpaque(UNRESOLVED_ANY_NAMES);
        }
        return null;
    }

    private void writeName(Object name) throws IOException {
        if (name == null) {
            return;
        }
        if (name instanceof SerializableString) {
            generator.writeFieldName((SerializableString) name);
        } else {
            generator.writeFieldName((String) name);
        }
    }

    // ---- objects and arrays ----

    boolean startObject(Object name, int nameSize) throws IOException {
        if (!context.startObject(nameSize)) {
            return false;
        }
        writeName(name);
        generator.writeStartObject();
        return true;
    }

    void endObject() throws IOException {
        context.endObject();
        generator.writeEndObject();
    }

    boolean startArray(Object name, int nameSize) throws IOException {
        if (!context.startArray(nameSize)) {
            return false;
        }
        writeName(name);
        generator.writeStartArray();
        return true;
    }

    void endArray() throws IOException {
        context.endArray();
        generator.writeEndArray();
    }

    // ---- anonymized and pruned values ----

    boolean writeAnonymized(Object name, int nameSize) throws IOException {
        if (!context.scalar(nameSize, anonymizeSize)) {
            return false;
        }
        writeName(name);
        generator.writeRawValue(anonymizeRawJsonValue);
        return true;
    }

    boolean writePruned(Object name, int nameSize) throws IOException {
        if (!context.scalar(nameSize, pruneSize)) {
            return false;
        }
        writeName(name);
        generator.writeRawValue(pruneRawJsonValue);
        return true;
    }

    /**
     * Write an anonymized or pruned value.
     *
     * @param type filter type, not null
     * @return false if writing stopped
     */
    boolean writeFiltered(Object name, int nameSize, FilterType type) throws IOException {
        if (type == FilterType.PRUNE) {
            return writePruned(name, nameSize);
        }
        return writeAnonymized(name, nameSize);
    }

    // ---- strings ----

    boolean writeString(Object name, int nameSize, String value) throws IOException {
        if (value.length() > maxStringLength) {
            int keep = MaxStringLength.getTruncatedLength(value, maxStringLength, truncateMessageLength);
            if (keep != -1) {
                return writeTruncatedString(name, nameSize, value, keep);
            }
        }
        if (sizing && !context.scalar(nameSize, context.getQuotedSize(value))) {
            return false;
        }
        writeName(name);
        generator.writeString(value);
        return true;
    }

    private boolean writeTruncatedString(Object name, int nameSize, String value, int keep) throws IOException {
        int removed = value.length() - keep;
        if (sizing && !context.scalar(nameSize, context.getTruncatedSize(value, keep, removed))) {
            return false;
        }
        writeName(name);
        writeKept(value, keep, removed);
        return true;
    }

    /**
     * Write the first characters of a string, and the truncate message.
     */
    private void writeKept(String value, int keep, long removed) throws IOException {
        char[] message = filter.getTruncateMessageChars();
        char[] buffer = getCharBuffer(keep + message.length + MAX_DIGITS);
        int bufferLength = MaxStringLength.fill(value, keep, message, removed, buffer);
        generator.writeString(buffer, 0, bufferLength);
    }

    /**
     * Write a string which is not text as is, as max string length does not apply to it: 64-bit integers, enum names,
     * timestamps, durations, and NaN and infinity.
     */
    boolean writeUntruncated(Object name, int nameSize, String value) throws IOException {
        if (sizing && !context.scalar(nameSize, context.getQuotedSize(value))) {
            return false;
        }
        writeName(name);
        generator.writeString(value);
        return true;
    }

    /**
     * Write a pre-encoded string which is not text as is, e.g. an enum name.
     */
    boolean writeUntruncated(Object name, int nameSize, SerializableString value) throws IOException {
        if (sizing && !context.scalar(nameSize, context.getQuotedSize(value.getValue()))) {
            return false;
        }
        writeName(name);
        generator.writeString(value);
        return true;
    }

    /**
     * Write bytes as base64. A truncated value only encodes the bytes which are kept.
     */
    boolean writeBase64(Object name, int nameSize, ByteString value) throws IOException {
        // more than an int for more than 1.6 GB
        long base64Length = MaxStringLength.getBase64Length(value.size());
        // base64 is ASCII, so the string never needs escaping, and there are no surrogates
        if (filter.hasMaxStringLength() && base64Length > maxStringLength) {
            long removed = base64Length - maxStringLength;
            if (MaxStringLength.isTruncated(removed, truncateMessageLength)) {
                return writeTruncatedBase64(name, nameSize, value, removed);
            }
        }
        if (!context.scalar(nameSize, base64Length + 2)) {
            return false;
        }
        writeName(name);
        LiteJsonValues.writeBase64(generator, value);
        return true;
    }

    private boolean writeTruncatedBase64(Object name, int nameSize, ByteString value, long removed) throws IOException {
        int keep = maxStringLength;
        if (sizing && !context.scalar(nameSize, getTruncatedBase64Size(keep, removed))) {
            return false;
        }
        writeName(name);

        // each three bytes are encoded as four characters
        int encodeLength = Math.min(value.size(), ((keep + 3) / 4) * 3);
        String encoded = LiteJsonValues.encodeBase64(value.substring(0, encodeLength));
        if (utf8) {
            byte[] message = filter.getTruncateMessageUtf8();
            byte[] buffer = getByteBuffer(keep + message.length + MAX_DIGITS);
            byte[] encodedBytes = encoded.getBytes(StandardCharsets.ISO_8859_1);
            int bufferLength = MaxStringLength.fill(encodedBytes, 0, keep, message, removed, buffer);
            generator.writeUTF8String(buffer, 0, bufferLength);
        } else {
            writeKept(encoded, keep, removed);
        }
        return true;
    }

    private int getTruncatedBase64Size(int keep, long removed) {
        int quotes = 2;
        return keep + quotes + filter.getTruncateMessageSize(utf8) + MaxStringLength.lengthToDigits(removed);
    }

    // ---- numbers, booleans and null ----

    boolean writeNumber(Object name, int nameSize, int value) throws IOException {
        if (sizing && !context.scalar(nameSize, JsonOutputSize.getSize(value))) {
            return false;
        }
        writeName(name);
        generator.writeNumber(value);
        return true;
    }

    boolean writeNumber(Object name, int nameSize, long value) throws IOException {
        if (sizing && !context.scalar(nameSize, JsonOutputSize.getSize(value))) {
            return false;
        }
        writeName(name);
        generator.writeNumber(value);
        return true;
    }

    boolean writeFloat(Object name, int nameSize, float value) throws IOException {
        if (!LiteJsonValues.isFinite(value)) {
            return writeUntruncated(name, nameSize, LiteJsonValues.toString(value));
        }
        if (sizing && !context.scalar(nameSize, Float.toString(value).length())) {
            return false;
        }
        writeName(name);
        generator.writeNumber(value);
        return true;
    }

    boolean writeDouble(Object name, int nameSize, double value) throws IOException {
        if (!LiteJsonValues.isFinite(value)) {
            return writeUntruncated(name, nameSize, LiteJsonValues.toString(value));
        }
        if (sizing && !context.scalar(nameSize, Double.toString(value).length())) {
            return false;
        }
        writeName(name);
        generator.writeNumber(value);
        return true;
    }

    boolean writeBoolean(Object name, int nameSize, boolean value) throws IOException {
        // not in a method of its own: the JIT then compiles the writer worse, which took 70% longer with path filters
        int size = JsonOutputSize.FALSE;
        if (value) {
            size = JsonOutputSize.TRUE;
        }
        if (!context.scalar(nameSize, size)) {
            return false;
        }
        writeName(name);
        generator.writeBoolean(value);
        return true;
    }

    boolean writeNull(Object name, int nameSize) throws IOException {
        if (!context.scalar(nameSize, JsonOutputSize.NULL)) {
            return false;
        }
        writeName(name);
        generator.writeNull();
        return true;
    }

    boolean writeEnum(Object name, int nameSize, LiteEnumNames names, int number) throws IOException {
        SerializableString value = names.getName(number);
        if (value != null) {
            return writeUntruncated(name, nameSize, value);
        }
        return writeNumber(name, nameSize, number);
    }

    /**
     * Write an enum value, or anonymize it.
     */
    boolean writeEnum(Object name, int nameSize, LiteEnumNames names, int number, boolean anonymize)
            throws IOException {
        if (anonymize) {
            return writeAnonymized(name, nameSize);
        }
        return writeEnum(name, nameSize, names, number);
    }

    private char[] getCharBuffer(int length) {
        char[] buffer = charBuffer;
        if (buffer == null || buffer.length < length) {
            buffer = new char[Math.max(length, 64)];
            charBuffer = buffer;
        }
        return buffer;
    }

    private byte[] getByteBuffer(int length) {
        byte[] buffer = byteBuffer;
        if (buffer == null || buffer.length < length) {
            buffer = new byte[Math.max(length, 64)];
            byteBuffer = buffer;
        }
        return buffer;
    }
}
