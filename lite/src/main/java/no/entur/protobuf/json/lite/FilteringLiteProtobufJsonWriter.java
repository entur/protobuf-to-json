package no.entur.protobuf.json.lite;

import com.fasterxml.jackson.core.JsonGenerator;
import com.google.protobuf.Any;
import com.google.protobuf.BoolValue;
import com.google.protobuf.ByteString;
import com.google.protobuf.BytesValue;
import com.google.protobuf.DoubleValue;
import com.google.protobuf.Duration;
import com.google.protobuf.FieldMask;
import com.google.protobuf.FloatValue;
import com.google.protobuf.Int32Value;
import com.google.protobuf.Int64Value;
import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.ListValue;
import com.google.protobuf.MessageLite;
import com.google.protobuf.MessageLiteOrBuilder;
import com.google.protobuf.StringValue;
import com.google.protobuf.Struct;
import com.google.protobuf.Timestamp;
import com.google.protobuf.UInt32Value;
import com.google.protobuf.UInt64Value;
import com.google.protobuf.Value;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import no.entur.protobuf.json.ProtobufJsonWriter;
import no.entur.protobuf.json.UnresolvedAny;
import no.entur.protobuf.json.filter.JsonFilter;
import no.entur.protobuf.json.filter.JsonTimes;
import no.entur.protobuf.json.path.FilterType;

/**
 * {@linkplain LiteProtobufJsonWriter} with filtering, like json-log-filter:
 * <ul>
 *     <li>anonymize paths: the structure is kept, but every scalar value is replaced</li>
 *     <li>prune paths: the whole value is replaced and not written. A field without presence is still read, to tell it
 *     apart from the default; a field with presence is not</li>
 *     <li>max string length: long strings are truncated, but not 64-bit integers, enum names, timestamps and durations</li>
 *     <li>max size: writing stops at the first value which does not fit, then the open objects and arrays are closed</li>
 * </ul>
 * Paths match the JSON field names, map keys and the {@code @type} key of google.protobuf.Any.
 * For a given message, the output is the same as filtering the output of {@linkplain LiteProtobufJsonWriter} afterwards,
 * with the rules of the json-log-filter Jackson filters.
 * <br><br>
 * The methods return false when writing stopped because of max size.
 */
public class FilteringLiteProtobufJsonWriter implements ProtobufJsonWriter<MessageLiteOrBuilder, JsonGenerator> {

    private final LiteMessagePlan.Plans plans = new LiteMessagePlan.Plans();
    private final Map<String, MessageLite> anyTypes;
    private final JsonFilter filter;
    private final UnresolvedAny unresolvedAny;

    protected FilteringLiteProtobufJsonWriter(Map<String, MessageLite> anyTypes, JsonFilter filter) {
        this(anyTypes, filter, UnresolvedAny.FAIL);
    }

    protected FilteringLiteProtobufJsonWriter(
            Map<String, MessageLite> anyTypes, JsonFilter filter, UnresolvedAny unresolvedAny) {
        this.anyTypes = anyTypes;
        this.filter = filter;
        this.unresolvedAny = Objects.requireNonNull(unresolvedAny, "unresolvedAny");
    }

    public JsonFilter getFilter() {
        return filter;
    }

