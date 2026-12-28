package no.entur.protobuf.json.accessor;

import com.google.protobuf.Any;
import com.google.protobuf.BoolValue;
import com.google.protobuf.ByteString;
import com.google.protobuf.BytesValue;
import com.google.protobuf.Descriptors.Descriptor;
import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.DoubleValue;
import com.google.protobuf.Duration;
import com.google.protobuf.DynamicMessage;
import com.google.protobuf.FieldMask;
import com.google.protobuf.FloatValue;
import com.google.protobuf.Int32Value;
import com.google.protobuf.Int64Value;
import com.google.protobuf.Internal;
import com.google.protobuf.ListValue;
import com.google.protobuf.Message;
import com.google.protobuf.StringValue;
import com.google.protobuf.Struct;
import com.google.protobuf.Timestamp;
import com.google.protobuf.UInt32Value;
import com.google.protobuf.UInt64Value;
import com.google.protobuf.Value;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import no.entur.protobuf.json.plan.MessagePlan;
import no.entur.protobuf.json.plan.MessagePlan.FieldInfo;
import no.entur.protobuf.json.plan.WellKnownType;

/**
 * The accessors of a generated message class, per field, in field number order. They are found by the names protoc gives them
 * (following the rules of protoc's Java code generator, BSD-3-Clause), and verified with reflection.
 */
final class MessageAccessors {

    /**
     * How a single value is read and written.
     */
    enum Kind {
        INT32(int.class),
        UINT32(int.class),
        INT64(long.class),
        UINT64(long.class),
        BOOL(boolean.class),
        FLOAT(float.class),
        DOUBLE(double.class),
        STRING(String.class),
        BYTES(ByteString.class),
        /** open enum, read as its number with getXValue() */
        ENUM(int.class),
        /** closed enum, read as the enum constant */
        CLOSED_ENUM(null),
        MESSAGE(null),
        WELL_KNOWN(null);

        /** type of a single value, if the same for all fields of this kind */
        final Class<?> type;

        Kind(Class<?> type) {
            this.type = type;
        }

        static Kind of(FieldInfo field) {
            return switch (field.type) {
                case INT32, SINT32, SFIXED32 -> INT32;
                case UINT32, FIXED32 -> UINT32;
                case INT64, SINT64, SFIXED64 -> INT64;
                case UINT64, FIXED64 -> UINT64;
                case BOOL -> BOOL;
                case FLOAT -> FLOAT;
                case DOUBLE -> DOUBLE;
                case STRING -> STRING;
                case BYTES -> BYTES;
                case ENUM -> ofEnum(field);
                case MESSAGE, GROUP -> ofMessage(field);
            };
        }

        private static Kind ofEnum(FieldInfo field) {
            if (field.closedEnum) {
                return CLOSED_ENUM;
            }
            return ENUM;
        }

        private static Kind ofMessage(FieldInfo field) {
            if (WellKnownType.of(field.descriptor.getMessageType()) != null) {
                return WELL_KNOWN;
            }
            return MESSAGE;
        }
    }

    /**
     * Classes of the well-known types, which are written by {@linkplain AccessorJsonValues}.
     */
    private static final Map<WellKnownType, Class<? extends Message>> WELL_KNOWN_TYPES = Map.ofEntries(
            Map.entry(WellKnownType.ANY, Any.class),
            Map.entry(WellKnownType.TIMESTAMP, Timestamp.class),
            Map.entry(WellKnownType.DURATION, Duration.class),
            Map.entry(WellKnownType.FIELD_MASK, FieldMask.class),
            Map.entry(WellKnownType.STRUCT, Struct.class),
            Map.entry(WellKnownType.VALUE, Value.class),
            Map.entry(WellKnownType.LIST_VALUE, ListValue.class),
            Map.entry(WellKnownType.BOOL_VALUE, BoolValue.class),
            Map.entry(WellKnownType.INT32_VALUE, Int32Value.class),
            Map.entry(WellKnownType.UINT32_VALUE, UInt32Value.class),
            Map.entry(WellKnownType.INT64_VALUE, Int64Value.class),
            Map.entry(WellKnownType.UINT64_VALUE, UInt64Value.class),
            Map.entry(WellKnownType.STRING_VALUE, StringValue.class),
            Map.entry(WellKnownType.BYTES_VALUE, BytesValue.class),
            Map.entry(WellKnownType.FLOAT_VALUE, FloatValue.class),
            Map.entry(WellKnownType.DOUBLE_VALUE, DoubleValue.class));

