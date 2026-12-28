package no.entur.protobuf.json.lite;

import com.google.protobuf.Internal;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.WildcardType;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import no.entur.protobuf.json.lite.LiteFieldInfo.Kind;

/**
 * Per message class information for writing JSON: the fields in field number order, with their JSON names and accessors.
 * <br><br>
 * Lite messages have no descriptors, so the fields are found from the generated code: the public {@code *_FIELD_NUMBER}
 * constants give the field numbers (and the field names in upper case), the public accessors ({@code getX}, {@code hasX},
 * {@code getXList}, {@code getXMap}, {@code getXValue} ...) the values. On Android, these must be kept when shrinking.
 * <br><br>
 * JSON names are derived like protoc does (lower camel case, capitalizing letters after underscores), restoring
 * upper case letters from the accessor names where possible. Upper case letters which cannot be told apart from
 * the capitalization done for accessor names (the first letter, and letters after digits) are assumed to be lower case,
 * as recommended by the protobuf style guide. Custom json_name options are not available in lite messages.
 * <br><br>
 * Based on the reflection-based {@code MessageLiteToString} of protobuf (BSD-3-Clause); the license text is in the NOTICE file.
 */
final class LiteMessagePlan {

    /**
     * Cache of plans, and of enum names.
     */
    static final class Plans {

        private final Map<Class<?>, LiteMessagePlan> plans = new ConcurrentHashMap<>();
        private final Map<Class<?>, LiteEnumNames> enumNames = new ConcurrentHashMap<>();

        LiteMessagePlan get(Class<?> type) {
            LiteMessagePlan plan = plans.get(type);
            if (plan == null) {
                plan = new LiteMessagePlan(type, this);
                LiteMessagePlan existing = plans.putIfAbsent(type, plan);
                if (existing != null) {
                    plan = existing;
                }
            }
            return plan;
        }

        LiteEnumNames getEnumNames(Class<?> type) {
            LiteEnumNames names = enumNames.get(type);
            if (names == null) {
                names = new LiteEnumNames(type);
                LiteEnumNames existing = enumNames.putIfAbsent(type, names);
                if (existing != null) {
                    names = existing;
                }
            }
            return names;
        }

        /**
         * Get the names for an enum value, if they are not known for its field.
         *
         * @param names names, or null
         * @param value enum value
         * @return names
         */
        LiteEnumNames getEnumNames(LiteEnumNames names, Object value) {
            if (names != null) {
                return names;
            }
            return getEnumNames(((Enum<?>) value).getDeclaringClass());
        }
    }

    private static final String FIELD_NUMBER_SUFFIX = "_FIELD_NUMBER";

    final Class<?> type;
    final LiteWellKnownType wellKnownType;
    final LiteFieldInfo[] fields;

    LiteMessagePlan(Class<?> type, Plans plans) {
        this.type = type;
        this.wellKnownType = LiteWellKnownType.of(type);

        Accessors accessors = new Accessors(type, plans);
        List<LiteFieldInfo> list = new ArrayList<>();
        for (Field field : type.getDeclaredFields()) {
            if (!isFieldNumber(field)) {
                continue;
            }
            int number = getFieldNumber(type, field);
            LiteFieldInfo info = createField(getFieldName(field), number, accessors, plans);
            if (info != null) {
                list.add(info);
            }
        }
        Collections.sort(list, new Comparator<LiteFieldInfo>() {
            @Override
            public int compare(LiteFieldInfo first, LiteFieldInfo second) {
                return Integer.compare(first.number, second.number);
            }
        });
        this.fields = list.toArray(new LiteFieldInfo[0]);
    }

    private static boolean isFieldNumber(Field field) {
        int modifiers = field.getModifiers();
        boolean publicConstant = Modifier.isPublic(modifiers) && Modifier.isStatic(modifiers);
        return publicConstant && field.getType() == int.class && field.getName().endsWith(FIELD_NUMBER_SUFFIX);
    }

    /**
     * @return the upper case name with underscores
     */
    private static String getFieldName(Field constant) {
        return removeSuffix(constant.getName(), FIELD_NUMBER_SUFFIX);
    }

    private static int getFieldNumber(Class<?> type, Field constant) {
        try {
            return constant.getInt(null);
        } catch (IllegalAccessException e) {
            // e.g. on the module path, if the package is not exported; skipping the field would write {} silently
            throw new IllegalStateException(
                    "Unable to read " + type.getName() + "." + constant.getName() + "; on the module path, "
                            + "the module of " + type.getName()
                            + " must export its package (at least to no.entur.protobuf.json.lite)",
                    e);
        }
    }