    @Override
    public boolean write(MessageLiteOrBuilder messageOrBuilder, JsonGenerator generator) {
        MessageLite message = LiteProtobufJsonWriter.toMessage(messageOrBuilder);
        FilteredJsonValues values = new FilteredJsonValues(filter, generator);
        LiteMessagePlan plan = plans.get(message.getClass());
        try {
            if (plan.wellKnownType != null) {
                writeWellKnown(plan.wellKnownType, message, values, null, 0, false);
            } else {
                writeMessage(message, plan, values, null, null, 0, false);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return !values.isStopped();
    }

    @Override
    public String writeAsString(MessageLiteOrBuilder message) {
        return LiteProtobufJsonWriter.writeAsString(this, message);
    }

    private boolean writeMessage(
            Object message,
            LiteMessagePlan plan,
            FilteredJsonValues values,
            String typeUrl,
            Object name,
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
            writing = writeFields(message, plan, values, anonymize);
        }
        values.endObject();
        return writing;
    }

    private static boolean writeTypeUrl(FilteredJsonValues values, String typeUrl, boolean anonymize)
            throws IOException {
        FilterType type = values.getFilterType(LiteProtobufJsonWriter.TYPE_NAME, anonymize);
        int nameSize = values.getNameSize(LiteProtobufJsonWriter.TYPE_NAME);
        if (type != null) {
            return values.writeFiltered(LiteProtobufJsonWriter.TYPE_NAME, nameSize, type);
        }
        return values.writeString(LiteProtobufJsonWriter.TYPE_NAME, nameSize, typeUrl);
    }

    private boolean writeFields(Object message, LiteMessagePlan plan, FilteredJsonValues values, boolean anonymize)
            throws IOException {
        for (LiteFieldInfo field : plan.fields) {
            boolean writing;
            switch (field.kind) {
                case SINGULAR:
                    if (field.isEnum()) {
                        writing = writeSingularEnum(message, field, values, anonymize);
                    } else {
                        writing = writeSingular(message, field, values, anonymize);
                    }
                    break;
                case REPEATED:
                    writing = writeRepeated(message, field, values, anonymize);
                    break;
                default:
                    writing = writeMap(message, field, values, anonymize);
            }
            if (!writing) {
                return false;
            }
        }
        return true;
    }

    private static boolean writeSingularEnum(
            Object message, LiteFieldInfo field, FilteredJsonValues values, boolean anonymize) throws IOException {
        int number = 0;
        if (field.hasPresence()) {
            if (!LiteJsonValues.has(field.hazzer, message)) {
                return true;
            }
        } else {
            number = LiteProtobufJsonWriter.getEnumNumber(field, message);
            if (number == 0) {
                return true;
            }
        }
        FilterType type = values.getFilterType(field, anonymize);
        int nameSize = values.getNameSize(field);
        if (type != null) {
            return values.writeFiltered(field.name, nameSize, type);
        }
        if (field.valueType == LiteValueType.NULL_VALUE) {
            return values.writeNull(field.name, nameSize);
        }
        if (field.hasPresence()) {
            // not read yet
            number = LiteProtobufJsonWriter.getEnumNumber(field, message);
        }
        return values.writeEnum(field.name, nameSize, field.enumNames, number);
    }

    private boolean writeSingular(Object message, LiteFieldInfo field, FilteredJsonValues values, boolean anonymize)
            throws IOException {
        Object value = null;
        if (field.hasPresence()) {
            if (!LiteJsonValues.has(field.hazzer, message)) {
                return true;
            }
        } else {
            // read also if it is pruned or anonymized, to tell it apart from the default
            value = LiteJsonValues.invoke(field.getter, message);
            if (LiteProtobufJsonWriter.isDefault(field, value)) {
                return true;
            }
        }
        FilterType type = values.getFilterType(field, anonymize);
        int nameSize = values.getNameSize(field);
        if (type == FilterType.PRUNE) {
            return values.writePruned(field.name, nameSize);
        }
        boolean anonymizeValue = type == FilterType.ANON;
        if (anonymizeValue && !field.mayBeMessage()) {
            return values.writeAnonymized(field.name, nameSize);
        }
        if (value == null) {
            value = LiteJsonValues.invoke(field.getter, message);
        }
        return writeValue(values, field.valueType, value, field.enumNames, field.name, nameSize, anonymizeValue);
    }

    private boolean writeRepeated(Object message, LiteFieldInfo field, FilteredJsonValues values, boolean anonymize)
            throws IOException {
        List<?> elements = (List<?>) LiteJsonValues.invoke(field.getter, message);
        if (elements.isEmpty()) {
            return true;
        }
        FilterType type = values.getFilterType(field, anonymize);
        int nameSize = values.getNameSize(field);
        if (type == FilterType.PRUNE) {
            return values.writePruned(field.name, nameSize);
        }
        if (!values.startArray(field.name, nameSize)) {
            return false;
        }
        boolean writing = writeElements(field, elements, message, values, type == FilterType.ANON);
        values.endArray();
        return writing;
    }

    private boolean writeElements(
            LiteFieldInfo field, List<?> elements, Object message, FilteredJsonValues values, boolean anonymize)
            throws IOException {
        if (field.hasEnumNumbers()) {
            for (Object number : (List<?>) LiteJsonValues.invoke(field.valueGetter, message)) {
                if (!values.writeEnum(null, 0, field.enumNames, (Integer) number, anonymize)) {
                    return false;
                }
            }
            return true;
        }
        for (Object element : elements) {
            if (!writeValue(values, field.valueType, element, field.enumNames, null, 0, anonymize)) {
                return false;
            }
        }
        return true;
    }

    private boolean writeMap(Object message, LiteFieldInfo field, FilteredJsonValues values, boolean anonymize)
            throws IOException {
        Map<?, ?> map = (Map<?, ?>) LiteJsonValues.invoke(field.getter, message);
        if (map.isEmpty()) {
            return true;
        }
        FilterType type = values.getFilterType(field, anonymize);
        int nameSize = values.getNameSize(field);
        if (type == FilterType.PRUNE) {
            return values.writePruned(field.name, nameSize);
        }
        if (!values.startObject(field.name, nameSize)) {
            return false;
        }
        boolean writing;
        if (field.hasEnumNumbers()) {
            Map<?, ?> numbers = (Map<?, ?>) LiteJsonValues.invoke(field.valueGetter, message);
            writing = writeEnumEntries(field, numbers, values, type == FilterType.ANON);
        } else {
            writing = writeEntries(field, map, values, type == FilterType.ANON);
        }
        values.endObject();
        return writing;
    }

    private static boolean writeEnumEntries(
            LiteFieldInfo field, Map<?, ?> numbers, FilteredJsonValues values, boolean anonymize) throws IOException {
        for (Map.Entry<?, ?> entry : numbers.entrySet()) {
            String key = LiteJsonValues.toKey(entry.getKey());
            int nameSize = values.getNameSize(key);
            FilterType type = values.getFilterType(key, anonymize);
            boolean written;
            if (type != null) {
                written = values.writeFiltered(key, nameSize, type);
            } else {
                written = values.writeEnum(key, nameSize, field.enumNames, (Integer) entry.getValue());
            }
            if (!written) {
                return false;
            }
        }
        return true;
    }

    private boolean writeEntries(LiteFieldInfo field, Map<?, ?> map, FilteredJsonValues values, boolean anonymize)
            throws IOException {
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String key = LiteJsonValues.toKey(entry.getKey());
            int nameSize = values.getNameSize(key);
            FilterType type = values.getFilterType(key, anonymize);
            boolean written;
            if (type == FilterType.PRUNE) {
                written = values.writePruned(key, nameSize);
            } else {
                boolean anonymizeValue = type == FilterType.ANON;
                written = writeValue(
                        values, field.valueType, entry.getValue(), field.enumNames, key, nameSize, anonymizeValue);
            }
            if (!written) {
                return false;
            }
        }
        return true;
    }

