package no.entur.protobuf.json.stream;

import com.google.protobuf.Message;
import java.io.IOException;
import no.entur.protobuf.json.path.FilterType;
import no.entur.protobuf.json.plan.FilteredJsonValues;
import no.entur.protobuf.json.plan.MessagePlan.FieldInfo;
import no.entur.protobuf.json.plan.MessagePlan.Plans;
import no.entur.protobuf.json.plan.WellKnownType;
import no.entur.protobuf.json.transcode.FilteringTranscodingProtobufJsonWriter;
import tools.jackson.core.SerializableString;
import tools.jackson.core.io.SerializedString;

/**
 * Writes values as JSON with filtering. Every value is first prepared (see {@linkplain #prepare(FieldInfo)}), which matches paths and
 * starts the array or object of a repeated or map field, then written, anonymized, pruned or skipped. Pruned messages are not
 * serialized. Scalar values are received from the serializer and then discarded.
 * <br><br>
 * Once max size is reached, {@linkplain FilteredJsonValues} writes nothing more but closing brackets, while the fields are still
 * tracked so that the open arrays and objects are closed.
 */
final class FilteringCodedOutputStreamJsonSink extends AbstractJsonSink {

    /**
     * What to do with a value.
     */
    private enum Action {
        SKIP,
        WRITE,
        ANONYMIZE,
        PRUNE
    }

    private final FilteringTranscodingProtobufJsonWriter transcoder;
    private final FilteredJsonValues values;

    // name of the prepared value; null for the root and for array elements
    private SerializableString name;
    private int nameSize;

    FilteringCodedOutputStreamJsonSink(
            Plans plans, FilteringTranscodingProtobufJsonWriter transcoder, FilteredJsonValues values) {
        super(plans);
        this.transcoder = transcoder;
        this.values = values;
    }

    // ---- filtering ----

    /**
     * Prepare writing a value of a field of the current message.
     *
     * @return what to do with the value; the name to write it with is in {@linkplain #name}
     */
    private Action prepare(FieldInfo field) {
        if (field.repeated) {
            name = null;
            nameSize = 0;
            return toElementAction(startContainer(frame, field));
        }
        name = field.name;
        nameSize = values.getNameSize(field);
        if (frame.anonymize) {
            return Action.ANONYMIZE;
        }
        return toAction(values.match(field));
    }

    /**
     * Prepare writing the value of the current map entry.
     *
     * @return what to do with the value; the name to write it with is in {@linkplain #name}
     */
    private Action prepareEntry() {
        String key = takeNewKey();
        if (key == null) {
            return Action.SKIP;
        }
        Action action = toElementAction(startContainer(getEntryParent(), frame.entry));
        if (action == Action.SKIP) {
            return Action.SKIP;
        }
        name = new SerializedString(key);
        nameSize = values.getNameSize(name);
        if (action == Action.ANONYMIZE) {
            return Action.ANONYMIZE;
        }
        return toAction(values.match(key));
    }

    /**
     * What to do with an array element or a map entry, by the state of the array or object.
     */
    private static Action toElementAction(ContainerState state) {
        if (state == ContainerState.STARTED) {
            return Action.WRITE;
        }
        if (state == ContainerState.ANONYMIZED) {
            return Action.ANONYMIZE;
        }
        return Action.SKIP;
    }

    private static Action toAction(FilterType type) {
        if (type == null) {
            return Action.WRITE;
        }
        if (type == FilterType.PRUNE) {
            return Action.PRUNE;
        }
        return Action.ANONYMIZE;
    }

    /**
     * Start the array or object of a repeated or map field, when its first value is written.
     *
     * @param parent the message with the field
     * @return new state; not started if writing stopped
     */
    private ContainerState startContainer(Frame parent, FieldInfo field) {
        if (parent.containerState == ContainerState.NOT_STARTED) {
            parent.containerState = startContainer(field, parent.anonymize);
        }
        return parent.containerState;
    }