    /**
     * Public no-argument accessors of a message class, by name and by upper case name.
     * <br><br>
     * Besides its getter, a field can have accessors which look like the getter of another field: a map field foo_map has a
     * deprecated getFooMap(), which is also the name of the getter of a map field foo. Those must not be taken for the
     * getter of the other field, as its paths would then not filter the values.
     */
    private static final class Accessors {

        private final Map<String, Method> byName = new HashMap<>();
        private final Map<String, List<Method>> byUpperCaseName = new HashMap<>();

        /** names of the accessors for the numbers of open enum fields: getXValue(), getXValueList() and getXValueMap() */
        private final Set<String> enumNumberGetters = new HashSet<>();

        /** upper case names of the fields, without underscores */
        private final Set<String> fieldNames = new HashSet<>();

        Accessors(Class<?> type, Plans plans) {
            for (Field field : type.getDeclaredFields()) {
                if (isFieldNumber(field)) {
                    fieldNames.add(getFieldName(field).replace("_", ""));
                }
            }
            for (Method method : type.getDeclaredMethods()) {
                if (!isAccessor(method)) {
                    continue;
                }
                byName.put(method.getName(), method);
                String upper = method.getName().toUpperCase(Locale.ROOT);
                List<Method> methods = byUpperCaseName.get(upper);
                if (methods == null) {
                    methods = new ArrayList<>(1);
                    byUpperCaseName.put(upper, methods);
                }
                methods.add(method);
            }
            for (Method method : byName.values()) {
                addEnumNumberGetters(method, plans);
            }
        }

        private void addEnumNumberGetters(Method getter, Plans plans) {
            Class<?> returnType = getter.getReturnType();
            String name = getter.getName();
            if (returnType == List.class && name.endsWith("List")) {
                if (isOpenEnum(getTypeArgument(getter, 0), plans)) {
                    addEnumNumberGetter(removeSuffix(name, "List") + "Value", "List", List.class);
                }
            } else if (returnType == Map.class && name.endsWith("Map")) {
                if (isOpenEnum(getTypeArgument(getter, 1), plans)) {
                    addEnumNumberGetter(removeSuffix(name, "Map") + "Value", "Map", Map.class);
                }
            } else if (isOpenEnum(returnType, plans)) {
                addEnumNumberGetter(name + "Value", "", int.class);
            }
        }

        /**
         * @param name   e.g. getFooValue
         * @param suffix List, Map or an empty string
         */
        private void addEnumNumberGetter(String name, String suffix, Class<?> returnType) {
            if (isGetterOfField(name, suffix)) {
                // no accessors for the numbers, as the field is in a proto2 file, but the enum in a proto3 file
                return;
            }
            Method method = get(name + suffix, returnType);
            if (method != null && isNumbers(method)) {
                enumNumberGetters.add(name + suffix);
                if (suffix.equals("Map")) {
                    // the deprecated getter
                    enumNumberGetters.add(name);
                }
            }
        }

        /**
         * @return true unless the getter returns a list or map of other values than numbers
         */
        private static boolean isNumbers(Method getter) {
            Class<?> returnType = getter.getReturnType();
            if (returnType == List.class) {
                return getTypeArgument(getter, 0) == Integer.class;
            }
            if (returnType == Map.class) {
                return getTypeArgument(getter, 1) == Integer.class;
            }
            return true;
        }

        /**
         * @param name   e.g. getFooValue
         * @param suffix List, Map or an empty string
         * @return true if the getter belongs to a field of its own: foo_value, or e.g. foo_value_list
         */
        private boolean isGetterOfField(String name, String suffix) {
            String getter = name + suffix;
            if (hasField(getter) && !byName.containsKey(getter + "List")) {
                // singular, or the deprecated getter of a map field; repeated fields have no getter without a suffix
                return true;
            }
            boolean repeatedOrMap = hasField(name) && byName.containsKey(name + "Count");
            if (suffix.equals("List")) {
                return repeatedOrMap && !byName.containsKey(name + "Map");
            }
            if (suffix.equals("Map")) {
                return repeatedOrMap && !byName.containsKey(name + "List");
            }
            return false;
        }

        private boolean hasField(String getter) {
            return fieldNames.contains(getter.substring("get".length()).toUpperCase(Locale.ROOT));
        }