    private boolean writeValue(
            FilteredJsonValues values,
            LiteValueType type,
            Object value,
            LiteEnumNames enumNames,
            Object name,
            int nameSize,
            boolean anonymize)
            throws IOException {
        if (type == LiteValueType.MESSAGE) {
            return writeMessageValue((MessageLite) value, values, name, nameSize, anonymize);
        }
        if (type == LiteValueType.DYNAMIC) {
            return writeValue(values, LiteValueType.ofValue(value), value, null, name, nameSize, anonymize);
        }
        if (anonymize) {
            return values.writeAnonymized(name, nameSize);
        }
        switch (type) {
            case INT:
                return values.writeNumber(name, nameSize, (int) (Integer) value);
            case LONG:
                return values.writeUntruncated(name, nameSize, Long.toString((Long) value));
            case FLOAT:
                return values.writeFloat(name, nameSize, (Float) value);
            case DOUBLE:
                return values.writeDouble(name, nameSize, (Double) value);
            case BOOL:
                return values.writeBoolean(name, nameSize, (Boolean) value);
            case STRING:
                return values.writeString(name, nameSize, (String) value);
            case BYTES:
                return values.writeBase64(name, nameSize, (ByteString) value);
            case ENUM:
                return values.writeEnum(
                        name, nameSize, plans.getEnumNames(enumNames, value), LiteEnumNames.getNumber(value));
            case NULL_VALUE:
                return values.writeNull(name, nameSize);
            default:
                throw new IllegalStateException("Unexpected value type " + type);
        }
    }

    private boolean writeMessageValue(
            MessageLite message, FilteredJsonValues values, Object name, int nameSize, boolean anonymize)
            throws IOException {
        LiteMessagePlan plan = plans.get(message.getClass());
        if (plan.wellKnownType != null) {
            return writeWellKnown(plan.wellKnownType, message, values, name, nameSize, anonymize);
        }
        return writeMessage(message, plan, values, null, name, nameSize, anonymize);
    }

    // ---- well-known types ----

