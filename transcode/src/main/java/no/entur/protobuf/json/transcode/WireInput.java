package no.entur.protobuf.json.transcode;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.UnsafeByteOperations;
import com.google.protobuf.WireFormat;
import java.io.IOException;
import no.entur.protobuf.json.plan.JsonValues;
import no.entur.protobuf.json.plan.MessagePlan.FieldInfo;

/**
 * Reads the binary format of a message, and gives access to the underlying bytes, so that strings, bytes and well-known
 * types can be written without copying them first.
 */
final class WireInput {

    private static final int MAP_KEY_NUMBER = 1;
    private static final int MAP_VALUE_NUMBER = 2;
    private static final int TAG_TYPE_BITS = 3;

    final byte[] bytes;
    private final int offset;
    private final int end;
    private final boolean checkUtf8;
    private final CodedInputStream stream;

    /**
     * @param checkUtf8 whether to check the strings which protobuf checks when it parses a message. This is only needed for
     *                  bytes which protobuf has not parsed or written, i.e. the content of a google.protobuf.Any.
     */
    WireInput(byte[] bytes, int offset, int length, boolean checkUtf8) {
        this.bytes = bytes;
        this.offset = offset;
        this.end = offset + length;
        this.checkUtf8 = checkUtf8;
        this.stream = CodedInputStream.newInstance(bytes, offset, length);
    }

    /**
     * @return index in {@linkplain #bytes} of the next byte to read
     */
    int position() {
        return offset + stream.getTotalBytesRead();
    }

    // ---- tags ----

    /**
     * @return the next tag, or 0 at the end of the input (or of the current limit)
     */
    int readTag() throws IOException {
        return stream.readTag();
    }

    /**
     * @return true if there are no more fields in the message or group
     */
    static boolean isEndOfFields(int tag) {
        return tag == 0 || WireFormat.getTagWireType(tag) == WireFormat.WIRETYPE_END_GROUP;
    }

    /**
     * Check that the fields of a message ended with the end of its bytes, not with the end tag of a group.
     */
    void checkEndOfMessage() throws IOException {
        stream.checkLastTagWas(0);
    }

    /**
     * Check that the fields of a group ended with its own end tag.
     */
    void checkEndOfGroup(FieldInfo field) throws IOException {
        stream.checkLastTagWas(getEndGroupTag(field));
    }

    private static int getEndGroupTag(FieldInfo field) {
        return field.number << TAG_TYPE_BITS | WireFormat.WIRETYPE_END_GROUP;
    }

    static boolean isMapKey(int tag, FieldInfo keyField) {
        return WireFormat.getTagFieldNumber(tag) == MAP_KEY_NUMBER && keyField.accepts(WireFormat.getTagWireType(tag));
    }

    static boolean isMapValue(int tag, FieldInfo valueField) {
        return WireFormat.getTagFieldNumber(tag) == MAP_VALUE_NUMBER
                && valueField.accepts(WireFormat.getTagWireType(tag));
    }

    /**
     * @return true if a repeated field with the given tag has its values packed: a length, then values without tags
     */
    static boolean isPacked(int tag, FieldInfo field) {
        return field.packable && WireFormat.getTagWireType(tag) == WireFormat.WIRETYPE_LENGTH_DELIMITED;
    }

    // ---- lengths and limits ----

    /**
     * @return the length of the bytes which follow, which are all within the input
     */
    int readLength() throws IOException {
        int length = stream.readRawVarint32();
        if (length < 0 || length > end - position()) {
            throw new InvalidProtocolBufferException("Invalid length of a field: " + length);
        }
        return length;
    }

    /**
     * Read the length of a string, and check the string which follows if necessary.
     */
    int readStringLength(FieldInfo field) throws IOException {
        int length = readLength();
        if (isUtf8Required(field) && !isValidUtf8(length)) {
            throw new InvalidProtocolBufferException("Invalid UTF-8 in field " + field.descriptor.getFullName());
        }
        return length;
    }

    private boolean isUtf8Required(FieldInfo field) {
        // the writers replace invalid UTF-8 in the fields which have validateUtf8, as protobuf allows it
        return checkUtf8 && !field.validateUtf8;
    }

    private boolean isValidUtf8(int length) {
        return UnsafeByteOperations.unsafeWrap(bytes, position(), length).isValidUtf8();
    }

    int pushLimit(int length) throws IOException {
        return stream.pushLimit(length);
    }

    void popLimit(int previousLimit) {
        stream.popLimit(previousLimit);
    }

    boolean hasBytesUntilLimit() {
        return stream.getBytesUntilLimit() > 0;
    }

    // ---- values ----

    long readVarint() throws IOException {
        return stream.readRawVarint64();
    }

    int readFixed32() throws IOException {
        return stream.readRawLittleEndian32();
    }

    long readFixed64() throws IOException {
        return stream.readRawLittleEndian64();
    }

    String readMapKey(int tag, FieldInfo keyField) throws IOException {
        return switch (WireFormat.getTagWireType(tag)) {
            case WireFormat.WIRETYPE_VARINT -> JsonValues.varintKey(keyField, readVarint());
            case WireFormat.WIRETYPE_FIXED32 -> JsonValues.fixed32Key(keyField, readFixed32());
            case WireFormat.WIRETYPE_FIXED64 -> JsonValues.fixed64Key(keyField, readFixed64());
            default -> readStringMapKey(keyField);
        };
    }

    private String readStringMapKey(FieldInfo keyField) throws IOException {
        if (isUtf8Required(keyField)) {
            return stream.readStringRequireUtf8();
        }
        return stream.readString();
    }

    // ---- skipping ----

    /**
     * Skip the value of a field whose tag was read.
     */
    void skipField(int tag) throws IOException {
        boolean skipped = stream.skipField(tag);
        if (!skipped) {
            throw new InvalidProtocolBufferException("Unexpected end of a group");
        }
    }

    /**
     * Skip the fields of a group whose start tag was read, and its end tag.
     *
     * @return the length of the fields
     */
    int skipGroup(FieldInfo field) throws IOException {
        int start = position();
        int endOfFields = start;
        for (int tag = readTag(); !isEndOfFields(tag); tag = readTag()) {
            skipField(tag);
            endOfFields = position();
        }
        checkEndOfGroup(field);
        return endOfFields - start;
    }

    /**
     * Skip a single value which is not a message or group. Its tag, if any, was read.
     */
    void skipScalar(FieldInfo field) throws IOException {
        switch (field.wireType) {
            case WireFormat.WIRETYPE_LENGTH_DELIMITED -> skipBytes(readLength());
            case WireFormat.WIRETYPE_FIXED32 -> readFixed32();
            case WireFormat.WIRETYPE_FIXED64 -> readFixed64();
            default -> readVarint();
        }
    }

    void skipBytes(int length) throws IOException {
        stream.skipRawBytes(length);
    }

    void skipToLimit() throws IOException {
        stream.skipRawBytes(stream.getBytesUntilLimit());
    }
}