        private static boolean isOpenEnum(Class<?> valueClass, Plans plans) {
            // not the enums for the cases of a oneof
            boolean protobufEnum = valueClass != null && Internal.EnumLite.class.isAssignableFrom(valueClass);
            return protobufEnum
                    && valueClass.isEnum()
                    && plans.getEnumNames(valueClass).isOpen();
        }

        private static boolean isAccessor(Method method) {
            int modifiers = method.getModifiers();
            boolean publicInstanceMethod = Modifier.isPublic(modifiers) && !Modifier.isStatic(modifiers);
            boolean compilerGenerated = method.isBridge() || method.isSynthetic();
            return publicInstanceMethod && !compilerGenerated && method.getParameterTypes().length == 0;
        }

        /**
         * Find an accessor, by its exact name, or else by its name ignoring case if that is not ambiguous.
         *
         * @param collectionType List or Map, or null for the accessor of a singular field
         * @return accessor, or null
         */
        private Method find(String name, String upperCaseName, Class<?> collectionType) {
            Method method = byName.get(name);
            if (method != null && matches(method, collectionType)) {
                return method;
            }
            List<Method> methods = byUpperCaseName.get(upperCaseName);
            if (methods == null) {
                return null;
            }
            Method found = null;
            for (Method candidate : methods) {
                if (matches(candidate, collectionType)) {
                    if (found != null) {
                        // ambiguous
                        return null;
                    }
                    found = candidate;
                }
            }
            return found;
        }

        Method findMapGetter(FieldName name) {
            Method deprecatedGetter = find("get" + name.camelCase, "GET" + name.upperCase, Map.class);
            if (deprecatedGetter == null) {
                // getFooMap() is not the getter of a map field foo, but the deprecated getter of a map field foo_map
                return null;
            }
            return find("get" + name.camelCase + "Map", "GET" + name.upperCase + "MAP", Map.class);
        }

        Method findListGetter(FieldName name) {
            return find("get" + name.camelCase + "List", "GET" + name.upperCase + "LIST", List.class);
        }

        Method findGetter(FieldName name) {
            return find("get" + name.camelCase, "GET" + name.upperCase, null);
        }

        /**
         * @return accessor for the numbers of enum values, or null if the values are not of an open enum
         */
        Method getEnumNumberGetter(String name, Class<?> returnType) {
            if (enumNumberGetters.contains(name)) {
                return get(name, returnType);
            }
            return null;
        }

        Method get(String name, Class<?> returnType) {
            Method method = byName.get(name);
            if (method != null && method.getReturnType() == returnType) {
                return method;
            }
            return null;
        }

        private boolean matches(Method method, Class<?> collectionType) {
            if (enumNumberGetters.contains(method.getName()) || isMessageOrBuilderList(method)) {
                return false;
            }
            Class<?> actual = method.getReturnType();
            if (collectionType != null) {
                return actual == collectionType;
            }
            // singular fields: anything but collections
            return actual != List.class && actual != Map.class && actual != void.class;
        }

        /**
         * @return true for the second list getter of repeated message fields: List&lt;? extends FooOrBuilder&gt; getFooOrBuilderList()
         */
        private static boolean isMessageOrBuilderList(Method method) {
            Type type = method.getGenericReturnType();
            if (method.getReturnType() != List.class || !(type instanceof ParameterizedType)) {
                return false;
            }
            return ((ParameterizedType) type).getActualTypeArguments()[0] instanceof WildcardType;
        }
    }

    /**
     * Name of a field, as in the names of its accessors.
     */
    private static final class FieldName {

        /** upper case name with underscores, from the field number constant */
        private final String base;

        private final String camelCase;
        private final String upperCase;

        /** what protoc appends to the name if it would clash, or an empty string */
        private final String suffix;

        private FieldName(String base, String camelCase, String upperCase, String suffix) {
            this.base = base;
            this.camelCase = camelCase + suffix;
            this.upperCase = upperCase + suffix;
            this.suffix = suffix;
        }

        static FieldName of(String base) {
            return of(base, "");
        }

        private static FieldName of(String base, String suffix) {
            String camelCase = toJavaCamelCase(base.toLowerCase(Locale.ROOT));
            return new FieldName(base, camelCase, base.replace("_", ""), suffix);
        }

        FieldName withUnderscore() {
            return of(base, "_");
        }

        FieldName withNumber(int number) {
            return of(base, Integer.toString(number));
        }