    private boolean writeWellKnown(
            LiteWellKnownType type,
            MessageLite message,
            FilteredJsonValues values,
            Object name,
            int nameSize,
            boolean anonymize)
            throws IOException {
        switch (type) {
            case ANY:
                return writeAny((Any) message, values, name, nameSize, anonymize);
            case TIMESTAMP:
                return writeTimestamp((Timestamp) message, values, name, nameSize, anonymize);
            case DURATION:
                return writeDuration((Duration) message, values, name, nameSize, anonymize);
            case STRUCT:
                return writeStruct((Struct) message, values, name, nameSize, anonymize);
            case VALUE:
                return writeStructValue((Value) message, values, name, nameSize, anonymize);
            case LIST_VALUE:
                return writeListValue((ListValue) message, values, name, nameSize, anonymize);
            default:
                if (anonymize) {
                    return values.writeAnonymized(name, nameSize);
                }
                return writeWellKnownScalar(type, message, values, name, nameSize);
        }
    }

    private static boolean writeWellKnownScalar(
            LiteWellKnownType type, MessageLite message, FilteredJsonValues values, Object name, int nameSize)
            throws IOException {
        switch (type) {
            case FIELD_MASK:
                return values.writeString(
                        name, nameSize, LiteJsonValues.formatFieldMask(((FieldMask) message).getPathsList()));
            case BOOL_VALUE:
                return values.writeBoolean(name, nameSize, ((BoolValue) message).getValue());
            case INT32_VALUE:
                return values.writeNumber(name, nameSize, ((Int32Value) message).getValue());
            case UINT32_VALUE:
                return values.writeNumber(name, nameSize, Integer.toUnsignedLong(((UInt32Value) message).getValue()));
            case INT64_VALUE:
                return values.writeUntruncated(name, nameSize, Long.toString(((Int64Value) message).getValue()));
            case UINT64_VALUE:
                return values.writeUntruncated(
                        name, nameSize, Long.toUnsignedString(((UInt64Value) message).getValue()));
            case STRING_VALUE:
                return values.writeString(name, nameSize, ((StringValue) message).getValue());
            case BYTES_VALUE:
                return values.writeBase64(name, nameSize, ((BytesValue) message).getValue());
            case FLOAT_VALUE:
                return values.writeFloat(name, nameSize, ((FloatValue) message).getValue());
            case DOUBLE_VALUE:
                return values.writeDouble(name, nameSize, ((DoubleValue) message).getValue());
            default:
                throw new IllegalStateException("Unexpected well-known type " + type);
        }
    }

    private boolean writeTimestamp(
            Timestamp timestamp, FilteredJsonValues values, Object name, int nameSize, boolean anonymize)
            throws IOException {
        if (!JsonTimes.isValidTimestamp(timestamp.getSeconds(), timestamp.getNanos())) {
            // out of range; write the fields rather than fail (JsonFormat fails)
            return writeMessage(timestamp, plans.get(timestamp.getClass()), values, null, name, nameSize, anonymize);
        }
        if (anonymize) {
            return values.writeAnonymized(name, nameSize);
        }
        return values.writeUntruncated(
                name, nameSize, JsonTimes.formatTimestamp(timestamp.getSeconds(), timestamp.getNanos()));
    }

    private boolean writeDuration(
            Duration duration, FilteredJsonValues values, Object name, int nameSize, boolean anonymize)
            throws IOException {
        if (!JsonTimes.isValidDuration(duration.getSeconds(), duration.getNanos())) {
            // out of range; write the fields rather than fail (JsonFormat fails)
            return writeMessage(duration, plans.get(duration.getClass()), values, null, name, nameSize, anonymize);
        }
        if (anonymize) {
            return values.writeAnonymized(name, nameSize);
        }
        return values.writeUntruncated(
                name, nameSize, JsonTimes.formatDuration(duration.getSeconds(), duration.getNanos()));
    }

    private boolean writeStruct(Struct struct, FilteredJsonValues values, Object name, int nameSize, boolean anonymize)
            throws IOException {
        if (!values.startObject(name, nameSize)) {
            return false;
        }
        boolean writing = true;
        for (Map.Entry<String, Value> entry : struct.getFieldsMap().entrySet()) {
            String key = entry.getKey();
            int keyNameSize = values.getNameSize(key);
            FilterType type = values.getFilterType(key, anonymize);
            if (type == FilterType.PRUNE) {
                writing = values.writePruned(key, keyNameSize);
            } else {
                writing = writeStructValue(entry.getValue(), values, key, keyNameSize, type == FilterType.ANON);
            }
            if (!writing) {
                break;
            }
        }
        values.endObject();
        return writing;
    }