    /**
     * Accessor names which would collide with methods of the base classes, so protoc appends an underscore.
     */
    private static final Set<String> FORBIDDEN_NAMES = Set.of(
            "Class",
            "DefaultInstanceForType",
            "ParserForType",
            "SerializedSize",
            "AllFields",
            "DescriptorForType",
            "InitializationErrorString",
            "UnknownFields",
            "CachedSize");

    static final class Field {

        final FieldInfo info;
        /** of a single value, for map fields of the map value */
        final Kind kind;

        final WellKnownType wellKnownType;
        /** of a single value: primitive, String, ByteString, the enum class or the message class */
        final Class<?> type;

        /** singular fields with presence; null for implicit presence */
        final Method has;
        /** singular: getX() or getXValue(); repeated: getX(int) or getXValue(int); map: getXMap() or getXValueMap() */
        final Method get;
        /** repeated and map fields: getXCount() */
        final Method count;

        /** map fields: kind of the key */
        final Kind keyKind;

        Field(FieldInfo info, Kind kind, Class<?> type, Method has, Method get, Method count, Kind keyKind) {
            this.info = info;
            this.kind = kind;
            this.wellKnownType = getWellKnownType(info, kind);
            this.type = type;
            this.has = has;
            this.get = get;
            this.count = count;
            this.keyKind = keyKind;
        }

        private static WellKnownType getWellKnownType(FieldInfo info, Kind kind) {
            if (kind != Kind.WELL_KNOWN) {
                return null;
            }
            FieldInfo valueField = info;
            if (info.map) {
                valueField = info.mapValue;
            }
            return WellKnownType.of(valueField.descriptor.getMessageType());
        }

        /**
         * @return true for repeated fields other than map fields
         */
        boolean isRepeated() {
            return info.repeated && !info.map;
        }

        boolean isMap() {
            return info.map;
        }
    }

    final Class<? extends Message> type;
    final MessagePlan plan;
    final List<Field> fields;

    private MessageAccessors(Class<? extends Message> type, MessagePlan plan, List<Field> fields) {
        this.type = type;
        this.plan = plan;
        this.fields = fields;
    }

    /**
     * Find the accessors of a generated message class.
     *
     * @param type  message class
     * @param plans plans
     * @return accessors
     * @throws IllegalArgumentException if the class is not a generated message class, or an accessor is not found
     */
    static MessageAccessors of(Class<? extends Message> type, MessagePlan.Plans plans) {
        if (!isGeneratedMessageClass(type)) {
            throw new IllegalArgumentException(type.getName() + " is not a generated message class");
        }
        Descriptor descriptor = getDescriptor(type);
        MessagePlan plan = plans.get(descriptor);

        List<FieldDescriptor> descriptors = descriptor.getFields();
        String[] names = findAccessorNames(getMethodNames(type), descriptors);

        List<Field> fields = new ArrayList<>(descriptors.size());
        for (int i = 0; i < descriptors.size(); i++) {
            FieldInfo info = plan.getField(descriptors.get(i).getNumber());
            fields.add(getField(type, info, names[i]));
        }
        fields.sort(Comparator.comparingInt(field -> field.info.number));
        return new MessageAccessors(type, plan, List.copyOf(fields));
    }

    private static Set<String> getMethodNames(Class<?> type) {
        Set<String> names = new HashSet<>();
        for (Method method : type.getMethods()) {
            names.add(method.getName());
        }
        return names;
    }

    static String[] findAccessorNames(Set<String> methodNames, List<FieldDescriptor> fields) {
        String[] names = getAccessorNames(fields, true);
        if (hasGetters(methodNames, names)) {
            return names;
        }
        // generated by protoc 4.29 or older
        return getAccessorNames(fields, false);
    }