        /**
         * @param accessorName name of the accessors of the field, e.g. FieldName for getFieldNameList()
         */
        String getJsonName(String accessorName) {
            return toJsonName(base, removeSuffix(accessorName, suffix));
        }
    }

    private static LiteFieldInfo createField(String base, int number, Accessors accessors, Plans plans) {
        FieldName name = FieldName.of(base);
        LiteFieldInfo info = createField(name, number, accessors, plans);
        if (info == null) {
            // protoc appends an underscore to names which would clash with other methods, e.g. getClass_()
            info = createField(name.withUnderscore(), number, accessors, plans);
        }
        if (info == null) {
            // and the field number if it would clash with the accessors of another field,
            // e.g. a field foo_count with getFooCount() of a repeated field foo
            info = createField(name.withNumber(number), number, accessors, plans);
        }
        return info;
    }

    /**
     * @return the field, or null if it has no accessors with the name, e.g. as it is an extension
     */
    private static LiteFieldInfo createField(FieldName name, int number, Accessors accessors, Plans plans) {
        Method mapGetter = accessors.findMapGetter(name);
        if (mapGetter != null) {
            return createMapField(name, number, mapGetter, accessors, plans);
        }
        Method listGetter = accessors.findListGetter(name);
        if (listGetter != null) {
            return createRepeatedField(name, number, listGetter, accessors, plans);
        }
        Method getter = accessors.findGetter(name);
        if (getter != null) {
            return createSingularField(name, number, getter, accessors, plans);
        }
        return null;
    }

    private static LiteFieldInfo createMapField(
            FieldName name, int number, Method getter, Accessors accessors, Plans plans) {
        String accessorName = getAccessorName(getter, "Map");
        LiteValueType keyType = getValueType(getTypeArgument(getter, 0));
        Class<?> valueClass = getTypeArgument(getter, 1);
        Method valueGetter = accessors.getEnumNumberGetter("get" + accessorName + "ValueMap", Map.class);

        LiteValueType valueType = getValueType(valueClass);
        LiteEnumNames enumNames = getEnumNames(valueType, valueClass, plans);
        return new LiteFieldInfo(
                number,
                name.getJsonName(accessorName),
                Kind.MAP,
                getter,
                null,
                valueGetter,
                valueType,
                valueClass,
                enumNames,
                keyType);
    }

    private static LiteFieldInfo createRepeatedField(
            FieldName name, int number, Method getter, Accessors accessors, Plans plans) {
        String accessorName = getAccessorName(getter, "List");
        Class<?> valueClass = getTypeArgument(getter, 0);
        Method valueGetter = accessors.getEnumNumberGetter("get" + accessorName + "ValueList", List.class);

        LiteValueType valueType = getValueType(valueClass);
        LiteEnumNames enumNames = getEnumNames(valueType, valueClass, plans);
        return new LiteFieldInfo(
                number,
                name.getJsonName(accessorName),
                Kind.REPEATED,
                getter,
                null,
                valueGetter,
                valueType,
                valueClass,
                enumNames,
                null);
    }

    private static LiteFieldInfo createSingularField(
            FieldName name, int number, Method getter, Accessors accessors, Plans plans) {
        String accessorName = getAccessorName(getter, "");
        Method hazzer = accessors.get("has" + accessorName, boolean.class);
        Class<?> valueClass = getter.getReturnType();
        Method valueGetter = accessors.getEnumNumberGetter("get" + accessorName + "Value", int.class);

        LiteValueType valueType = getValueType(valueClass);
        LiteEnumNames enumNames = getEnumNames(valueType, valueClass, plans);
        return new LiteFieldInfo(
                number,
                name.getJsonName(accessorName),
                Kind.SINGULAR,
                getter,
                hazzer,
                valueGetter,
                valueType,
                valueClass,
                enumNames,
                null);
    }

    /**
     * @return the name of a getter without get and the suffix, e.g. FieldName for getFieldNameList
     */
    private static String getAccessorName(Method getter, String suffix) {
        String name = getter.getName();
        return removeSuffix(name.substring("get".length()), suffix);
    }

    private static String removeSuffix(String name, String suffix) {
        return name.substring(0, name.length() - suffix.length());
    }

    private static LiteValueType getValueType(Class<?> valueClass) {
        if (valueClass == null) {
            return LiteValueType.DYNAMIC;
        }
        return LiteValueType.of(valueClass);
    }

