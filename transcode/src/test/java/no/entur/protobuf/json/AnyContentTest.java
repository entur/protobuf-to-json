package no.entur.protobuf.json;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.Truth.assertWithMessage;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.google.protobuf.Any;
import com.google.protobuf.ByteString;
import com.google.protobuf.CodedInputStream;
import com.google.protobuf.CodedOutputStream;
import com.google.protobuf.Descriptors.Descriptor;
import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.Message;
import com.google.protobuf.MessageOrBuilder;
import com.google.protobuf.WireFormat;
import com.google.protobuf.util.JsonFormat;
import com.google.protobuf_test_messages.proto2.TestMessagesProto2.TestAllTypesProto2;
import com.google.protobuf_test_messages.proto3.TestMessagesProto3.TestAllTypesProto3;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import no.entur.protobuf.json.test.RandomMessages;
import no.entur.protobuf.json.test.delimited.DelimitedMessages.DelimitedMessage;
import no.entur.protobuf.json.transcode.TranscodingProtobufJsonWriter;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JsonGenerator;

/**
 * Tests the content of google.protobuf.Any values, which protobuf has not parsed: it can have fields as other implementations
 * than protobuf's own write them, and it can be damaged. The accessor writer writes these values with the transcoding writer.
 */
public class AnyContentTest {

    private static final JsonFormat.TypeRegistry TYPE_REGISTRY = JsonFormat.TypeRegistry.newBuilder()
            .add(TestAllTypesProto2.getDescriptor())
            .add(TestAllTypesProto3.getDescriptor())
            .add(DelimitedMessage.getDescriptor())
            .build();

    private static final int DAMAGED_MESSAGES = 20_000;

    private final ProtobufJsonWriter<MessageOrBuilder, JsonGenerator> plain =
            newBuilder().build();
    private final ProtobufJsonWriter<MessageOrBuilder, JsonGenerator> filtering =
            newBuilder().withMaxSize(Integer.MAX_VALUE).build();
    private final List<ProtobufJsonWriter<MessageOrBuilder, JsonGenerator>> writers = List.of(plain, filtering);

    private static TranscodingProtobufJsonWriter.Builder newBuilder() {
        return TranscodingProtobufJsonWriter.newBuilder().withTypeRegistry(TYPE_REGISTRY);
    }

    private interface Content {
        void write(CodedOutputStream output) throws IOException;
    }

