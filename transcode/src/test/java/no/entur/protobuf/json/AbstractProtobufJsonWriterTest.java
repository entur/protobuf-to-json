package no.entur.protobuf.json;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.google.protobuf.Any;
import com.google.protobuf.ByteString;
import com.google.protobuf.CodedOutputStream;
import com.google.protobuf.Descriptors.Descriptor;
import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.Duration;
import com.google.protobuf.DynamicMessage;
import com.google.protobuf.Empty;
import com.google.protobuf.FieldMask;
import com.google.protobuf.Int64Value;
import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.ListValue;
import com.google.protobuf.MessageOrBuilder;
import com.google.protobuf.Struct;
import com.google.protobuf.Timestamp;
import com.google.protobuf.Value;
import com.google.protobuf.WireFormat;
import com.google.protobuf_test_messages.proto2.TestMessagesProto2.TestAllTypesProto2;
import com.google.protobuf_test_messages.proto3.TestMessagesProto3.TestAllTypesProto3;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonGenerator;

/**
 * Tests for a writer of full protobuf messages, which must write the same as JsonFormat.
 */
public abstract class AbstractProtobufJsonWriterTest {

    protected abstract ProtobufJsonWriter<MessageOrBuilder, JsonGenerator> writer();

    protected static int number(String name) {
        return TestAllTypesProto2.getDescriptor().findFieldByName(name).getNumber();
    }

    protected void assertSameAsJsonFormat(MessageOrBuilder message) {
        TestSupport.assertSameAsJsonFormat(
                TestSupport.comparison(writer()), message, getClass().getSimpleName());
    }

    protected String write(MessageOrBuilder message) throws Exception {
        String bytes = TestSupport.writeBytes(writer(), message);
        String chars = TestSupport.writeChars(writer(), message);
        assertThat(chars).isEqualTo(bytes);
        return bytes;
    }

    @Test
    public void skipsUnknownFields() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CodedOutputStream output = CodedOutputStream.newInstance(bytes);
        output.writeInt32(number("optional_int32"), 1);
        output.writeUInt64(9999, 1);
        output.writeString(9998, "unknown");
        output.writeTag(9997, WireFormat.WIRETYPE_START_GROUP);
        output.writeInt32(1, 1);
        output.writeTag(9997, WireFormat.WIRETYPE_END_GROUP);
        output.writeFixed32(9996, 1);
        output.writeFixed64(9995, 1);
        output.flush();

        TestAllTypesProto2 message = TestAllTypesProto2.parseFrom(bytes.toByteArray());
        assertThat(message.getUnknownFields().asMap()).hasSize(5);