    /**
     * @return true if each field has a getter of its own. With the wrong names, two fields can end up with the same getter: code
     * with its number 1 appended, and a field code1.
     */
    private static boolean hasGetters(Set<String> methodNames, String[] accessorNames) {
        Set<String> getters = new HashSet<>();
        for (String accessorName : accessorNames) {
            String getter = "get" + accessorName;
            boolean first = getters.add(getter);
            if (!first || !methodNames.contains(getter)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isGeneratedMessageClass(Class<? extends Message> type) {
        int modifiers = type.getModifiers();
        return type != DynamicMessage.class && Modifier.isPublic(modifiers) && Modifier.isFinal(modifiers);
    }

    private static Descriptor getDescriptor(Class<? extends Message> type) {
        try {
            Method method = type.getMethod("getDescriptor");
            if (Modifier.isStatic(method.getModifiers()) && method.getReturnType() == Descriptor.class) {
                return (Descriptor) method.invoke(null);
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalArgumentException(type.getName() + " is not a generated message class", e);
        }
        throw new IllegalArgumentException(type.getName() + " is not a generated message class");
    }

    private static Field getField(Class<? extends Message> type, FieldInfo info, String name) {
        if (info.map) {
            return getMapField(type, info, name);
        }
        if (info.repeated) {
            return getRepeatedField(type, info, name);
        }
        return getSingularField(type, info, name);
    }

    private static Field getSingularField(Class<? extends Message> type, FieldInfo info, String name) {
        Kind kind = Kind.of(info);
        Method get = getMethod(type, getGetterName(name, kind), getValueType(type, info, kind, name));
        Method has = null;
        if (info.descriptor.hasPresence()) {
            has = getMethod(type, "has" + name, boolean.class);
        }
        return new Field(info, kind, get.getReturnType(), has, get, null, null);
    }

    private static Field getRepeatedField(Class<? extends Message> type, FieldInfo info, String name) {
        Kind kind = Kind.of(info);
        Method get = getMethod(type, getGetterName(name, kind), getValueType(type, info, kind, name), int.class);
        Method count = getMethod(type, "get" + name + "Count", int.class);
        return new Field(info, kind, get.getReturnType(), null, get, count, null);
    }

    private static Field getMapField(Class<? extends Message> type, FieldInfo info, String name) {
        Kind keyKind = Kind.of(info.mapKey);
        Kind valueKind = Kind.of(info.mapValue);
        Method get = getMethod(type, getGetterName(name, valueKind) + "Map", Map.class);
        Method count = getMethod(type, "get" + name + "Count", int.class);
        return new Field(info, valueKind, getMapValueType(get, info.mapValue, valueKind), null, get, count, keyKind);
    }

    private static String getGetterName(String name, Kind kind) {
        if (kind == Kind.ENUM) {
            // reads the number, which might be unknown
            return "get" + name + "Value";
        }
        return "get" + name;
    }

    /**
     * @return the type of a single value
     */
    private static Class<?> getValueType(Class<? extends Message> type, FieldInfo info, Kind kind, String name) {
        if (kind.type != null) {
            return kind.type;
        }
        // the class of the message or enum, as returned by the getter
        Class<?> valueType;
        try {
            Method getter;
            if (info.repeated) {
                getter = type.getMethod("get" + name, int.class);
            } else {
                getter = type.getMethod("get" + name);
            }
            valueType = getter.getReturnType();
        } catch (NoSuchMethodException e) {
            throw new IllegalArgumentException(
                    "No accessor for field " + info.descriptor.getFullName() + " in " + type.getName(), e);
        }
        checkValueType(valueType, info, kind);
        return valueType;
    }

    private static Class<?> getMapValueType(Method get, FieldInfo value, Kind kind) {
        if (kind.type != null) {
            return kind.type;
        }
        // e.g. Map<String, NestedMessage>
        Type returnType = get.getGenericReturnType();
        if (returnType instanceof ParameterizedType mapType
                && mapType.getActualTypeArguments()[1] instanceof Class<?> valueType) {
            checkValueType(valueType, value, kind);
            return valueType;
        }
        throw new IllegalArgumentException("Unexpected map type " + returnType + " of " + get);
    }

    private static void checkValueType(Class<?> valueType, FieldInfo info, Kind kind) {
        boolean expected = switch (kind) {
            case CLOSED_ENUM -> valueType.isEnum() && Internal.EnumLite.class.isAssignableFrom(valueType);
            case MESSAGE -> isPublicMessageClass(valueType);
            case WELL_KNOWN -> valueType == WELL_KNOWN_TYPES.get(WellKnownType.of(info.descriptor.getMessageType()));
            default -> false;
        };
        if (!expected) {
            throw new IllegalArgumentException(
                    "Unexpected type " + valueType.getName() + " for field " + info.descriptor.getFullName());
        }
    }

    private static boolean isPublicMessageClass(Class<?> type) {
        return Message.class.isAssignableFrom(type)
                && type != DynamicMessage.class
                && Modifier.isPublic(type.getModifiers());
    }

    private static Method getMethod(Class<?> type, String name, Class<?> returnType, Class<?>... parameterTypes) {
        Method method;
        try {
            method = type.getMethod(name, parameterTypes);
        } catch (NoSuchMethodException e) {
            throw new IllegalArgumentException("No accessor " + name + " in " + type.getName(), e);
        }
        if (method.getReturnType() != returnType || Modifier.isStatic(method.getModifiers())) {
            throw new IllegalArgumentException("Unexpected accessor " + method);
        }
        return method;
    }

    // ---- accessor names, as protoc generates them ----

    /**
     * Names of the accessors, without the get or has prefix, as protoc generates them: the field name in upper camel case
     * (for groups, the name of the group's message type), with an underscore appended if it would collide with a method of
     * the base classes. If two fields would get colliding accessors, both get their field number appended.
     *
     * @param fields     the fields of a message type, in declaration order
     * @param enumValues whether getXValue() of an open enum field collides with the getter of a field x_value, as in protoc 4.30
     *                   and later
     * @return names, in the same order
     */
    private static String[] getAccessorNames(List<FieldDescriptor> fields, boolean enumValues) {
        String[] names = new String[fields.size()];
        for (int i = 0; i < names.length; i++) {
            names[i] = getCapitalizedName(fields.get(i));
        }
        boolean[] conflicting = new boolean[names.length];
        for (int i = 0; i < names.length; i++) {
            for (int j = i + 1; j < names.length; j++) {
                boolean conflict = isConflicting(fields.get(i), names[i], fields.get(j), names[j]);
                boolean enumConflict =
                        enumValues && isEnumConflicting(fields.get(i), names[i], fields.get(j), names[j]);
                if (conflict || enumConflict) {
                    conflicting[i] = true;
                    conflicting[j] = true;
                }
            }
        }
        String[] result = new String[names.length];
        for (int i = 0; i < names.length; i++) {
            result[i] = names[i];
            if (conflicting[i]) {
                result[i] += fields.get(i).getNumber();
            }
        }
        return result;
    }

    private static String getCapitalizedName(FieldDescriptor field) {
        String name = field.getName();
        if (isGroupLike(field)) {
            name = field.getMessageType().getName();
        }
        String camelCase = underscoresToCamelCase(name);
        if (FORBIDDEN_NAMES.contains(camelCase)) {
            return camelCase + "_";
        }
        return camelCase;
    }

    /**
     * Two fields conflict if they have the same accessor name. A repeated field and a singular field also conflict if the
     * singular field has the name of an accessor of the repeated field.
     */
    private static boolean isConflicting(FieldDescriptor field1, String name1, FieldDescriptor field2, String name2) {
        if (name1.equals(name2)) {
            return true;
        }
        if (field1.isRepeated() == field2.isRepeated()) {
            return false;
        }
        if (field2.isRepeated()) {
            return isConflicting(field2, name2, field1, name1);
        }
        return name2.equals(name1 + "Count") || name2.equals(name1 + "List");
    }

    /**
     * An open enum field, which has an accessor for the number of the enum value, conflicts with a field with the name of that
     * accessor.
     */
    private static boolean isEnumConflicting(
            FieldDescriptor field1, String name1, FieldDescriptor field2, String name2) {
        if (isOpenEnum(field1) && name2.equals(name1 + "Value")) {
            return true;
        }
        return isOpenEnum(field2) && name1.equals(name2 + "Value");
    }

    private static boolean isOpenEnum(FieldDescriptor field) {
        return field.getType() == FieldDescriptor.Type.ENUM && !field.legacyEnumFieldTreatedAsClosed();
    }

    /**
     * Groups, and editions fields with delimited encoding which are declared like a group: a field named as its message type
     * in lower case, whose type is declared in the same scope.
     */
    private static boolean isGroupLike(FieldDescriptor field) {
        if (field.getType() != FieldDescriptor.Type.GROUP) {
            return false;
        }
        Descriptor type = field.getMessageType();
        if (!field.getName().equals(type.getName().toLowerCase(Locale.ROOT)) || type.getFile() != field.getFile()) {
            return false;
        }
        if (field.isExtension()) {
            return type.getContainingType() == field.getExtensionScope();
        }
        return type.getContainingType() == field.getContainingType();
    }

    /**
     * Like protoc: letters after an underscore or a digit are capitalized, other characters (e.g. underscores) are removed,
     * and the first letter is capitalized.
     */
    static String underscoresToCamelCase(String input) {
        StringBuilder result = new StringBuilder(input.length());
        boolean capitalizeNext = true;
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c >= 'a' && c <= 'z') {
                if (capitalizeNext) {
                    result.append((char) (c - 'a' + 'A'));
                } else {
                    result.append(c);
                }
                capitalizeNext = false;
            } else if (c >= 'A' && c <= 'Z') {
                result.append(c);
                capitalizeNext = false;
            } else if (c >= '0' && c <= '9') {
                result.append(c);
                capitalizeNext = true;
            } else {
                capitalizeNext = true;
            }
        }
        return result.toString();
    }
}
