package no.entur.protobuf.json.stream;

import com.google.protobuf.ByteString;
import com.google.protobuf.MessageLite;

import java.nio.ByteBuffer;

/**
 * Ignores everything; for checking that the generated class works.
 */

final class NoopSink implements CodedOutputStreamSink {

    @Override
    public void writeTag(int fieldNumber, int wireType) {
    }

    @Override
    public void writeInt32(int fieldNumber, int value) {
    }

    @Override
    public void writeUInt32(int fieldNumber, int value) {
    }

    @Override
    public void writeFixed32(int fieldNumber, int value) {
    }

    @Override
    public void writeUInt64(int fieldNumber, long value) {
    }

    @Override
    public void writeFixed64(int fieldNumber, long value) {
    }

    @Override
    public void writeBool(int fieldNumber, boolean value) {
    }

    @Override
    public void writeString(int fieldNumber, String value) {
    }

    @Override
    public void writeBytes(int fieldNumber, ByteString value) {
    }

    @Override
    public void writeByteArray(int fieldNumber, byte[] value) {
    }

    @Override
    public void writeByteArray(int fieldNumber, byte[] value, int offset, int length) {
    }

    @Override
    public void writeByteBuffer(int fieldNumber, ByteBuffer value) {
    }

    @Override
    public void writeRawBytes(ByteBuffer value) {
    }

    @Override
    public void writeMessage(int fieldNumber, MessageLite value) {
    }

    @Override
    public void writeMessageSetExtension(int fieldNumber, MessageLite value) {
    }

    @Override
    public void writeRawMessageSetExtension(int fieldNumber, ByteString value) {
    }

    @Override
    public void writeInt32NoTag(int value) {
    }

    @Override
    public void writeUInt32NoTag(int value) {
    }

    @Override
    public void writeFixed32NoTag(int value) {
    }

    @Override
    public void writeUInt64NoTag(long value) {
    }

    @Override
    public void writeFixed64NoTag(long value) {
    }

    @Override
    public void writeStringNoTag(String value) {
    }

    @Override
    public void writeBytesNoTag(ByteString value) {
    }

    @Override
    public void writeMessageNoTag(MessageLite value) {
    }

    @Override
    public void writeByteArrayNoTag(byte[] value, int offset, int length) {
    }

    @Override
    public void write(byte value) {
    }

    @Override
    public void write(byte[] value, int offset, int length) {
    }

    @Override
    public void writeLazy(byte[] value, int offset, int length) {
    }

    @Override
    public void write(ByteBuffer value) {
    }

    @Override
    public void writeLazy(ByteBuffer value) {
    }

    @Override
    public void flush() {
    }

    @Override
    public int spaceLeft() {
        return Integer.MAX_VALUE;
    }

    @Override
    public int getTotalBytesWritten() {
        return 0;
    }
}