        assertSameAsJsonFormat(message);
        assertThat(write(message)).isEqualTo("{\"optionalInt32\":1}");
    }

    @Test
    public void skipsUnknownClosedEnumValues() throws Exception {
        // protobuf keeps unknown values of closed (proto2) enums as unknown fields,
        // they are then serialized after the known fields - possibly with a higher field number than the last known
        // field

        assertSkipsUnknownClosedEnumValues(List.of(77, 77, 78), List.of(88, 88), List.of(99));
        // between known values
        assertSkipsUnknownClosedEnumValues(List.of(1, 77, 2), List.of(1, 88), List.of(99, 1));
    }

    private void assertSkipsUnknownClosedEnumValues(
            List<Integer> repeated, List<Integer> packed, List<Integer> mapValues) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CodedOutputStream output = CodedOutputStream.newInstance(bytes);
        output.writeInt32(number("optional_int32"), 1);
        output.writeEnum(number("optional_nested_enum"), 99);
        for (int value : repeated) {
            output.writeEnum(number("repeated_nested_enum"), value);
        }
        writePackedEnum(output, number("packed_nested_enum"), packed);
        for (int value : mapValues) {
            output.writeBytes(number("map_string_nested_enum"), enumMapEntry("key" + value, value));
        }
        output.flush();

        TestAllTypesProto2 message = TestAllTypesProto2.parseFrom(bytes.toByteArray());
        assertThat(message.getUnknownFields().asMap()).isNotEmpty();

        assertSameAsJsonFormat(message);
    }

    private static void writePackedEnum(CodedOutputStream output, int number, List<Integer> values) throws IOException {
        int size = 0;
        for (int value : values) {
            size += CodedOutputStream.computeEnumSizeNoTag(value);
        }
        output.writeTag(number, WireFormat.WIRETYPE_LENGTH_DELIMITED);
        output.writeUInt32NoTag(size);
        for (int value : values) {
            output.writeEnumNoTag(value);
        }
    }

    private static ByteString enumMapEntry(String key, int value) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CodedOutputStream entry = CodedOutputStream.newInstance(bytes);
        entry.writeString(1, key);
        entry.writeEnum(2, value);
        entry.flush();
        return ByteString.copyFrom(bytes.toByteArray());
    }

    @Test
    public void wellKnownTypesAsRoot() throws Exception {
        assertSameAsJsonFormat(Timestamp.newBuilder()
                .setSeconds(1700000000)
                .setNanos(123000000)
                .build());
        assertSameAsJsonFormat(
                Duration.newBuilder().setSeconds(-3).setNanos(-500).build());
        assertSameAsJsonFormat(FieldMask.newBuilder().addPaths("foo_bar.baz").build());
        assertSameAsJsonFormat(Int64Value.of(Long.MIN_VALUE));
        assertSameAsJsonFormat(Struct.newBuilder()
                .putFields("a", Value.newBuilder().setStringValue("b").build())
                .build());
        ListValue listValue = ListValue.newBuilder()
                .addValues(Value.newBuilder().setBoolValue(true))
                .build();
        assertSameAsJsonFormat(Value.newBuilder().setListValue(listValue).build());
        assertSameAsJsonFormat(Any.pack(TestAllTypesProto3.newBuilder()
                .setOptionalString("x")
                .setOptionalTimestamp(Timestamp.getDefaultInstance())
                .build()));
        assertSameAsJsonFormat(Any.pack(Duration.newBuilder().setSeconds(1).build()));
        assertSameAsJsonFormat(Empty.getDefaultInstance());
        assertSameAsJsonFormat(TestAllTypesProto3.getDefaultInstance());
    }

    @Test
    public void writeAsString() throws Exception {
        TestAllTypesProto3 message = TestAllTypesProto3.newBuilder()
                .setOptionalString("x\u00e6")
                .setOptionalInt64(1)
                .build();
        assertThat(writer().writeAsString(message))
                .isEqualTo("{\"optionalInt64\":\"1\",\"optionalString\":\"x\u00e6\"}");
    }

    @Test
    public void builder() throws Exception {
        assertSameAsJsonFormat(
                TestAllTypesProto3.newBuilder().setOptionalString("x").putMapStringString("a", "b"));
    }

    @Test
    public void invalidUtf8() throws Exception {
        // proto2 strings are not validated
        TestAllTypesProto2 message = TestAllTypesProto2.newBuilder()
                .setOptionalStringBytes(ByteString.copyFrom(new byte[] {'a', (byte) 0xff, 'b'}))
                .build();

        assertSameAsJsonFormat(message);
    }

    @Test
    public void unresolvableAnyFails() {
        TestAllTypesProto3 message = TestAllTypesProto3.newBuilder()
                .setOptionalAny(Any.pack(TestAllTypesProto2.getDefaultInstance()))
                .build();

        InvalidProtocolBufferException e =
                TestSupport.assertInvalidProtocolBuffer(() -> TestSupport.writeBytes(writer(), message));
        assertThat(e).hasMessageThat().contains("Cannot find type for url");
        e = TestSupport.assertInvalidProtocolBuffer(() -> writer().writeAsString(message));
        assertThat(e).hasMessageThat().contains("Cannot find type for url");
    }

    @Test
    public void generatorFailuresAreNotWrapped() {
        // Jackson 3 generators report I/O failures with unchecked exceptions of their own
        OutputStream failing = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("failing");
            }
        };
        // larger than the buffer of the generator
        TestAllTypesProto3 message = TestAllTypesProto3.newBuilder()
                .setOptionalString("x".repeat(100_000))
                .build();
        JsonGenerator generator = TestSupport.MAPPER.createGenerator(failing);

        JacksonException e = assertThrows(JacksonException.class, () -> writer().write(message, generator));
        assertThat(e).hasCauseThat().hasMessageThat().isEqualTo("failing");
    }

    @Test
    public void typeUrlLikeJsonFormat() throws Exception {
        // JsonFormat ignores trailing slashes
        Any any = Any.pack(TestAllTypesProto3.newBuilder().setOptionalInt32(1).build());
        assertSameAsJsonFormat(TestAllTypesProto3.newBuilder()
                .setOptionalAny(any.toBuilder().setTypeUrl(any.getTypeUrl() + "/"))
                .build());
        Any duration = Any.pack(Duration.newBuilder().setSeconds(1).build());
        assertSameAsJsonFormat(
                duration.toBuilder().setTypeUrl("/google.protobuf.Duration//").build());

        for (String invalid : List.of("invalid", "type.googleapis.com/", "/", "")) {
            Any value = Any.newBuilder()
                    .setTypeUrl(invalid)
                    .setValue(ByteString.copyFrom(new byte[] {1}))
                    .build();
            InvalidProtocolBufferException e =
                    TestSupport.assertInvalidProtocolBuffer(() -> TestSupport.writeBytes(writer(), value));
            assertThat(e).hasMessageThat().isEqualTo("Invalid type url found: " + invalid);
        }
    }

    @Test
    public void writesOutOfRangeTimestampAsObject() throws Exception {
        // JsonFormat fails
        TestAllTypesProto3 message = TestAllTypesProto3.newBuilder()
                .setOptionalTimestamp(
                        Timestamp.newBuilder().setSeconds(Long.MAX_VALUE).setNanos(1))
                .build();

        assertThat(write(message))
                .isEqualTo("{\"optionalTimestamp\":{\"seconds\":\"9223372036854775807\",\"nanos\":1}}");
    }

    @Test
    public void writesNaNValueAsString() throws Exception {
        // JsonFormat fails
        TestAllTypesProto3 message = TestAllTypesProto3.newBuilder()
                .setOptionalValue(Value.newBuilder().setNumberValue(Double.NaN))
                .build();

        assertThat(write(message)).isEqualTo("{\"optionalValue\":\"NaN\"}");
    }

    @Test
    public void skipsDuplicateMapKeys() throws Exception {
        // a DynamicMessage can have map entries with the same key, generated messages cannot
        Descriptor descriptor = TestAllTypesProto3.getDescriptor();
        FieldDescriptor map = descriptor.findFieldByName("map_string_string");
        DynamicMessage message = DynamicMessage.newBuilder(descriptor)
                .addRepeatedField(map, entry(map, "a", "1"))
                .addRepeatedField(map, entry(map, "b", "2"))
                .addRepeatedField(map, entry(map, "a", "3"))
                .build();

        assertThat(write(message)).isEqualTo("{\"mapStringString\":{\"a\":\"1\",\"b\":\"2\"}}");
    }

    private static DynamicMessage entry(FieldDescriptor map, String key, String value) {
        Descriptor type = map.getMessageType();
        return DynamicMessage.newBuilder(type)
                .setField(type.findFieldByName("key"), key)
                .setField(type.findFieldByName("value"), value)
                .build();
    }
}