    private ContainerState startContainer(FieldInfo field, boolean anonymize) {
        Action action = Action.ANONYMIZE;
        if (!anonymize) {
            action = toAction(values.match(field));
        }
        int size = values.getNameSize(field);
        if (action == Action.PRUNE) {
            if (values.writePruned(field.name, size)) {
                return ContainerState.PRUNED;
            }
            return ContainerState.NOT_STARTED;
        }
        if (!startArrayOrObject(field, size)) {
            return ContainerState.NOT_STARTED;
        }
        if (action == Action.ANONYMIZE) {
            return ContainerState.ANONYMIZED;
        }
        return ContainerState.STARTED;
    }

    private boolean startArrayOrObject(FieldInfo field, int size) {
        if (field.map) {
            return values.startObject(field.name, size);
        }
        return values.startArray(field.name, size);
    }

    /**
     * Write a scalar value if it is anonymized or pruned.
     *
     * @return true if the value should be written as is
     */
    private boolean applyToScalar(Action action) {
        switch (action) {
            case WRITE:
                return true;
            case ANONYMIZE:
                values.writeAnonymized(name, nameSize);
                return false;
            case PRUNE:
                values.writePruned(name, nameSize);
                return false;
            default:
                return false;
        }
    }

    /**
     * Write a message if it is pruned.
     *
     * @return true if the message should be written, possibly with anonymized values
     */
    private boolean applyToMessage(Action action) {
        anonymizeMessage = action == Action.ANONYMIZE;
        if (action == Action.PRUNE) {
            values.writePruned(name, nameSize);
            return false;
        }
        return action != Action.SKIP;
    }

    // ---- JSON output ----

    @Override
    boolean startValue(FieldInfo field) {
        return applyToScalar(prepare(field));
    }

    @Override
    boolean startMessageValue(FieldInfo field) {
        return applyToMessage(prepare(field));
    }

    @Override
    boolean startEntryValue() {
        return applyToScalar(prepareEntry());
    }

    @Override
    boolean startEntryMessageValue() {
        return applyToMessage(prepareEntry());
    }

    @Override
    void endContainer(FieldInfo field, ContainerState state) {
        if (toElementAction(state) == Action.SKIP) {
            // not started, or pruned
            return;
        }
        if (field.map) {
            values.endObject();
        } else {
            values.endArray();
        }
    }

    @Override
    boolean startObject() {
        return values.startObject(name, nameSize);
    }

    @Override
    void endObject() {
        values.endObject();
    }

    @Override
    void writeDefaultEntry(FieldInfo valueField) throws IOException {
        // the default value can be a message, so anonymize it like one
        if (applyToMessage(prepareEntry())) {
            transcoder.writeDefault(valueField, values, name, nameSize, anonymizeMessage);
        }
    }

    @Override
    void writeVarintValue(FieldInfo field, long value) {
        values.writeVarint(name, nameSize, field, value);
    }

    @Override
    void writeFixed32Value(FieldInfo field, int value) {
        values.writeFixed32(name, nameSize, field, value);
    }

    @Override
    void writeFixed64Value(FieldInfo field, long value) {
        values.writeFixed64(name, nameSize, field, value);
    }

    @Override
    void writeStringValue(String value) {
        values.writeString(name, nameSize, value);
    }

    @Override
    void writeUtf8Value(FieldInfo field, byte[] bytes) {
        values.writeUtf8(name, nameSize, field.validateUtf8, bytes, 0, bytes.length);
    }

    @Override
    void writeBase64Value(byte[] bytes) {
        values.writeBase64(name, nameSize, bytes, 0, bytes.length);
    }

    @Override
    void writeWellKnownValue(WellKnownType type, Message message) throws IOException {
        transcoder.writeWellKnown(type, message, values, name, nameSize, anonymizeMessage);
    }

    @Override
    void writeWellKnownValue(WellKnownType type, byte[] bytes) throws IOException {
        transcoder.writeWellKnown(type, bytes, 0, bytes.length, values, name, nameSize, anonymizeMessage);
    }
}
