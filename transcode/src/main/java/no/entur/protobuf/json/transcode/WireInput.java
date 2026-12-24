package no.entur.protobuf.json.transcode;

import com.google.protobuf.CodedInputStream;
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

    final byte[] bytes;
    private final int offset;
    private final CodedInputStream stream;

    WireInput(byte[] bytes, int offset, int length) {
        this.bytes = bytes;
        this.offset = offset;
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

    int readLength() throws IOException {
        return stream.readRawVarint32();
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
        stream.skipField(tag);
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
