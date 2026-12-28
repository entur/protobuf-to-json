package no.entur.protobuf.json.transcode;

import com.google.protobuf.ByteString;
import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.Descriptors.OneofDescriptor;
import com.google.protobuf.DynamicMessage;
import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.WireFormat;
import java.io.IOException;
import no.entur.protobuf.json.plan.MessagePlan;
import no.entur.protobuf.json.plan.MessagePlan.FieldInfo;

/**
 * The content of a google.protobuf.Any, which protobuf has not parsed, so that it can be damaged, or have its fields in another
 * order than protobuf's own Java implementation writes them in.
 * <br><br>
 * It is checked before any of it is written: the writers pass strings and bytes on to the generator as they read them, so a
 * wrong length could otherwise write another field under a name which the filters do not match.
 */
final class AnyContent {

    /** the limit of protobuf when it parses a message */
    private static final int MAX_DEPTH = 100;

    private AnyContent() {}

    /**
     * @param value the content
     * @param plan  its type
     * @return the content as the writers expect it: valid, with the fields in field number order, the key of each map entry
     * before its value, and at most one field of each oneof
     * @throws InvalidProtocolBufferException if the content cannot be parsed
     */
    static byte[] read(ByteString value, MessagePlan plan) throws IOException {
        byte[] content = value.toByteArray();
        WireInput input = new WireInput(content, 0, content.length);
        boolean ordered = checkFields(input, plan, 0);
        input.checkEndOfMessage();
        if (ordered) {
            return content;
        }
        // like protobuf: the last value of a field wins, messages are merged and repeated fields are joined
        return DynamicMessage.newBuilder(plan.descriptor)
                .mergeFrom(content)
                .buildPartial()
                .toByteArray();
    }

    /**
     * Check fields until the end of the input (or the current limit), or until an end group tag.
     *
     * @return true if they are in order, and there is at most one of each oneof
     */
    private static boolean checkFields(WireInput input, MessagePlan plan, int depth) throws IOException {
        if (depth > MAX_DEPTH) {
            throw new InvalidProtocolBufferException("Messages are nested more than " + MAX_DEPTH + " levels deep");
        }
        boolean ordered = true;
        int highestNumber = 0;
        int previousNumber = 0;
        long oneofs = 0;
        for (int tag = input.readTag(); !WireInput.isEndOfFields(tag); tag = input.readTag()) {
            int number = WireFormat.getTagFieldNumber(tag);
            FieldInfo field = plan.getField(number);
            if (field == null) {
                input.skipField(tag);
            } else {
                boolean nextElement = field.repeated && number == previousNumber;
                if (number <= highestNumber && !nextElement) {
                    ordered = false;
                }
                highestNumber = Math.max(highestNumber, number);
                long oneof = getOneofBit(field);
                if ((oneofs & oneof) != 0) {
                    ordered = false;
                }
                oneofs |= oneof;
                if (!checkField(input, tag, field, depth)) {
                    ordered = false;
                }
            }
            previousNumber = number;
        }
        return ordered;
    }

    /**
     * @return a bit for the oneof of a field, or 0 if it is not in one. If there are more oneofs than bits, some share a bit, so
     * that fields can be brought in order without need.
     */
    private static long getOneofBit(FieldInfo field) {
        OneofDescriptor oneof = field.descriptor.getRealContainingOneof();
        if (oneof == null) {
            return 0;
        }
        return 1L << oneof.getIndex() % Long.SIZE;
    }

    /**
     * @return true if the fields within the field, if any, are in order
     */
    private static boolean checkField(WireInput input, int tag, FieldInfo field, int depth) throws IOException {
        if (!field.accepts(WireFormat.getTagWireType(tag))) {
            input.skipField(tag);
            return true;
        }
        if (field.type == FieldDescriptor.Type.MESSAGE) {
            // also map entries, whose key and value are fields
            int limit = input.pushLimit(input.readLength());
            boolean ordered = checkFields(input, field.getMessagePlan(), depth + 1);
            input.checkEndOfMessage();
            input.popLimit(limit);
            return ordered;
        }
        if (field.type == FieldDescriptor.Type.GROUP) {
            boolean ordered = checkFields(input, field.getMessagePlan(), depth + 1);
            input.checkEndOfGroup(field);
            return ordered;
        }
        checkScalars(input, tag, field);
        return true;
    }

    private static void checkScalars(WireInput input, int tag, FieldInfo field) throws IOException {
        if (WireInput.isPacked(tag, field)) {
            int limit = input.pushLimit(input.readLength());
            while (input.hasBytesUntilLimit()) {
                input.skipScalar(field);
            }
            input.popLimit(limit);
        } else if (field.type == FieldDescriptor.Type.STRING) {
            input.skipString(field);
        } else {
            input.skipScalar(field);
        }
    }
}