    private static LiteEnumNames getEnumNames(LiteValueType valueType, Class<?> valueClass, Plans plans) {
        if (valueType == LiteValueType.ENUM) {
            return plans.getEnumNames(valueClass);
        }
        return null;
    }

    private static Class<?> getTypeArgument(Method method, int index) {
        // generic signatures might have been removed when shrinking
        Type type = method.getGenericReturnType();
        if (type instanceof ParameterizedType) {
            Type[] arguments = ((ParameterizedType) type).getActualTypeArguments();
            if (index < arguments.length && arguments[index] instanceof Class) {
                return (Class<?>) arguments[index];
            }
        }
        return null;
    }

    /**
     * Camel case like protoc's names for Java accessors: letters after underscores and digits, and the first letter,
     * are capitalized; underscores are removed.
     *
     * @param name field name
     * @return camel case name
     */
    static String toJavaCamelCase(String name) {
        StringBuilder result = new StringBuilder(name.length());
        boolean capitalizeNext = true;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (LiteJsonValues.isLowerCase(c) && capitalizeNext) {
                result.append(LiteJsonValues.toUpperCase(c));
                capitalizeNext = false;
            } else if (isLetter(c)) {
                result.append(c);
                capitalizeNext = false;
            } else {
                if (LiteJsonValues.isDigit(c)) {
                    result.append(c);
                }
                capitalizeNext = true;
            }
        }
        return result.toString();
    }

    /**
     * JSON name of a field.
     *
     * @param base     upper case field name, from the field number constant
     * @param accessor the accessor name without prefix and suffix, e.g. FieldName for getFieldNameList
     * @return JSON name
     */
    static String toJsonName(String base, String accessor) {
        boolean aligned = isAligned(base, accessor);

        StringBuilder original = new StringBuilder(base.length());
        boolean capitalized = true; // whether the accessor capitalizes the next letter
        int accessorIndex = 0;
        for (int i = 0; i < base.length(); i++) {
            char c = base.charAt(i);
            if (LiteJsonValues.isUpperCase(c)) {
                if (aligned && isOriginallyUpperCase(base, i, accessor, accessorIndex, capitalized)) {
                    original.append(c);
                } else {
                    original.append(LiteJsonValues.toLowerCase(c));
                }
                capitalized = false;
                accessorIndex++;
            } else {
                original.append(c);
                capitalized = true;
                if (LiteJsonValues.isDigit(c)) {
                    accessorIndex++;
                }
            }
        }
        return toJsonName(original);
    }

    /**
     * Check whether the accessor name has the same letters and digits as the field name, so that they can be compared.
     */
    private static boolean isAligned(String base, String accessor) {
        int letters = 0;
        for (int i = 0; i < base.length(); i++) {
            if (isLetterOrDigit(base.charAt(i))) {
                letters++;
            }
        }
        return accessor.length() == letters;
    }

    /**
     * Check whether a letter is upper case in the .proto file, from the accessor name.
     *
     * @param capitalized whether the accessor name capitalizes the letter in any case
     */
    private static boolean isOriginallyUpperCase(
            String base, int index, String accessor, int accessorIndex, boolean capitalized) {
        if (!capitalized) {
            return LiteJsonValues.isUpperCase(accessor.charAt(accessorIndex));
        }
        boolean letterFollows = index + 1 < base.length() && LiteJsonValues.isUpperCase(base.charAt(index + 1));
        // ambiguous, but if the next letter is certainly upper case, as in FIELD_NAME, assume that this is too
        return letterFollows && LiteJsonValues.isUpperCase(accessor.charAt(accessorIndex + 1));
    }

    private static boolean isLetter(char c) {
        return LiteJsonValues.isLowerCase(c) || LiteJsonValues.isUpperCase(c);
    }

    private static boolean isLetterOrDigit(char c) {
        return isLetter(c) || LiteJsonValues.isDigit(c);
    }

    /**
     * Like protoc: remove underscores, and capitalize the letter after each.
     *
     * @param name field name
     * @return JSON name
     */
    static String toJsonName(CharSequence name) {
        StringBuilder result = new StringBuilder(name.length());
        boolean capitalizeNext = false;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == '_') {
                capitalizeNext = true;
            } else if (capitalizeNext) {
                result.append(LiteJsonValues.toUpperCase(c));
                capitalizeNext = false;
            } else {
                result.append(c);
            }
        }
        return result.toString();
    }
}
