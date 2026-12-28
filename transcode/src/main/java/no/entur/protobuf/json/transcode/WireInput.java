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
    private final CodedInputStream stream;

    WireInput(byte[] bytes, int offset, int length) throws IOException {
        this.bytes = bytes;
        this.offset = offset;
        this.stream = CodedInputStream.newInstance(bytes, offset, length);
        // so that there always is a limit, see readLength
        stream.pushLimit(length);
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
     * @return the length of the bytes which follow, which are all within the current message
     */
    int readLength() throws IOException {
        int length = stream.readRawVarint32();
        if (length < 0 || length > stream.getBytesUntilLimit()) {
            throw new InvalidProtocolBufferException("Invalid length of a field: " + length);
        }
        return length;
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
            default -> stream.readString();
        };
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

    /**
     * Skip a string, and check it if protobuf does so when it parses a message.
     */
    void skipString(FieldInfo field) throws IOException {
        int length = readLength();
        // the writers replace invalid UTF-8 in the fields which have validateUtf8, as protobuf allows it
        if (!field.validateUtf8 && !isValidUtf8(length)) {
            throw new InvalidProtocolBufferException("Invalid UTF-8 in field " + field.descriptor.getFullName());
        }
        skipBytes(length);
    }

    private boolean isValidUtf8(int length) {
        return UnsafeByteOperations.unsafeWrap(bytes, position(), length).isValidUtf8();
    }

    void skipBytes(int length) throws IOException {
        stream.skipRawBytes(length);
    }

    void skipToLimit() throws IOException {
        stream.skipRawBytes(stream.getBytesUntilLimit());
    }
}
