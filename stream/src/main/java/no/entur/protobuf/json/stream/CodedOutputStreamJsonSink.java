package no.entur.protobuf.json.stream;

import com.google.protobuf.Message;
import no.entur.protobuf.json.plan.JsonValues;
import no.entur.protobuf.json.plan.MessagePlan.FieldInfo;
import no.entur.protobuf.json.plan.MessagePlan.Plans;
import no.entur.protobuf.json.plan.WellKnownType;
import no.entur.protobuf.json.transcode.TranscodingProtobufJsonWriter;
import tools.jackson.core.JsonGenerator;

import java.io.IOException;

/**
 * Writes all values as JSON, without filtering.
 */

final class CodedOutputStreamJsonSink extends AbstractJsonSink {

    private final TranscodingProtobufJsonWriter transcoder;
    private final JsonGenerator generator;

    CodedOutputStreamJsonSink(Plans plans, TranscodingProtobufJsonWriter transcoder, JsonGenerator generator) {
        super(plans);
        this.transcoder = transcoder;
        this.generator = generator;
    }

    @Override
    boolean startValue(FieldInfo field) {
        if (field.repeated) {
            startContainer(frame, field);
        } else {
            generator.writeName(field.name);
        }
        return true;
    }

    @Override
    boolean startMessageValue(FieldInfo field) {
        return startValue(field);
    }

    @Override
    boolean startEntryValue() {
        String key = takeNewKey();
        if (key == null) {
            return false;
        }
        startContainer(getEntryParent(), frame.entry);
        generator.writeName(key);
        return true;
    }

    @Override
    boolean startEntryMessageValue() {
        return startEntryValue();
    }

    private void startContainer(Frame parent, FieldInfo field) {
        if (parent.containerState != ContainerState.NOT_STARTED) {
            return;
        }
        generator.writeName(field.name);
        if (field.map) {
            generator.writeStartObject();
        } else {
            generator.writeStartArray();
        }
        parent.containerState = ContainerState.STARTED;
    }

    @Override
    void endContainer(FieldInfo field, ContainerState state) {
        if (state == ContainerState.NOT_STARTED) {
            return;
        }
        if (field.map) {
            generator.writeEndObject();
        } else {
            generator.writeEndArray();
        }
    }

    @Override
    boolean startObject() {
        generator.writeStartObject();
        return true;
    }

    @Override
    void endObject() {
        generator.writeEndObject();
    }

    @Override
    void writeDefaultEntry(FieldInfo valueField) throws IOException {
        if (startEntryValue()) {
            transcoder.writeDefault(valueField, generator);
        }
    }

    @Override
    void writeVarintValue(FieldInfo field, long value) {
        JsonValues.writeVarint(generator, field, value);
    }

    @Override
    void writeFixed32Value(FieldInfo field, int value) {
        JsonValues.writeFixed32(generator, field, value);
    }

    @Override
    void writeFixed64Value(FieldInfo field, long value) {
        JsonValues.writeFixed64(generator, field, value);
    }

    @Override
    void writeStringValue(String value) {
        JsonValues.writeString(generator, value);
    }

    @Override
    void writeUtf8Value(FieldInfo field, byte[] bytes) {
        JsonValues.writeUtf8(generator, field, bytes, 0, bytes.length);
    }

    @Override
    void writeBase64Value(byte[] bytes) {
        JsonValues.writeBase64(generator, bytes, 0, bytes.length);
    }

    @Override
    void writeWellKnownValue(WellKnownType type, Message message) throws IOException {
        transcoder.writeWellKnown(type, message, generator);
    }

    @Override
    void writeWellKnownValue(WellKnownType type, byte[] bytes) throws IOException {
        transcoder.writeWellKnown(type, bytes, 0, bytes.length, generator);
    }
}
