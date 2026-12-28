package no.entur.protobuf.json.transcode;

import com.google.protobuf.Any;
import com.google.protobuf.BoolValue;
import com.google.protobuf.BytesValue;
import com.google.protobuf.DoubleValue;
import com.google.protobuf.Duration;
import com.google.protobuf.FieldMask;
import com.google.protobuf.FloatValue;
import com.google.protobuf.Int32Value;
import com.google.protobuf.Int64Value;
import com.google.protobuf.ListValue;
import com.google.protobuf.Message;
import com.google.protobuf.MessageOrBuilder;
import com.google.protobuf.StringValue;
import com.google.protobuf.Struct;
import com.google.protobuf.Timestamp;
import com.google.protobuf.UInt32Value;
import com.google.protobuf.UInt64Value;
import com.google.protobuf.Value;
import com.google.protobuf.WireFormat;
import com.google.protobuf.util.FieldMaskUtil;
import com.google.protobuf.util.JsonFormat;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;
import no.entur.protobuf.json.AbstractProtobufJsonWriterBuilder;
import no.entur.protobuf.json.ProtobufJsonWriter;
import no.entur.protobuf.json.UnresolvedAny;
import no.entur.protobuf.json.filter.JsonFilter;
import no.entur.protobuf.json.filter.JsonTimes;
import no.entur.protobuf.json.plan.JsonValues;
import no.entur.protobuf.json.plan.MessagePlan;
import no.entur.protobuf.json.plan.MessagePlan.FieldInfo;
import no.entur.protobuf.json.plan.MessagePlan.Plans;
import no.entur.protobuf.json.plan.ProtobufJsonWriterSupport;
import no.entur.protobuf.json.plan.WellKnownType;
import no.entur.protobuf.json.transcode.MessageFields.RepeatedFieldState;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.SerializableString;

/**
 * {@linkplain ProtobufJsonWriter} which transcodes from the protobuf binary format: the message is serialized by its
 * (generated, reflection-free) code, then the bytes are read field by field and written as JSON.
 * <br><br>
 * Strings are written directly as UTF-8, without decoding (if the generator writes bytes). Unknown fields
 * (and extensions) are skipped, like JsonFormat does.
 * <br><br>
 * To never write duplicate JSON keys, fields must appear in increasing field number order, like protobuf
 * serializes them. A field which appears again after a higher field number (e.g. in the unknown fields)
 * is skipped.
 * <br><br>
 * Differences from JsonFormat:
 * <ul>
 *     <li>extensions are not written</li>
 *     <li>out of range timestamps and durations are written as objects rather than failing</li>
 *     <li>NaN and infinity values of google.protobuf.Value are written as strings rather than failing</li>
 * </ul>
 * Like JsonFormat, an unregistered google.protobuf.Any fails the write, unless {@link UnresolvedAny#VALUE} is set on the builder.
 * <br><br>
 * Use the {@linkplain #newBuilder() builder} for filtering (anonymize and prune paths, max string length and max size);
 * see {@linkplain FilteringTranscodingProtobufJsonWriter}.
 */
public class TranscodingProtobufJsonWriter implements ProtobufJsonWriter<MessageOrBuilder, JsonGenerator> {

    public static Builder newBuilder() {
        return new Builder();
    }

    public static class Builder extends AbstractProtobufJsonWriterBuilder<Builder> {

        private JsonFormat.TypeRegistry typeRegistry = JsonFormat.TypeRegistry.getEmptyTypeRegistry();

        /**
         * @param typeRegistry types for resolving google.protobuf.Any
         * @return this builder
         */
        public Builder withTypeRegistry(JsonFormat.TypeRegistry typeRegistry) {
            this.typeRegistry = typeRegistry;
            return this;
        }

        /**
         * @return a filtering writer if any filter option is set, otherwise a plain writer
         */
        public ProtobufJsonWriter<MessageOrBuilder, JsonGenerator> build() {
            JsonFilter filter = buildFilter();
            if (filter != null) {
                return new FilteringTranscodingProtobufJsonWriter(new Plans(), typeRegistry, filter, unresolvedAny);
            }
            return new TranscodingProtobufJsonWriter(new Plans(), typeRegistry, unresolvedAny);
        }
    }

    private static final byte[] EMPTY = new byte[0];

