package no.entur.protobuf.json.stream;

import com.google.protobuf.CodedOutputStream;
import com.google.protobuf.Descriptors.Descriptor;
import com.google.protobuf.Message;
import java.io.IOException;
import java.lang.reflect.Proxy;

/**
 * A message which writes itself with the given calls, to test ways of writing which the current protobuf version does not use.
 */
final class ScriptedMessage {

    interface Script {
        void writeTo(CodedOutputStream output) throws IOException;
    }

    private ScriptedMessage() {}

    static Message create(Descriptor type, Script script) {
        return (Message) Proxy.newProxyInstance(
                ScriptedMessage.class.getClassLoader(), new Class<?>[] {Message.class}, (proxy, method, arguments) -> {
                    switch (method.getName()) {
                        case "getDescriptorForType":
                            return type;
                        case "writeTo":
                            script.writeTo((CodedOutputStream) arguments[0]);
                            return null;
                        case "toString":
                            return "scripted " + type.getFullName();
                        default:
                            throw new UnsupportedOperationException(method.getName());
                    }
                });
    }
}
