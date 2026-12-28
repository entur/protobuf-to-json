package no.entur.protobuf.json.transcode;

import com.google.protobuf.Any;
import com.google.protobuf.BoolValue;
import com.google.protobuf.BytesValue;
import com.google.protobuf.Descriptors.FieldDescriptor;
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
import no.entur.protobuf.json.ProtobufJsonWriter;
import no.entur.protobuf.json.UnresolvedAny;
import no.entur.protobuf.json.filter.JsonFilter;
import no.entur.protobuf.json.filter.JsonTimes;
import no.entur.protobuf.json.path.FilterType;
import no.entur.protobuf.json.plan.FilteredJsonValues;
import no.entur.protobuf.json.plan.JsonValues;
import no.entur.protobuf.json.plan.MessagePlan;
import no.entur.protobuf.json.plan.MessagePlan.FieldInfo;
import no.entur.protobuf.json.plan.MessagePlan.Plans;
import no.entur.protobuf.json.plan.ProtobufJsonWriterSupport;
import no.entur.protobuf.json.plan.WellKnownType;
import no.entur.protobuf.json.transcode.MessageFields.RepeatedFieldState;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.SerializableString;
import tools.jackson.core.io.SerializedString;

/**
 * {@linkplain TranscodingProtobufJsonWriter} with filtering, like json-log-filter:
 * <ul>
 *     <li>anonymize paths: the structure is kept, but every scalar value is replaced</li>
 *     <li>prune paths: the whole value is replaced and not written. The message is serialized first, so the field is
 *     still read; a pruned field's bytes are then skipped rather than decoded</li>
 *     <li>max string length: long strings are truncated, also when written directly from UTF-8 bytes, but not 64-bit
 *     integers, enum names, timestamps and durations</li>
 *     <li>max size: writing stops at the first value which does not fit, then the open objects and arrays are closed</li>
 * </ul>
 * Paths match the JSON field names, map keys and the {@code @type} key of google.protobuf.Any.
 * For a given message, the output is the same as filtering the output of {@linkplain TranscodingProtobufJsonWriter} afterwards,
 * with the rules of the json-log-filter Jackson filters.
 * <br><br>
 * The methods return false when writing stopped because of max size.
 */
public class FilteringTranscodingProtobufJsonWriter implements ProtobufJsonWriter<MessageOrBuilder, JsonGenerator> {

    private static final byte[] EMPTY = new byte[0];

    private final Plans plans;
    private final AnyTypeResolver anyTypeResolver;
    private final JsonFilter filter;

    public FilteringTranscodingProtobufJsonWriter(
            Plans plans, JsonFormat.TypeRegistry typeRegistry, JsonFilter filter) {
        this(plans, typeRegistry, filter, UnresolvedAny.FAIL);
    }

    public FilteringTranscodingProtobufJsonWriter(
            Plans plans, JsonFormat.TypeRegistry typeRegistry, JsonFilter filter, UnresolvedAny unresolvedAny) {
        this.plans = plans;
        this.anyTypeResolver = new AnyTypeResolver(plans, typeRegistry, unresolvedAny);
        this.filter = filter;
    }

    public JsonFilter getFilter() {
        return filter;
    }