    // from JsonValues, not FilteredJsonValues, so that this writer does not load the filtering classes
    private static final SerializableString TYPE_NAME = JsonValues.TYPE_NAME;
    private static final SerializableString VALUE_NAME = JsonValues.VALUE_NAME;
    private static final SerializableString UNRESOLVED_VALUE_NAME = JsonValues.UNRESOLVED_VALUE_NAME;

    private final Plans plans;
    private final AnyTypeResolver anyTypeResolver;

    public TranscodingProtobufJsonWriter(Plans plans, JsonFormat.TypeRegistry typeRegistry) {
        this(plans, typeRegistry, UnresolvedAny.FAIL);
    }

    public TranscodingProtobufJsonWriter(
            Plans plans, JsonFormat.TypeRegistry typeRegistry, UnresolvedAny unresolvedAny) {
        this.plans = plans;
        this.anyTypeResolver = new AnyTypeResolver(plans, typeRegistry, unresolvedAny);
    }

    @Override
    public boolean write(MessageOrBuilder message, JsonGenerator generator) {
        try {
            return write(ProtobufJsonWriterSupport.toMessage(message), generator);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public String writeAsString(MessageOrBuilder message) {
        return ProtobufJsonWriterSupport.writeAsString(this, message);
    }

    /**
     * Write a message as a JSON value.
     *
     * @param message   message
     * @param generator generator positioned where a value can be written
     * @return true, as the whole message is always written
     * @throws IOException if the message could not be written
     */
    public boolean write(Message message, JsonGenerator generator) throws IOException {
        MessagePlan plan = plans.get(message.getDescriptorForType());
        if (plan.wellKnownType != null) {
            writeWellKnown(plan.wellKnownType, message, generator);
        } else {
            byte[] bytes = message.toByteArray();
            writeMessage(bytes, 0, bytes.length, plan, generator, null);
        }
        return true;
    }

    /**
     * Write a message as a JSON object, ignoring any well-known type mapping.
     *
     * @param typeUrl type url, for Any, or null
     */
    public void writeMessage(
            byte[] bytes, int offset, int length, MessagePlan plan, JsonGenerator generator, String typeUrl)
            throws IOException {
        generator.writeStartObject();
        if (typeUrl != null) {
            generator.writeName(TYPE_NAME);
            JsonValues.writeString(generator, typeUrl);
        }
        boolean checkUtf8 = typeUrl != null;
        WireInput input = new WireInput(bytes, offset, length, checkUtf8);
        writeFields(input, plan, generator);
        input.checkEndOfMessage();
        generator.writeEndObject();
    }

    // ---- fields ----

    /**
     * Write fields until the end of the input (or the current limit), or until an end group tag.
     */
    private void writeFields(WireInput input, MessagePlan plan, JsonGenerator generator) throws IOException {
        MessageFields fields = new MessageFields(plan);
        for (int tag = input.readTag(); !WireInput.isEndOfFields(tag); tag = input.readTag()) {
            FieldInfo field = selectField(fields, WireFormat.getTagFieldNumber(tag), generator);
            if (field == null || !field.accepts(WireFormat.getTagWireType(tag))) {
                input.skipField(tag);
            } else if (field.repeated) {
                writeRepeatedField(input, tag, field, fields, generator);
            } else {
                writeSingularField(input, field, generator);
            }
        }
        endRepeatedField(fields, generator);
    }

    /**
     * @return the field with the number, or null if it must be skipped
     */
    private static FieldInfo selectField(MessageFields fields, int number, JsonGenerator generator) {
        if (fields.isCurrentRepeatedField(number)) {
            return fields.getRepeatedField();
        }
        endRepeatedField(fields, generator);
        return fields.next(number);
    }

    private void writeSingularField(WireInput input, FieldInfo field, JsonGenerator generator) throws IOException {
        if (field.closedEnum) {
            int number = (int) input.readVarint();
            if (field.isKnownEnumNumber(number)) {
                generator.writeName(field.name);
                JsonValues.writeEnum(generator, field.enumNames, number);
            }
            return;
        }
        generator.writeName(field.name);
        writeValue(input, field, generator);
    }

    // ---- repeated and map fields ----

    private void writeRepeatedField(
            WireInput input, int tag, FieldInfo field, MessageFields fields, JsonGenerator generator)
            throws IOException {
        if (field.map) {
            writeMapEntry(input, field, fields, generator);
        } else if (WireInput.isPacked(tag, field)) {
            int limit = input.pushLimit(input.readLength());
            while (input.hasBytesUntilLimit()) {
                writeElement(input, field, fields, generator);
            }
            input.popLimit(limit);
        } else {
            writeElement(input, field, fields, generator);
        }
    }

    private void writeElement(WireInput input, FieldInfo field, MessageFields fields, JsonGenerator generator)
            throws IOException {
        if (field.closedEnum) {
            int number = (int) input.readVarint();
            if (field.isKnownEnumNumber(number)) {
                startRepeatedField(field, fields, generator);
                JsonValues.writeEnum(generator, field.enumNames, number);
            }
            return;
        }
        startRepeatedField(field, fields, generator);
        writeValue(input, field, generator);
    }

    /**
     * Start the array or object of a repeated or map field, if it is not started yet.
     */
    private static void startRepeatedField(FieldInfo field, MessageFields fields, JsonGenerator generator) {
        if (fields.isStarted()) {
            return;
        }
        generator.writeName(field.name);
        if (field.map) {
            generator.writeStartObject();
        } else {
            generator.writeStartArray();
        }
        fields.state = RepeatedFieldState.STARTED;
    }

    /**
     * End the array or object of the current repeated or map field, if there is one and it was started.
     */
    private static void endRepeatedField(MessageFields fields, JsonGenerator generator) {
        FieldInfo field = fields.getRepeatedField();
        if (field == null || !fields.isStarted()) {
            return;
        }
        if (field.map) {
            generator.writeEndObject();
        } else {
            generator.writeEndArray();
        }
    }

    /**
     * Write a map entry. Entries with a key already written are skipped, so that no JSON key is written twice
     * (generated messages never have duplicate keys, but e.g. a {@linkplain com.google.protobuf.DynamicMessage} can).
     */
    private void writeMapEntry(WireInput input, FieldInfo field, MessageFields fields, JsonGenerator generator)
            throws IOException {
        int limit = input.pushLimit(input.readLength());
        String key = JsonValues.defaultKey(field.mapKey);
        boolean valueRead = false;
        for (int tag = input.readTag(); tag != 0; tag = input.readTag()) {
            if (valueRead) {
                input.skipField(tag);
            } else if (WireInput.isMapKey(tag, field.mapKey)) {
                key = input.readMapKey(tag, field.mapKey);
            } else if (WireInput.isMapValue(tag, field.mapValue)) {
                writeMapValue(input, tag, field, key, fields, generator);
                valueRead = true;
            } else {
                input.skipField(tag);
            }
        }
        if (!valueRead && fields.addMapKey(key)) {
            startMapEntry(field, key, fields, generator);
            writeDefault(field.mapValue, generator);
        }
        input.popLimit(limit);
    }

    private void writeMapValue(
            WireInput input, int tag, FieldInfo field, String key, MessageFields fields, JsonGenerator generator)
            throws IOException {
        FieldInfo valueField = field.mapValue;
        if (valueField.closedEnum) {
            int number = (int) input.readVarint();
            // protobuf keeps entries with unknown closed enum values as unknown fields
            if (valueField.isKnownEnumNumber(number) && fields.addMapKey(key)) {
                startMapEntry(field, key, fields, generator);
                JsonValues.writeEnum(generator, valueField.enumNames, number);
            }
        } else if (fields.addMapKey(key)) {
            startMapEntry(field, key, fields, generator);
            writeValue(input, valueField, generator);
        } else {
            input.skipField(tag);
        }
    }

    private static void startMapEntry(FieldInfo field, String key, MessageFields fields, JsonGenerator generator) {
        startRepeatedField(field, fields, generator);
        generator.writeName(key);
    }

    // ---- values ----

    /**
     * Write a single (non-packed) value. The field name is already written.
     */
    private void writeValue(WireInput input, FieldInfo field, JsonGenerator generator) throws IOException {
        switch (field.type) {
            case MESSAGE -> writeMessageValue(input, field.getMessagePlan(), generator);
            case GROUP -> writeGroupValue(input, field, generator);
            case STRING -> {
                int length = input.readStringLength(field);
                JsonValues.writeUtf8(generator, field, input.bytes, input.position(), length);
                input.skipBytes(length);
            }
            case BYTES -> {
                int length = input.readLength();
                JsonValues.writeBase64(generator, input.bytes, input.position(), length);
                input.skipBytes(length);
            }
            case FIXED32, SFIXED32, FLOAT -> JsonValues.writeFixed32(generator, field, input.readFixed32());
            case FIXED64, SFIXED64, DOUBLE -> JsonValues.writeFixed64(generator, field, input.readFixed64());
            default -> JsonValues.writeVarint(generator, field, input.readVarint());
        }
    }

    private void writeMessageValue(WireInput input, MessagePlan plan, JsonGenerator generator) throws IOException {
        int length = input.readLength();
        if (plan.wellKnownType != null) {
            writeWellKnown(plan.wellKnownType, input.bytes, input.position(), length, generator);
            input.skipBytes(length);
            return;
        }
        int limit = input.pushLimit(length);
        generator.writeStartObject();
        writeFields(input, plan, generator);
        input.checkEndOfMessage();
        generator.writeEndObject();
        input.popLimit(limit);
    }

    /**
     * Write a message which is encoded as a group: the fields, then an end tag, without a length.
     */
    private void writeGroupValue(WireInput input, FieldInfo field, JsonGenerator generator) throws IOException {
        MessagePlan plan = field.getMessagePlan();
        if (plan.wellKnownType != null) {
            int position = input.position();
            int length = input.skipGroup(field);
            writeWellKnown(plan.wellKnownType, input.bytes, position, length, generator);
            return;
        }
        generator.writeStartObject();
        writeFields(input, plan, generator);
        input.checkEndOfGroup(field);
        generator.writeEndObject();
    }

    /**
     * Write the default value of a field, e.g. for map entries without value.
     */
    public void writeDefault(FieldInfo field, JsonGenerator generator) throws IOException {
        switch (field.type) {
            case MESSAGE, GROUP -> {
                MessagePlan plan = field.getMessagePlan();
                if (plan.wellKnownType != null) {
                    writeWellKnown(plan.wellKnownType, EMPTY, 0, 0, generator);
                } else {
                    generator.writeStartObject();
                    generator.writeEndObject();
                }
            }
            case STRING, BYTES -> generator.writeString("");
            case BOOL -> generator.writeBoolean(false);
            case ENUM -> JsonValues.writeEnum(generator, field.enumNames, field.getDefaultEnumNumber());
            case INT64, UINT64, SINT64, FIXED64, SFIXED64 -> generator.writeString("0");
            case FLOAT, DOUBLE -> generator.writeNumber(0.0d);
            default -> generator.writeNumber(0);
        }
    }

    // ---- well-known types ----

    public void writeWellKnown(WellKnownType type, byte[] bytes, int offset, int length, JsonGenerator generator)
            throws IOException {
        switch (type) {
            case ANY -> writeAny(Any.parser().parseFrom(bytes, offset, length), generator);
            case TIMESTAMP -> writeTimestamp(Timestamp.parser().parseFrom(bytes, offset, length), generator);
            case DURATION -> writeDuration(Duration.parser().parseFrom(bytes, offset, length), generator);
            case FIELD_MASK ->
                generator.writeString(
                        FieldMaskUtil.toJsonString(FieldMask.parser().parseFrom(bytes, offset, length)));
            case STRUCT -> writeStruct(Struct.parser().parseFrom(bytes, offset, length), generator);
            case VALUE -> writeValue(Value.parser().parseFrom(bytes, offset, length), generator);
            case LIST_VALUE -> writeListValue(ListValue.parser().parseFrom(bytes, offset, length), generator);
            case BOOL_VALUE ->
                generator.writeBoolean(
                        BoolValue.parser().parseFrom(bytes, offset, length).getValue());
            case INT32_VALUE ->
                generator.writeNumber(
                        Int32Value.parser().parseFrom(bytes, offset, length).getValue());
            case UINT32_VALUE -> {
                int value =
                        UInt32Value.parser().parseFrom(bytes, offset, length).getValue();
                generator.writeNumber(Integer.toUnsignedLong(value));
            }
            case INT64_VALUE ->
                generator.writeString(Long.toString(
                        Int64Value.parser().parseFrom(bytes, offset, length).getValue()));
            case UINT64_VALUE -> {
                long value =
                        UInt64Value.parser().parseFrom(bytes, offset, length).getValue();
                generator.writeString(Long.toUnsignedString(value));
            }
            case STRING_VALUE ->
                JsonValues.writeString(
                        generator,
                        StringValue.parser().parseFrom(bytes, offset, length).getValue());
            case BYTES_VALUE -> {
                byte[] value = BytesValue.parser()
                        .parseFrom(bytes, offset, length)
                        .getValue()
                        .toByteArray();
                JsonValues.writeBase64(generator, value, 0, value.length);
            }
            case FLOAT_VALUE ->
                JsonValues.writeFloat(
                        generator,
                        FloatValue.parser().parseFrom(bytes, offset, length).getValue());
            case DOUBLE_VALUE ->
                JsonValues.writeDouble(
                        generator,
                        DoubleValue.parser().parseFrom(bytes, offset, length).getValue());
        }
    }

    public void writeWellKnown(WellKnownType type, Message message, JsonGenerator generator) throws IOException {
        // use the generated classes directly if possible
        if (message instanceof Timestamp timestamp) {
            writeTimestamp(timestamp, generator);
        } else if (message instanceof Duration duration) {
            writeDuration(duration, generator);
        } else if (message instanceof Any any) {
            writeAny(any, generator);
        } else if (message instanceof Struct struct) {
            writeStruct(struct, generator);
        } else if (message instanceof Value value) {
            writeValue(value, generator);
        } else if (message instanceof ListValue listValue) {
            writeListValue(listValue, generator);
        } else {
            byte[] bytes = message.toByteArray();
            writeWellKnown(type, bytes, 0, bytes.length, generator);
        }
    }

    private void writeTimestamp(Timestamp timestamp, JsonGenerator generator) throws IOException {
        long seconds = timestamp.getSeconds();
        int nanos = timestamp.getNanos();
        if (JsonTimes.isValidTimestamp(seconds, nanos)) {
            JsonValues.writeTimestamp(generator, seconds, nanos);
        } else {
            // out of range; write the fields rather than fail (JsonFormat fails)
            byte[] bytes = timestamp.toByteArray();
            writeMessage(bytes, 0, bytes.length, plans.get(Timestamp.getDescriptor()), generator, null);
        }
    }

    private void writeDuration(Duration duration, JsonGenerator generator) throws IOException {
        long seconds = duration.getSeconds();
        int nanos = duration.getNanos();
        if (JsonTimes.isValidDuration(seconds, nanos)) {
            JsonValues.writeDuration(generator, seconds, nanos);
        } else {
            // out of range; write the fields rather than fail (JsonFormat fails)
            byte[] bytes = duration.toByteArray();
            writeMessage(bytes, 0, bytes.length, plans.get(Duration.getDescriptor()), generator, null);
        }
    }

    private void writeStruct(Struct struct, JsonGenerator generator) {
        generator.writeStartObject();
        for (Map.Entry<String, Value> entry : struct.getFieldsMap().entrySet()) {
            generator.writeName(entry.getKey());
            writeValue(entry.getValue(), generator);
        }
        generator.writeEndObject();
    }

    private void writeValue(Value value, JsonGenerator generator) {
        switch (value.getKindCase()) {
            // JsonFormat fails for NaN and infinity, write them as strings instead
            case NUMBER_VALUE -> JsonValues.writeDouble(generator, value.getNumberValue());
            case STRING_VALUE -> JsonValues.writeString(generator, value.getStringValue());
            case BOOL_VALUE -> generator.writeBoolean(value.getBoolValue());
            case STRUCT_VALUE -> writeStruct(value.getStructValue(), generator);
            case LIST_VALUE -> writeListValue(value.getListValue(), generator);
            default -> generator.writeNull(); // null value or kind not set
        }
    }

    private void writeListValue(ListValue listValue, JsonGenerator generator) {
        generator.writeStartArray();
        for (Value value : listValue.getValuesList()) {
            writeValue(value, generator);
        }
        generator.writeEndArray();
    }

    private void writeAny(Any any, JsonGenerator generator) throws IOException {
        if (AnyTypeResolver.isEmpty(any)) {
            generator.writeStartObject();
            generator.writeEndObject();
            return;
        }
        String typeUrl = any.getTypeUrl();
        MessagePlan plan = anyTypeResolver.resolve(typeUrl);
        byte[] content = any.getValue().toByteArray();
        if (plan != null && plan.wellKnownType == null) {
            writeMessage(content, 0, content.length, plan, generator, typeUrl);
            return;
        }
        // a well-known type, or an unresolved type: the type url and a value
        generator.writeStartObject();
        generator.writeName(TYPE_NAME);
        JsonValues.writeString(generator, typeUrl);
        if (plan != null) {
            generator.writeName(VALUE_NAME);
            writeWellKnown(plan.wellKnownType, content, 0, content.length, generator);
        } else {
            generator.writeName(UNRESOLVED_VALUE_NAME);
            JsonValues.writeBase64(generator, content, 0, content.length);
        }
        generator.writeEndObject();
    }
}