    private boolean writeStructValue(
            Value value, FilteredJsonValues values, Object name, int nameSize, boolean anonymize) throws IOException {
        switch (value.getKindCase()) {
            case STRUCT_VALUE:
                return writeStruct(value.getStructValue(), values, name, nameSize, anonymize);
            case LIST_VALUE:
                return writeListValue(value.getListValue(), values, name, nameSize, anonymize);
            default:
                if (anonymize) {
                    return values.writeAnonymized(name, nameSize);
                }
                return writeStructScalar(value, values, name, nameSize);
        }
    }

    private static boolean writeStructScalar(Value value, FilteredJsonValues values, Object name, int nameSize)
            throws IOException {
        switch (value.getKindCase()) {
            case NUMBER_VALUE:
                // JsonFormat fails for NaN and infinity, write them as strings instead
                return values.writeDouble(name, nameSize, value.getNumberValue());
            case STRING_VALUE:
                return values.writeString(name, nameSize, value.getStringValue());
            case BOOL_VALUE:
                return values.writeBoolean(name, nameSize, value.getBoolValue());
            default:
                // null value or kind not set
                return values.writeNull(name, nameSize);
        }
    }

    private boolean writeListValue(
            ListValue listValue, FilteredJsonValues values, Object name, int nameSize, boolean anonymize)
            throws IOException {
        if (!values.startArray(name, nameSize)) {
            return false;
        }
        boolean writing = true;
        for (Value value : listValue.getValuesList()) {
            if (!writeStructValue(value, values, null, 0, anonymize)) {
                writing = false;
                break;
            }
        }
        values.endArray();
        return writing;
    }

    private boolean writeAny(Any any, FilteredJsonValues values, Object name, int nameSize, boolean anonymize)
            throws IOException {
        String typeUrl = any.getTypeUrl();
        if (typeUrl.isEmpty() && any.getValue().isEmpty()) {
            if (!values.startObject(name, nameSize)) {
                return false;
            }
            values.endObject();
            return true;
        }
        MessageLite prototype = LiteProtobufJsonWriter.findType(anyTypes, typeUrl);
        if (prototype == null && unresolvedAny == UnresolvedAny.FAIL) {
            throw new InvalidProtocolBufferException("Cannot find type for url: " + typeUrl);
        }
        if (prototype == null) {
            return writeUnresolvedAny(any, values, name, nameSize, anonymize);
        }
        MessageLite content = LiteJsonValues.parse(prototype, any.getValue());
        LiteMessagePlan plan = plans.get(content.getClass());
        if (plan.wellKnownType == null) {
            return writeMessage(content, plan, values, typeUrl, name, nameSize, anonymize);
        }
        if (!values.startObject(name, nameSize)) {
            return false;
        }
        boolean writing = writeTypeUrl(values, typeUrl, anonymize)
                && writeAnyValue(plan.wellKnownType, content, values, anonymize);
        values.endObject();
        return writing;
    }

    /**
     * Write the value of a google.protobuf.Any with a well-known type.
     */
    private boolean writeAnyValue(
            LiteWellKnownType wellKnownType, MessageLite content, FilteredJsonValues values, boolean anonymize)
            throws IOException {
        String name = LiteProtobufJsonWriter.VALUE_NAME;
        FilterType type = values.getFilterType(name, anonymize);
        int nameSize = values.getNameSize(name);
        if (type == FilterType.PRUNE) {
            return values.writePruned(name, nameSize);
        }
        // anonymized well-known values keep their structure
        return writeWellKnown(wellKnownType, content, values, name, nameSize, type == FilterType.ANON);
    }

    private static boolean writeUnresolvedAny(
            Any any, FilteredJsonValues values, Object name, int nameSize, boolean anonymize) throws IOException {
        if (!values.startObject(name, nameSize)) {
            return false;
        }
        FilterType payloadType = null;
        if (!anonymize) {
            // paths can not match within an unresolved payload, so it is filtered if one could
            payloadType = values.matchUnresolvedAny();
        }
        boolean writing = writeTypeUrl(values, any.getTypeUrl(), anonymize)
                && writeUnresolvedValue(any, values, payloadType, anonymize);
        values.endObject();
        return writing;
    }

    private static boolean writeUnresolvedValue(
            Any any, FilteredJsonValues values, FilterType payloadType, boolean anonymize) throws IOException {
        String name = LiteProtobufJsonWriter.UNRESOLVED_VALUE_NAME;
        FilterType type = FilterType.strongest(values.getFilterType(name, anonymize), payloadType);
        int nameSize = values.getNameSize(name);
        if (type != null) {
            return values.writeFiltered(name, nameSize, type);
        }
        return values.writeBase64(name, nameSize, any.getValue());
    }
}
