package no.entur.protobuf.json.stream;

import com.google.protobuf.ByteString;
import com.google.protobuf.CodedOutputStream;
import com.google.protobuf.Message;
import com.google.protobuf.MessageLite;
import com.google.protobuf.TextFormat;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

/**
 * Records the calls protobuf makes to a {@linkplain CodedOutputStream} when writing a message, one line per call. The calls for a
 * message written with writeMessage are indented.
 */
final class CallRecorder {

    private final List<String> calls = new ArrayList<>();
    private final CodedOutputStream output;
    private String indent = "";

    private CallRecorder() {
        CodedOutputStreamSink sink = (CodedOutputStreamSink) Proxy.newProxyInstance(
                CallRecorder.class.getClassLoader(),
                new Class<?>[] {CodedOutputStreamSink.class},
                (proxy, method, arguments) -> record(method, arguments));
        this.output = JsonCodedOutputStreamFactory.create(sink);
    }

    static List<String> record(Message message) throws IOException {
        CallRecorder recorder = new CallRecorder();
        message.writeTo(recorder.output);
        return recorder.calls;
    }

    private Object record(Method method, Object[] arguments) throws IOException {
        List<String> values = new ArrayList<>();
        MessageLite nested = null;
        for (Object argument : arguments) {
            values.add(toText(argument));
            if (argument instanceof MessageLite message) {
                nested = message;
            }
        }
        calls.add(indent + method.getName() + "(" + String.join(", ", values) + ")");
        if (nested != null) {
            recordNested(nested);
        }
        return null;
    }

    private void recordNested(MessageLite message) throws IOException {
        String outerIndent = indent;
        indent = outerIndent + "    ";
        message.writeTo(output);
        indent = outerIndent;
    }

    private static String toText(Object argument) {
        if (argument instanceof Message message) {
            return message.getDescriptorForType().getName();
        }
        if (argument instanceof MessageLite) {
            return "message";
        }
        if (argument instanceof ByteString bytes) {
            return "bytes " + TextFormat.escapeBytes(bytes);
        }
        if (argument instanceof String text) {
            return "\"" + TextFormat.escapeBytes(ByteString.copyFromUtf8(text)) + "\"";
        }
        return String.valueOf(argument);
    }
}