    private static ByteString bytes(Content content) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CodedOutputStream output = CodedOutputStream.newInstance(bytes);
        content.write(output);
        output.flush();
        return ByteString.copyFrom(bytes.toByteArray());
    }

    private static Any any(Descriptor type, ByteString content) {
        return Any.newBuilder()
                .setTypeUrl("type.googleapis.com/" + type.getFullName())
                .setValue(content)
                .build();
    }

    private static Any proto3(Content content) throws IOException {
        return any(TestAllTypesProto3.getDescriptor(), bytes(content));
    }

    private static Any proto2(Content content) throws IOException {
        return any(TestAllTypesProto2.getDescriptor(), bytes(content));
    }

    private static int number(String name) {
        return TestAllTypesProto3.getDescriptor().findFieldByName(name).getNumber();
    }

    private static String printJsonFormat(Any any) throws InvalidProtocolBufferException {
        return JsonFormat.printer()
                .usingTypeRegistry(TYPE_REGISTRY)
                .omittingInsignificantWhitespace()
                .print(any);
    }

    private void assertSameAsJsonFormat(Any any) throws Exception {
        String expected = printJsonFormat(any);
        for (ProtobufJsonWriter<MessageOrBuilder, JsonGenerator> writer : writers) {
            assertThat(TestSupport.writeBytes(writer, any)).isEqualTo(expected);
            assertThat(TestSupport.writeChars(writer, any)).isEqualTo(expected);
        }
    }

    private void assertInvalid(Any any) {
        assertThrows(InvalidProtocolBufferException.class, () -> printJsonFormat(any));
        for (ProtobufJsonWriter<MessageOrBuilder, JsonGenerator> writer : writers) {
            TestSupport.assertInvalidProtocolBuffer(() -> TestSupport.writeBytes(writer, any));
            TestSupport.assertInvalidProtocolBuffer(() -> TestSupport.writeChars(writer, any));
        }
    }

    // ---- damaged content ----

    @Test
    public void lengthPastTheEnd() throws Exception {
        for (String name : List.of(
                "optional_string", "optional_bytes", "optional_nested_message", "packed_int32", "map_string_string")) {
            for (int length : new int[] {5, Integer.MAX_VALUE, -1}) {
                assertInvalid(proto3(output -> {
                    output.writeTag(number(name), WireFormat.WIRETYPE_LENGTH_DELIMITED);
                    output.writeUInt32NoTag(length);
                    output.writeRawBytes(new byte[] {8, 1, 8, 1});
                }));
            }
        }
    }

    @Test
    public void lengthPastTheEndOfTheParent() throws Exception {
        // the string would end within the bytes of the Any, but after the nested message
        ByteString nested = bytes(output -> {
            output.writeTag(2, WireFormat.WIRETYPE_LENGTH_DELIMITED);
            output.writeUInt32NoTag(5);
        });
        assertInvalid(proto3(output -> {
            output.writeBytes(number("optional_nested_message"), nested);
            output.writeString(number("optional_string_piece"), "a longer string");
        }));
    }

    @Test
    public void endOfAGroupWhichWasNotStarted() throws Exception {
        Content endGroup = output -> output.writeTag(1, WireFormat.WIRETYPE_END_GROUP);
        assertInvalid(proto3(output -> {
            endGroup.write(output);
            output.writeString(number("optional_string"), "not left out silently");
        }));
        assertInvalid(proto3(output -> output.writeBytes(number("optional_nested_message"), bytes(endGroup))));
        assertInvalid(proto3(output -> output.writeBytes(number("map_string_string"), bytes(endGroup))));
    }

    @Test
    public void groupWithoutItsEnd() throws Exception {
        int data = TestAllTypesProto2.getDescriptor().findFieldByName("data").getNumber();
        assertInvalid(proto2(output -> output.writeTag(data, WireFormat.WIRETYPE_START_GROUP)));
        assertInvalid(proto2(output -> {
            output.writeTag(data, WireFormat.WIRETYPE_START_GROUP);
            output.writeTag(data + 1, WireFormat.WIRETYPE_END_GROUP);
        }));

        Descriptor delimited = DelimitedMessage.getDescriptor();
        int timestamp = delimited.findFieldByName("timestamp").getNumber();
        assertInvalid(any(delimited, bytes(output -> output.writeTag(timestamp, WireFormat.WIRETYPE_START_GROUP))));
        assertInvalid(any(delimited, bytes(output -> {
            output.writeTag(timestamp, WireFormat.WIRETYPE_START_GROUP);
            output.writeTag(timestamp + 1, WireFormat.WIRETYPE_END_GROUP);
        })));
    }

    @Test
    public void invalidUtf8() throws Exception {
        byte[] invalid = {'a', (byte) 0xff, 'b'};
        Content key = output -> output.writeByteArray(1, invalid);
        Content value = output -> output.writeByteArray(2, invalid);

        assertInvalid(proto3(output -> output.writeByteArray(number("optional_string"), invalid)));
        assertInvalid(proto3(output -> output.writeBytes(number("map_string_string"), bytes(key))));
        assertInvalid(proto3(output -> output.writeBytes(number("map_string_string"), bytes(value))));
        // proto2 strings are not checked
        assertSameAsJsonFormat(proto2(output -> output.writeByteArray(14, invalid)));
    }

    @Test
    public void damagedContentFailsWithTheDocumentedException() throws Exception {
        List<Message> prototypes = List.of(
                TestAllTypesProto2.getDefaultInstance(),
                TestAllTypesProto3.getDefaultInstance(),
                DelimitedMessage.getDefaultInstance());
        int failures = 0;
        for (int seed = 0; seed < DAMAGED_MESSAGES; seed++) {
            Message prototype = prototypes.get(seed % prototypes.size());
            Message message = new RandomMessages(seed / 10).fill(prototype.newBuilderForType());
            byte[] content = message.toByteArray();
            Random random = new Random(seed);
            if (content.length == 0) {
                continue;
            }
            content[random.nextInt(content.length)] = (byte) random.nextInt(256);

            Any any = any(message.getDescriptorForType(), ByteString.copyFrom(content));
            for (ProtobufJsonWriter<MessageOrBuilder, JsonGenerator> writer : writers) {
                if (!isWritten(writer, any, "seed " + seed)) {
                    failures++;
                }
            }
        }
        assertThat(failures).isGreaterThan(DAMAGED_MESSAGES / 10);
    }

    private static boolean isWritten(
            ProtobufJsonWriter<MessageOrBuilder, JsonGenerator> writer, Any any, String description) {
        try {
            writer.writeAsString(any);
            return true;
        } catch (UncheckedIOException e) {
            assertThat(e).hasCauseThat().isInstanceOf(InvalidProtocolBufferException.class);
            return false;
        } catch (RuntimeException e) {
            throw new AssertionError(description, e);
        }
    }

    @Test
    public void damagedContentIsNotWritten() throws Exception {
        // the bytes field ends after its message, within the string, which is anonymized
        ByteString message = bytes(output -> {
            output.writeTag(number("optional_bytes"), WireFormat.WIRETYPE_LENGTH_DELIMITED);
            output.writeUInt32NoTag(9);
        });
        Any bytesField = proto3(output -> {
            output.writeBytes(number("recursive_message"), message);
            output.writeString(number("repeated_string"), "hidden");
        });
        Any unknownField = proto3(output -> {
            output.writeString(number("repeated_string"), "hidden");
            output.writeTag(9999, WireFormat.WIRETYPE_LENGTH_DELIMITED);
            output.writeUInt32NoTag(5);
        });
        for (Any any : List.of(bytesField, unknownField)) {
            assertInvalid(any);
            for (ProtobufJsonWriter<MessageOrBuilder, JsonGenerator> writer : writers) {
                StringWriter output = new StringWriter();
                try (JsonGenerator generator = TestSupport.MAPPER.createGenerator(output)) {
                    TestSupport.assertInvalidProtocolBuffer(() -> writer.write(any, generator));
                }
                assertThat(output.toString()).isEmpty();
            }
        }
    }

    @Test
    public void deeplyNestedMessages() throws Exception {
        // protobuf allows about 100 levels, depending on its version
        assertSameAsJsonFormat(nestedMessages(95));
        assertInvalid(nestedMessages(105));
        assertInvalid(nestedMessages(10_000));
    }

    private static Any nestedMessages(int depth) throws IOException {
        ByteString content = ByteString.EMPTY;
        for (int i = 0; i < depth; i++) {
            ByteString message = content;
            content = bytes(output -> output.writeBytes(number("recursive_message"), message));
        }
        return any(TestAllTypesProto3.getDescriptor(), content);
    }

    // ---- fields in another order than protobuf writes them in ----

    @Test
    public void mapEntryWithTheValueBeforeTheKey() throws Exception {
        Any any = mapEntries("map_string_string", output -> {
            output.writeString(2, "secret");
            output.writeString(1, "password");
        });
        assertSameAsJsonFormat(any);
        assertThat(newBuilder()
                        .withAnonymizePaths("$.mapStringString.password")
                        .build()
                        .writeAsString(any))
                .endsWith("\"mapStringString\":{\"password\":\"*\"}}");
    }

    @Test
    public void fieldsOutOfOrder() throws Exception {
        // e.g. Go writes the fields of a oneof last
        assertSameAsJsonFormat(proto3(output -> {
            output.writeInt32(number("fieldname1"), 1);
            output.writeString(number("oneof_string"), "a");
        }));
        // protobuf keeps the last value, merges messages, and joins repeated fields
        assertSameAsJsonFormat(proto3(output -> {
            output.writeString(number("optional_string"), "first");
            output.writeString(number("optional_string"), "last");
        }));
        assertSameAsJsonFormat(proto3(output -> {
            output.writeMessage(
                    number("recursive_message"),
                    TestAllTypesProto3.newBuilder().setOptionalInt32(1).build());
            output.writeMessage(
                    number("recursive_message"),
                    TestAllTypesProto3.newBuilder().setOptionalInt64(2).build());
        }));
        assertSameAsJsonFormat(proto3(output -> {
            output.writeString(number("repeated_string"), "a");
            output.writeInt32(9999, 1);
            output.writeString(number("repeated_string"), "b");
            output.writeInt32(number("optional_int32"), 1);
            output.writeString(number("repeated_string"), "c");
        }));
        // the last field of a oneof
        assertSameAsJsonFormat(proto3(output -> {
            output.writeUInt32(number("oneof_uint32"), 1);
            output.writeString(number("oneof_string"), "a");
        }));
        // an unknown value of a closed enum
        assertSameAsJsonFormat(proto2(output -> {
            output.writeEnum(21, 99);
            output.writeInt32(1, 1);
        }));
    }

    @Test
    public void shuffledFields() throws Exception {
        var comparison = TestSupport.comparison(plain);
        var filteringComparison = TestSupport.comparison(filtering);
        for (int seed = 0; seed < 500; seed++) {
            Message message = new RandomMessages(seed).fill(TestAllTypesProto3.newBuilder());
            ByteString content = shuffle(message.toByteString(), message.getDescriptorForType(), new Random(seed));

            Any any = any(message.getDescriptorForType(), content);
            TestSupport.assertSameAsJsonFormat(comparison, any, "seed " + seed);
            TestSupport.assertSameAsJsonFormat(filteringComparison, any, "seed " + seed);
        }
    }

    /**
     * Shuffle the fields of a message and of the messages and map entries in it.
     */
    private static ByteString shuffle(ByteString message, Descriptor type, Random random) throws IOException {
        List<ByteString> fields = new ArrayList<>();
        CodedInputStream input = message.newCodedInput();
        for (int tag = input.readTag(); tag != 0; tag = input.readTag()) {
            FieldDescriptor field = type.findFieldByNumber(WireFormat.getTagFieldNumber(tag));
            int fieldTag = tag;
            if (field.getJavaType() == FieldDescriptor.JavaType.MESSAGE) {
                ByteString value = shuffle(input.readBytes(), field.getMessageType(), random);
                fields.add(bytes(output -> output.writeBytes(field.getNumber(), value)));
            } else {
                fields.add(bytes(output -> input.skipField(fieldTag, output)));
            }
        }
        Collections.shuffle(fields, random);
        return ByteString.copyFrom(fields);
    }

    // ---- map entries which protobuf reads, but does not write itself ----

    private static Any mapEntries(String field, Content... entries) throws IOException {
        return proto3(output -> {
            for (Content entry : entries) {
                output.writeBytes(number(field), bytes(entry));
            }
        });
    }

    @Test
    public void mapEntryWithoutKeyOrValue() throws Exception {
        Content nothing = output -> {};
        for (String field : List.of(
                "map_string_string",
                "map_string_bytes",
                "map_int32_int32",
                "map_int64_int64",
                "map_int32_double",
                "map_bool_bool",
                "map_string_nested_message",
                "map_string_nested_enum")) {
            assertSameAsJsonFormat(mapEntries(field, nothing));
        }
        assertSameAsJsonFormat(mapEntries("map_string_string", output -> output.writeString(1, "key")));
        assertSameAsJsonFormat(mapEntries("map_string_string", output -> output.writeString(2, "value")));
    }

    @Test
    public void mapEntryWithoutValueIsFiltered() throws Exception {
        Any any = mapEntries("map_string_string", output -> output.writeString(1, "key"));
        String start = "{\"@type\":\"type.googleapis.com/protobuf_test_messages.proto3.TestAllTypesProto3\",";

        assertThat(newBuilder().withAnonymizeKeys("key").build().writeAsString(any))
                .isEqualTo(start + "\"mapStringString\":{\"key\":\"*\"}}");
        assertThat(newBuilder().withPruneKeys("key").build().writeAsString(any))
                .isEqualTo(start + "\"mapStringString\":{\"key\":\"[removed]\"}}");
        assertThat(newBuilder().withPruneKeys("mapStringString").build().writeAsString(any))
                .isEqualTo(start + "\"mapStringString\":\"[removed]\"}");
    }

    @Test
    public void mapEntryWithUnknownFields() throws Exception {
        assertSameAsJsonFormat(mapEntries("map_string_string", output -> {
            output.writeInt32(3, 1);
            output.writeString(1, "key");
            output.writeString(4, "unknown");
            output.writeString(2, "value");
            output.writeInt32(5, 1);
        }));
        // the number of the key and the value, but another type
        assertSameAsJsonFormat(mapEntries("map_string_string", output -> {
            output.writeInt32(1, 1);
            output.writeInt32(2, 1);
        }));
    }

    @Test
    public void mapEntriesWithTheSameKey() throws Exception {
        Any any = mapEntries(
                "map_string_string",
                entry("a", "1"),
                entry("b", "2"),
                entry("a", "3"),
                output -> output.writeString(1, "b"));

        // unlike protobuf, which keeps the last
        for (ProtobufJsonWriter<MessageOrBuilder, JsonGenerator> writer : writers) {
            assertWithMessage(writer.getClass().getSimpleName())
                    .that(TestSupport.writeBytes(writer, any))
                    .endsWith("\"mapStringString\":{\"a\":\"1\",\"b\":\"2\"}}");
        }
    }

    private static Content entry(String key, String value) {
        return output -> {
            output.writeString(1, key);
            output.writeString(2, value);
        };
    }
}
