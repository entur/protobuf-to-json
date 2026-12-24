package no.entur.protobuf.json.transcode;

import com.google.protobuf.Any;
import com.google.protobuf.Descriptors.Descriptor;
import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.util.JsonFormat;
import no.entur.protobuf.json.UnresolvedAny;
import no.entur.protobuf.json.plan.MessagePlan;
import no.entur.protobuf.json.plan.MessagePlan.Plans;
import no.entur.protobuf.json.plan.WellKnownType;

import java.util.Objects;

/**
 * Finds the message types of google.protobuf.Any values.
 */

final class AnyTypeResolver {

    private final Plans plans;
    private final JsonFormat.TypeRegistry typeRegistry;
    private final UnresolvedAny unresolvedAny;

    AnyTypeResolver(Plans plans, JsonFormat.TypeRegistry typeRegistry, UnresolvedAny unresolvedAny) {
        this.plans = plans;
        this.typeRegistry = typeRegistry;
        this.unresolvedAny = Objects.requireNonNull(unresolvedAny, "unresolvedAny");
    }

    static boolean isEmpty(Any any) {
        return any.getTypeUrl().isEmpty() && any.getValue().isEmpty();
    }

    /**
     * @param typeUrl type url, e.g. type.googleapis.com/google.protobuf.Duration
     * @return plan of the type, or null if the type is not registered
     * @throws InvalidProtocolBufferException if the type url is invalid, or if the type is not registered and that should fail
     */

    MessagePlan resolve(String typeUrl) throws InvalidProtocolBufferException {
        String typeName = getTypeName(typeUrl);
        Descriptor descriptor = typeRegistry.find(typeName);
        if (descriptor == null) {
            if (unresolvedAny == UnresolvedAny.FAIL) {
                throw new InvalidProtocolBufferException("Cannot find type for url: " + typeUrl);
            }
            // as the lite writer, which always knows the well-known types; JsonFormat fails if they are not registered
            descriptor = WellKnownType.findDescriptor(typeName);
        }
        if (descriptor == null) {
            return null;
        }
        return plans.get(descriptor);
    }

    /**
     * Type name of a type url, the same as JsonFormat: the last part, ignoring trailing slashes.
     *
     * @param typeUrl type url, e.g. type.googleapis.com/google.protobuf.Duration
     * @return type name, e.g. google.protobuf.Duration
     * @throws InvalidProtocolBufferException if the type url has no slash, other than trailing slashes
     */

    private static String getTypeName(String typeUrl) throws InvalidProtocolBufferException {
        // JsonFormat splits on slashes, which drops trailing empty parts
        int end = typeUrl.length();
        while (end > 0 && typeUrl.charAt(end - 1) == '/') {
            end--;
        }
        int index = typeUrl.lastIndexOf('/', end - 1);
        if (index == -1) {
            throw new InvalidProtocolBufferException("Invalid type url found: " + typeUrl);
        }
        return typeUrl.substring(index + 1, end);
    }
}