    @Override
    public boolean write(MessageOrBuilder message, JsonGenerator generator) {
        try {
            return write(ProtobufJsonWriterSupport.toMessage(message), new FilteredJsonValues(filter, generator));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public String writeAsString(MessageOrBuilder message) {
        return ProtobufJsonWriterSupport.writeAsString(this, message);
    }

    /**
     * Write a message as the root value.
     *
     * @param message message
     * @param values  state of the write
     * @return true if the whole message was written, false if writing stopped because of the max size
     * @throws IOException if writing fails
     */
    public boolean write(Message message, FilteredJsonValues values) throws IOException {
        MessagePlan plan = plans.get(message.getDescriptorForType());
        if (plan.wellKnownType != null) {
            writeWellKnown(plan.wellKnownType, message, values, null, 0, false);
        } else {
            byte[] bytes = message.toByteArray();
            writeMessage(bytes, 0, bytes.length, plan, values, null, null, 0, false);
        }
        return !values.isStopped();
    }

    /**
     * Write a message as a JSON object, ignoring any well-known type mapping.
     *
     * @param typeUrl   type url, for Any, or null
     * @param name      field name, or null
     * @param nameSize  size of the field name
     * @param anonymize whether to anonymize all values
     */
    public boolean writeMessage(
            byte[] bytes,
            int offset,
            int length,
            MessagePlan plan,
            FilteredJsonValues values,
            String typeUrl,
            SerializableString name,
            int nameSize,
            boolean anonymize)
            throws IOException {
        if (!values.startObject(name, nameSize)) {
            return false;
        }
        boolean writing = true;
        if (typeUrl != null) {
            writing = writeTypeUrl(values, typeUrl, anonymize);
        }
        if (writing) {
            boolean checkUtf8 = typeUrl != null;
            WireInput input = new WireInput(bytes, offset, length, checkUtf8);
            writing = writeFields(input, plan, values, anonymize);
            if (writing) {
                input.checkEndOfMessage();
            }
        }
        values.endObject();
        return writing;
    }

    private static boolean writeTypeUrl(FilteredJsonValues values, String typeUrl, boolean anonymize) {
        FilterType type = values.match(FilteredJsonValues.TYPE_NAME, anonymize);
        int nameSize = values.getNameSize(FilteredJsonValues.TYPE_NAME);
        if (type != null) {
            return values.writeFiltered(FilteredJsonValues.TYPE_NAME, nameSize, type);
        }
        return values.writeString(FilteredJsonValues.TYPE_NAME, nameSize, typeUrl);
    }

    // ---- fields ----

    /**
     * Write fields until the end of the input (or the current limit), or until an end group tag.
     *
     * @return false if writing stopped
     */
    private boolean writeFields(WireInput input, MessagePlan plan, FilteredJsonValues values, boolean anonymize)
            throws IOException {
        MessageFields fields = new MessageFields(plan);
        for (int tag = input.readTag(); !WireInput.isEndOfFields(tag); tag = input.readTag()) {
            FieldInfo field = selectField(fields, WireFormat.getTagFieldNumber(tag), values);
            if (!writeField(input, tag, field, fields, values, anonymize)) {
                endRepeatedField(fields, values);
                return false;
            }
        }
        endRepeatedField(fields, values);
        return true;
    }

    /**
     * @return the field with the number, or null if it must be skipped
     */
    private static FieldInfo selectField(MessageFields fields, int number, FilteredJsonValues values) {
        if (fields.isCurrentRepeatedField(number)) {
            return fields.getRepeatedField();
        }
        endRepeatedField(fields, values);
        return fields.next(number);
    }

    private boolean writeField(
            WireInput input,
            int tag,
            FieldInfo field,
            MessageFields fields,
            FilteredJsonValues values,
            boolean anonymize)
            throws IOException {
        if (field == null || !field.accepts(WireFormat.getTagWireType(tag))) {
            input.skipField(tag);
            return true;
        }
        if (field.repeated) {
            writeRepeatedField(input, tag, field, fields, values, anonymize);
            return !values.isStopped();
        }
        if (field.closedEnum) {
            return writeClosedEnumField(input, field, values, anonymize);
        }
        return writeSingularField(input, tag, field, values, anonymize);
    }

    private boolean writeSingularField(
            WireInput input, int tag, FieldInfo field, FilteredJsonValues values, boolean anonymize)
            throws IOException {
        FilterType type = values.match(field, anonymize);
        int nameSize = values.getNameSize(field);
        if (type == FilterType.PRUNE) {
            if (!values.writePruned(field.name, nameSize)) {
                return false;
            }
            input.skipField(tag);
            return true;
        }
        return writeValue(input, field, values, field.name, nameSize, type == FilterType.ANON);
    }

    private static boolean writeClosedEnumField(
            WireInput input, FieldInfo field, FilteredJsonValues values, boolean anonymize) throws IOException {
        int number = (int) input.readVarint();
        if (!field.isKnownEnumNumber(number)) {
            return true;
        }
        FilterType type = values.match(field, anonymize);
        return writeFilteredEnum(field, number, values, field.name, values.getNameSize(field), type);
    }

    /**
     * @param type how to filter the value, or null to write it as is
     */
    private static boolean writeFilteredEnum(
            FieldInfo field,
            int number,
            FilteredJsonValues values,
            SerializableString name,
            int nameSize,
            FilterType type) {
        if (type != null) {
            return values.writeFiltered(name, nameSize, type);
        }
        return values.writeEnum(name, nameSize, field.enumNames, number);
    }

    // ---- repeated and map fields ----

    private void writeRepeatedField(
            WireInput input,
            int tag,
            FieldInfo field,
            MessageFields fields,
            FilteredJsonValues values,
            boolean anonymize)
            throws IOException {
        if (fields.isPruned()) {
            input.skipField(tag);
        } else if (field.map) {
            writeMapEntry(input, field, fields, values, anonymize);
        } else if (WireInput.isPacked(tag, field)) {
            writePackedElements(input, field, fields, values, anonymize);
        } else {
            writeElement(input, field, fields, values, anonymize);
            if (fields.isPruned() && !field.closedEnum) {
                // the element which started the field; closed enum values are already read
                input.skipField(tag);
            }
        }
    }

    private void writePackedElements(
            WireInput input, FieldInfo field, MessageFields fields, FilteredJsonValues values, boolean anonymize)
            throws IOException {
        int limit = input.pushLimit(input.readLength());
        while (input.hasBytesUntilLimit() && !values.isStopped()) {
            writeElement(input, field, fields, values, anonymize);
            if (fields.isPruned()) {
                input.skipToLimit();
            }
        }
        input.popLimit(limit);
    }

    /**
     * Write an element of a repeated field. Unless it is a closed enum value, the element is not read if the field is pruned.
     */
    private void writeElement(
            WireInput input, FieldInfo field, MessageFields fields, FilteredJsonValues values, boolean anonymize)
            throws IOException {
        if (field.closedEnum) {
            writeClosedEnumElement(input, field, fields, values, anonymize);
            return;
        }
        startRepeatedField(field, fields, values, anonymize);
        if (fields.isStarted()) {
            writeValue(input, field, values, null, 0, fields.isAnonymized());
        }
    }

    private static void writeClosedEnumElement(
            WireInput input, FieldInfo field, MessageFields fields, FilteredJsonValues values, boolean anonymize)
            throws IOException {
        int number = (int) input.readVarint();
        if (!field.isKnownEnumNumber(number)) {
            return;
        }
        startRepeatedField(field, fields, values, anonymize);
        if (fields.isAnonymized()) {
            values.writeAnonymized(null, 0);
        } else if (fields.isStarted()) {
            values.writeEnum(null, 0, field.enumNames, number);
        }
    }

    /**
     * Start the array or object of a repeated or map field when its first value is written, or replace it if it is pruned.
     * It is not started if writing stopped.
     */
    private static void startRepeatedField(
            FieldInfo field, MessageFields fields, FilteredJsonValues values, boolean anonymize) {
        if (fields.state != RepeatedFieldState.NOT_STARTED) {
            return;
        }
        FilterType type = values.match(field, anonymize);
        int nameSize = values.getNameSize(field);
        if (type == FilterType.PRUNE) {
            if (values.writePruned(field.name, nameSize)) {
                fields.state = RepeatedFieldState.PRUNED;
            }
            return;
        }
        if (!startArrayOrObject(field, values, nameSize)) {
            return;
        }
        if (type == FilterType.ANON) {
            fields.state = RepeatedFieldState.ANONYMIZED;
        } else {
            fields.state = RepeatedFieldState.STARTED;
        }
    }

    private static boolean startArrayOrObject(FieldInfo field, FilteredJsonValues values, int nameSize) {
        if (field.map) {
            return values.startObject(field.name, nameSize);
        }
        return values.startArray(field.name, nameSize);
    }

    /**
     * End the array or object of the current repeated or map field, if there is one and it was started.
     */
    private static void endRepeatedField(MessageFields fields, FilteredJsonValues values) {
        FieldInfo field = fields.getRepeatedField();
        if (field == null || !fields.isStarted()) {
            return;
        }
        if (field.map) {
            values.endObject();
        } else {
            values.endArray();
        }
    }

    /**
     * Write a map entry. Entries with a key already written are skipped, so that no JSON key is written twice.
     * Map keys are matched like field names.
     */
    private void writeMapEntry(
            WireInput input, FieldInfo field, MessageFields fields, FilteredJsonValues values, boolean anonymize)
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
                writeMapValue(input, tag, field, key, fields, values, anonymize);
                valueRead = true;
                if (values.isStopped()) {
                    // the value may not have been read to its end, so no tag can be read after it
                    break;
                }
            } else {
                input.skipField(tag);
            }
        }
        if (!valueRead && startMapEntry(field, key, fields, values, anonymize)) {
            writeDefaultMapValue(field.mapValue, key, fields, values);
        }
        input.popLimit(limit);
    }

    /**
     * Start the map field, if this is its first entry.
     *
     * @return true if the entry should be written: its key is new, the map is not pruned, and max size is not reached
     */
    private static boolean startMapEntry(
            FieldInfo field, String key, MessageFields fields, FilteredJsonValues values, boolean anonymize) {
        if (!fields.addMapKey(key)) {
            return false;
        }
        startRepeatedField(field, fields, values, anonymize);
        return fields.isStarted();
    }

    private void writeMapValue(
            WireInput input,
            int tag,
            FieldInfo field,
            String key,
            MessageFields fields,
            FilteredJsonValues values,
            boolean anonymize)
            throws IOException {
        FieldInfo valueField = field.mapValue;
        if (valueField.closedEnum) {
            int number = (int) input.readVarint();
            // protobuf keeps entries with unknown closed enum values as unknown fields
            if (valueField.isKnownEnumNumber(number) && startMapEntry(field, key, fields, values, anonymize)) {
                SerializableString name = new SerializedString(key);
                FilterType type = values.match(key, fields.isAnonymized());
                writeFilteredEnum(valueField, number, values, name, values.getNameSize(name), type);
            }
            return;
        }
        if (!startMapEntry(field, key, fields, values, anonymize)) {
            input.skipField(tag);
            return;
        }
        SerializableString name = new SerializedString(key);
        int nameSize = values.getNameSize(name);
        FilterType type = values.match(key, fields.isAnonymized());
        if (type == FilterType.PRUNE) {
            values.writePruned(name, nameSize);
            input.skipField(tag);
        } else {
            writeValue(input, valueField, values, name, nameSize, type == FilterType.ANON);
        }
    }

    private void writeDefaultMapValue(FieldInfo valueField, String key, MessageFields fields, FilteredJsonValues values)
            throws IOException {
        SerializableString name = new SerializedString(key);
        int nameSize = values.getNameSize(name);
        FilterType type = values.match(key, fields.isAnonymized());
        if (type == FilterType.PRUNE) {
            values.writePruned(name, nameSize);
        } else {
            writeDefault(valueField, values, name, nameSize, type == FilterType.ANON);
        }
    }

    // ---- values ----

    /**
     * Write a single (non-packed) value.
     */
    private boolean writeValue(
            WireInput input,
            FieldInfo field,
            FilteredJsonValues values,
            SerializableString name,
            int nameSize,
            boolean anonymize)
            throws IOException {
        if (field.type == FieldDescriptor.Type.MESSAGE) {
            return writeMessageValue(input, field.getMessagePlan(), values, name, nameSize, anonymize);
        }
        if (field.type == FieldDescriptor.Type.GROUP) {
            return writeGroupValue(input, field, values, name, nameSize, anonymize);
        }
        if (anonymize) {
            input.skipScalar(field);
            return values.writeAnonymized(name, nameSize);
        }
        return writeScalarValue(input, field, values, name, nameSize);
    }

    private static boolean writeScalarValue(
            WireInput input, FieldInfo field, FilteredJsonValues values, SerializableString name, int nameSize)
            throws IOException {
        return switch (field.type) {
            case STRING -> {
                int length = input.readStringLength(field);
                boolean written =
                        values.writeUtf8(name, nameSize, field.validateUtf8, input.bytes, input.position(), length);
                input.skipBytes(length);
                yield written;
            }
            case BYTES -> {
                int length = input.readLength();
                boolean written = values.writeBase64(name, nameSize, input.bytes, input.position(), length);
                input.skipBytes(length);
                yield written;
            }
            case FIXED32, SFIXED32, FLOAT -> values.writeFixed32(name, nameSize, field, input.readFixed32());
            case FIXED64, SFIXED64, DOUBLE -> values.writeFixed64(name, nameSize, field, input.readFixed64());
            default -> values.writeVarint(name, nameSize, field, input.readVarint());
        };
    }

    /**
     * Write a message which is encoded as a group: the fields, then an end tag, without a length.
     */
    private boolean writeGroupValue(
            WireInput input,
            FieldInfo field,
            FilteredJsonValues values,
            SerializableString name,
            int nameSize,
            boolean anonymize)
            throws IOException {
        MessagePlan plan = field.getMessagePlan();
        if (plan.wellKnownType != null) {
            int position = input.position();
            int length = input.skipGroup(field);
            return writeWellKnown(plan.wellKnownType, input.bytes, position, length, values, name, nameSize, anonymize);
        }
        if (!values.startObject(name, nameSize)) {
            return false;
        }
        boolean writing = writeFields(input, plan, values, anonymize);
        if (writing) {
            input.checkEndOfGroup(field);
        }
        values.endObject();
        return writing;
    }

    private boolean writeMessageValue(
            WireInput input,
            MessagePlan plan,
            FilteredJsonValues values,
            SerializableString name,
            int nameSize,
            boolean anonymize)
            throws IOException {
        int length = input.readLength();
        if (plan.wellKnownType != null) {
            boolean written = writeWellKnown(
                    plan.wellKnownType, input.bytes, input.position(), length, values, name, nameSize, anonymize);
            input.skipBytes(length);
            return written;
        }
        if (!values.startObject(name, nameSize)) {
            return false;
        }
        int limit = input.pushLimit(length);
        boolean writing = writeFields(input, plan, values, anonymize);
        if (writing) {
            input.checkEndOfMessage();
        }
        input.popLimit(limit);
        values.endObject();
        return writing;
    }

    /**
     * Write the default value of a field, e.g. for map entries without value.
     */
    public boolean writeDefault(
            FieldInfo field, FilteredJsonValues values, SerializableString name, int nameSize, boolean anonymize)
            throws IOException {
        if (field.type == FieldDescriptor.Type.MESSAGE || field.type == FieldDescriptor.Type.GROUP) {
            MessagePlan plan = field.getMessagePlan();
            if (plan.wellKnownType != null) {
                return writeWellKnown(plan.wellKnownType, EMPTY, 0, 0, values, name, nameSize, anonymize);
            }
            return writeEmptyObject(values, name, nameSize);
        }
        if (anonymize) {
            return values.writeAnonymized(name, nameSize);
        }
        return switch (field.type) {
            case STRING, BYTES -> values.writeString(name, nameSize, "");
            case BOOL -> values.writeBoolean(name, nameSize, false);
            case ENUM -> values.writeEnum(name, nameSize, field.enumNames, field.getDefaultEnumNumber());
            case INT64, UINT64, SINT64, FIXED64, SFIXED64 -> values.writeUntruncated(name, nameSize, "0");
            case FLOAT, DOUBLE -> values.writeDouble(name, nameSize, 0.0d);
            default -> values.writeNumber(name, nameSize, 0);
        };
    }

    private static boolean writeEmptyObject(FilteredJsonValues values, SerializableString name, int nameSize) {
        if (!values.startObject(name, nameSize)) {
            return false;
        }
        values.endObject();
        return true;
    }

    // ---- well-known types ----

    public boolean writeWellKnown(
            WellKnownType type,
            byte[] bytes,
            int offset,
            int length,
            FilteredJsonValues values,
            SerializableString name,
            int nameSize,
            boolean anonymize)
            throws IOException {
        switch (type) {
            case ANY -> {
                return writeAny(Any.parser().parseFrom(bytes, offset, length), values, name, nameSize, anonymize);
            }
            case TIMESTAMP -> {
                return writeTimestamp(
                        Timestamp.parser().parseFrom(bytes, offset, length), values, name, nameSize, anonymize);
            }
            case DURATION -> {
                return writeDuration(
                        Duration.parser().parseFrom(bytes, offset, length), values, name, nameSize, anonymize);
            }
            case STRUCT -> {
                return writeStruct(Struct.parser().parseFrom(bytes, offset, length), values, name, nameSize, anonymize);
            }
            case VALUE -> {
                return writeValue(Value.parser().parseFrom(bytes, offset, length), values, name, nameSize, anonymize);
            }
            case LIST_VALUE -> {
                return writeListValue(
                        ListValue.parser().parseFrom(bytes, offset, length), values, name, nameSize, anonymize);
            }
            default -> {
                if (anonymize) {
                    return values.writeAnonymized(name, nameSize);
                }
                return writeWellKnownScalar(type, bytes, offset, length, values, name, nameSize);
            }
        }
    }

    private static boolean writeWellKnownScalar(
            WellKnownType type,
            byte[] bytes,
            int offset,
            int length,
            FilteredJsonValues values,
            SerializableString name,
            int nameSize)
            throws IOException {
        return switch (type) {
            case FIELD_MASK -> {
                FieldMask value = FieldMask.parser().parseFrom(bytes, offset, length);
                yield values.writeString(name, nameSize, FieldMaskUtil.toJsonString(value));
            }
            case BOOL_VALUE ->
                values.writeBoolean(
                        name,
                        nameSize,
                        BoolValue.parser().parseFrom(bytes, offset, length).getValue());
            case STRING_VALUE ->
                values.writeString(
                        name,
                        nameSize,
                        StringValue.parser().parseFrom(bytes, offset, length).getValue());
            case BYTES_VALUE -> {
                byte[] value = BytesValue.parser()
                        .parseFrom(bytes, offset, length)
                        .getValue()
                        .toByteArray();
                yield values.writeBase64(name, nameSize, value, 0, value.length);
            }
            default -> writeWellKnownNumber(type, bytes, offset, length, values, name, nameSize);
        };
    }

    private static boolean writeWellKnownNumber(
            WellKnownType type,
            byte[] bytes,
            int offset,
            int length,
            FilteredJsonValues values,
            SerializableString name,
            int nameSize)
            throws IOException {
        return switch (type) {
            case INT32_VALUE ->
                values.writeNumber(
                        name,
                        nameSize,
                        Int32Value.parser().parseFrom(bytes, offset, length).getValue());
            case UINT32_VALUE -> {
                int value =
                        UInt32Value.parser().parseFrom(bytes, offset, length).getValue();
                yield values.writeNumber(name, nameSize, Integer.toUnsignedLong(value));
            }
            case INT64_VALUE -> {
                long value =
                        Int64Value.parser().parseFrom(bytes, offset, length).getValue();
                yield values.writeUntruncated(name, nameSize, Long.toString(value));
            }
            case UINT64_VALUE -> {
                long value =
                        UInt64Value.parser().parseFrom(bytes, offset, length).getValue();
                yield values.writeUntruncated(name, nameSize, Long.toUnsignedString(value));
            }
            case FLOAT_VALUE ->
                values.writeFloat(
                        name,
                        nameSize,
                        FloatValue.parser().parseFrom(bytes, offset, length).getValue());
            case DOUBLE_VALUE ->
                values.writeDouble(
                        name,
                        nameSize,
                        DoubleValue.parser().parseFrom(bytes, offset, length).getValue());
            default -> throw new IllegalStateException("Unexpected well-known type " + type);
        };
    }

    public boolean writeWellKnown(
            WellKnownType type,
            Message message,
            FilteredJsonValues values,
            SerializableString name,
            int nameSize,
            boolean anonymize)
            throws IOException {
        // use the generated classes directly if possible
        if (message instanceof Timestamp timestamp) {
            return writeTimestamp(timestamp, values, name, nameSize, anonymize);
        } else if (message instanceof Duration duration) {
            return writeDuration(duration, values, name, nameSize, anonymize);
        } else if (message instanceof Any any) {
            return writeAny(any, values, name, nameSize, anonymize);
        } else if (message instanceof Struct struct) {
            return writeStruct(struct, values, name, nameSize, anonymize);
        } else if (message instanceof Value value) {
            return writeValue(value, values, name, nameSize, anonymize);
        } else if (message instanceof ListValue listValue) {
            return writeListValue(listValue, values, name, nameSize, anonymize);
        }
        byte[] bytes = message.toByteArray();
        return writeWellKnown(type, bytes, 0, bytes.length, values, name, nameSize, anonymize);
    }

    private boolean writeTimestamp(
            Timestamp timestamp, FilteredJsonValues values, SerializableString name, int nameSize, boolean anonymize)
            throws IOException {
        long seconds = timestamp.getSeconds();
        int nanos = timestamp.getNanos();
        if (!JsonTimes.isValidTimestamp(seconds, nanos)) {
            // out of range; write the fields rather than fail (JsonFormat fails)
            byte[] bytes = timestamp.toByteArray();
            return writeMessage(
                    bytes,
                    0,
                    bytes.length,
                    plans.get(Timestamp.getDescriptor()),
                    values,
                    null,
                    name,
                    nameSize,
                    anonymize);
        }
        if (anonymize) {
            return values.writeAnonymized(name, nameSize);
        }
        return values.writeUntruncated(name, nameSize, JsonTimes.formatTimestamp(seconds, nanos));
    }

    private boolean writeDuration(
            Duration duration, FilteredJsonValues values, SerializableString name, int nameSize, boolean anonymize)
            throws IOException {
        long seconds = duration.getSeconds();
        int nanos = duration.getNanos();
        if (!JsonTimes.isValidDuration(seconds, nanos)) {
            // out of range; write the fields rather than fail (JsonFormat fails)
            byte[] bytes = duration.toByteArray();
            return writeMessage(
                    bytes,
                    0,
                    bytes.length,
                    plans.get(Duration.getDescriptor()),
                    values,
                    null,
                    name,
                    nameSize,
                    anonymize);
        }
        if (anonymize) {
            return values.writeAnonymized(name, nameSize);
        }
        return values.writeUntruncated(name, nameSize, JsonTimes.formatDuration(seconds, nanos));
    }

    private boolean writeStruct(
            Struct struct, FilteredJsonValues values, SerializableString name, int nameSize, boolean anonymize) {
        if (!values.startObject(name, nameSize)) {
            return false;
        }
        boolean writing = true;
        for (Map.Entry<String, Value> entry : struct.getFieldsMap().entrySet()) {
            String key = entry.getKey();
            SerializableString keyName = new SerializedString(key);
            int keyNameSize = values.getNameSize(keyName);
            FilterType type = values.match(key, anonymize);
            if (type == FilterType.PRUNE) {
                writing = values.writePruned(keyName, keyNameSize);
            } else {
                writing = writeValue(entry.getValue(), values, keyName, keyNameSize, type == FilterType.ANON);
            }
            if (!writing) {
                break;
            }
        }
        values.endObject();
        return writing;
    }

    private boolean writeValue(
            Value value, FilteredJsonValues values, SerializableString name, int nameSize, boolean anonymize) {
        switch (value.getKindCase()) {
            case STRUCT_VALUE -> {
                return writeStruct(value.getStructValue(), values, name, nameSize, anonymize);
            }
            case LIST_VALUE -> {
                return writeListValue(value.getListValue(), values, name, nameSize, anonymize);
            }
            default -> {
                // scalars
            }
        }
        if (anonymize) {
            return values.writeAnonymized(name, nameSize);
        }
        return switch (value.getKindCase()) {
            // JsonFormat fails for NaN and infinity, write them as strings instead
            case NUMBER_VALUE -> values.writeDouble(name, nameSize, value.getNumberValue());
            case STRING_VALUE -> values.writeString(name, nameSize, value.getStringValue());
            case BOOL_VALUE -> values.writeBoolean(name, nameSize, value.getBoolValue());
            default -> values.writeNull(name, nameSize); // null value or kind not set
        };
    }

    private boolean writeListValue(
            ListValue listValue, FilteredJsonValues values, SerializableString name, int nameSize, boolean anonymize) {
        if (!values.startArray(name, nameSize)) {
            return false;
        }
        boolean writing = true;
        for (Value value : listValue.getValuesList()) {
            if (!writeValue(value, values, null, 0, anonymize)) {
                writing = false;
                break;
            }
        }
        values.endArray();
        return writing;
    }

    private boolean writeAny(
            Any any, FilteredJsonValues values, SerializableString name, int nameSize, boolean anonymize)
            throws IOException {
        if (AnyTypeResolver.isEmpty(any)) {
            return writeEmptyObject(values, name, nameSize);
        }
        MessagePlan plan = anyTypeResolver.resolve(any.getTypeUrl());
        if (plan != null && plan.wellKnownType == null) {
            byte[] content = any.getValue().toByteArray();
            return writeMessage(content, 0, content.length, plan, values, any.getTypeUrl(), name, nameSize, anonymize);
        }
        // a well-known type, or an unresolved type: the type url and a value
        if (!values.startObject(name, nameSize)) {
            return false;
        }
        boolean writing;
        if (plan != null) {
            writing = writeTypeUrl(values, any.getTypeUrl(), anonymize)
                    && writeWellKnownAnyValue(any, plan.wellKnownType, values, anonymize);
        } else {
            writing = writeUnresolvedAnyFields(any, values, anonymize);
        }
        values.endObject();
        return writing;
    }

    private boolean writeWellKnownAnyValue(
            Any any, WellKnownType wellKnownType, FilteredJsonValues values, boolean anonymize) throws IOException {
        SerializableString name = FilteredJsonValues.VALUE_NAME;
        int nameSize = values.getNameSize(name);
        FilterType type = values.match(name, anonymize);
        if (type == FilterType.PRUNE) {
            return values.writePruned(name, nameSize);
        }
        // anonymized well-known values keep their structure
        byte[] content = any.getValue().toByteArray();
        return writeWellKnown(
                wellKnownType, content, 0, content.length, values, name, nameSize, type == FilterType.ANON);
    }

    private static boolean writeUnresolvedAnyFields(Any any, FilteredJsonValues values, boolean anonymize) {
        // paths can not match within an unresolved payload, so it is filtered if one could
        FilterType payloadType = null;
        if (!anonymize) {
            payloadType = values.matchUnresolvedAny();
        }
        if (!writeTypeUrl(values, any.getTypeUrl(), anonymize)) {
            return false;
        }
        SerializableString name = FilteredJsonValues.UNRESOLVED_VALUE_NAME;
        int nameSize = values.getNameSize(name);
        FilterType type = FilterType.strongest(values.match(name, anonymize), payloadType);
        if (type != null) {
            return values.writeFiltered(name, nameSize, type);
        }
        byte[] content = any.getValue().toByteArray();
        return values.writeBase64(name, nameSize, content, 0, content.length);
    }
}
