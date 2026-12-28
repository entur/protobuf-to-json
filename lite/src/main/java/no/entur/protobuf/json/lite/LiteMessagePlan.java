package no.entur.protobuf.json.lite;

import com.google.protobuf.GeneratedMessageLite.GeneratedExtension;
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

        List<FieldName> names = getFieldNames(type);
        List<LiteFieldInfo> list = createFields(names, new Accessors(type, names, plans), plans);
        Collections.sort(list, new Comparator<LiteFieldInfo>() {
            @Override
            public int compare(LiteFieldInfo first, LiteFieldInfo second) {
                return Integer.compare(first.number, second.number);
            }
        });
        this.fields = list.toArray(new LiteFieldInfo[0]);
    }

    /**
     * @return the names of the fields of a message class, from its field number constants
     */
    private static List<FieldName> getFieldNames(Class<?> type) {
        List<FieldName> names = new ArrayList<>();
        Field[] constants = type.getDeclaredFields();
        for (Field field : constants) {
            if (isFieldNumber(field)) {
                FieldName name = FieldName.of(getFieldName(field), (Integer) getConstant(type, field));
                if (!isExtension(type, constants, name)) {
                    names.add(name);
                }
            }
        }
        return names;
    }

    /**
     * @return true if the name is that of an extension of another message, which is declared in the message and has a constant
     * like a field
     */
    private static boolean isExtension(Class<?> type, Field[] constants, FieldName name) {
        for (Field field : constants) {
            boolean extension = field.getType() == GeneratedExtension.class && Modifier.isPublic(field.getModifiers());
            if (extension && field.getName().equalsIgnoreCase(name.upperCase)) {
                return ((GeneratedExtension<?, ?>) getConstant(type, field)).getNumber() == name.number;
            }
        }
        return false;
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

    private static Object getConstant(Class<?> type, Field constant) {
        try {
            return constant.get(null);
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

        private final List<FieldName> fieldNames;

        /** names of the accessors of the fields which are found; they are not accessors of another field */
        private final Set<String> assigned = new HashSet<>();

        Accessors(Class<?> type, List<FieldName> fieldNames, Plans plans) {
            this.fieldNames = fieldNames;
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
                if (isOpenEnum(getElementClass(getter), plans)) {
                    addEnumNumberGetter(removeSuffix(name, "List") + "Value", "List", List.class);
                }
            } else if (returnType == Map.class && name.endsWith("Map")) {
                if (isOpenEnum(getMapValueClass(getter), plans)) {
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
                return isInteger(getElementClass(getter));
            }
            if (returnType == Map.class) {
                return isInteger(getMapValueClass(getter));
            }
            return true;
        }

        private static boolean isInteger(Class<?> type) {
            return type == Integer.class || type == int.class;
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

        /**
         * @return true if the getter has the name of a field, ignoring case only if the field has no getter with its exact name
         */
        private boolean hasField(String getter) {
            String accessorName = getter.substring("get".length());
            String upperCaseName = accessorName.toUpperCase(Locale.ROOT);
            for (FieldName fieldName : fieldNames) {
                if (fieldName.camelCase.equals(accessorName)) {
                    return true;
                }
                if (fieldName.upperCase.equals(upperCaseName) && !hasExactGetter(fieldName)) {
                    return true;
                }
            }
            return false;
        }

        private boolean hasExactGetter(FieldName name) {
            String getter = "get" + name.camelCase;
            if (byName.containsKey(getter)) {
                // singular, or the deprecated getter of a map field
                return true;
            }
            return byName.containsKey(getter + "List") && byName.containsKey(getter + "Count");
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
         * Find an accessor of a field.
         *
         * @param suffix         List, Map or an empty string
         * @param collectionType List or Map, or null for the accessor of a singular field
         * @param ignoreCase     whether to find the accessor by its name ignoring case, if that is not ambiguous
         * @return accessor, or null
         */
        private Method find(FieldName name, String suffix, Class<?> collectionType, boolean ignoreCase) {
            if (ignoreCase) {
                return findIgnoringCase("GET" + name.upperCase + suffix.toUpperCase(Locale.ROOT), collectionType);
            }
            Method method = byName.get("get" + name.camelCase + suffix);
            if (method != null && matches(method, collectionType)) {
                return method;
            }
            return null;
        }

        private Method findIgnoringCase(String upperCaseName, Class<?> collectionType) {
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

        Method findMapGetter(FieldName name, boolean ignoreCase) {
            Method deprecatedGetter = find(name, "", Map.class, ignoreCase);
            if (deprecatedGetter == null) {
                // getFooMap() is not the getter of a map field foo, but the deprecated getter of a map field foo_map
                return null;
            }
            return find(name, "Map", Map.class, ignoreCase);
        }

        Method findListGetter(FieldName name, boolean ignoreCase) {
            return find(name, "List", List.class, ignoreCase);
        }

        Method findGetter(FieldName name, boolean ignoreCase) {
            return find(name, "", null, ignoreCase);
        }

        /**
         * Set the getter of a field, so that it is not found for another field.
         *
         * @param suffix List, Map or an empty string
         */
        void assign(Method getter, String suffix) {
            String name = removeSuffix(getter.getName(), suffix);
            assigned.add(getter.getName());
            if (!suffix.isEmpty()) {
                assigned.add(name + "Count");
            }
            if (suffix.equals("Map")) {
                // the deprecated getter
                assigned.add(name);
            }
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
            String name = method.getName();
            if (assigned.contains(name) || enumNumberGetters.contains(name) || isMessageOrBuilderList(method)) {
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
        private boolean isMessageOrBuilderList(Method method) {
            String name = method.getName();
            if (method.getReturnType() != List.class || !name.endsWith("OrBuilderList")) {
                return false;
            }
            Type type = method.getGenericReturnType();
            if (!(type instanceof ParameterizedType)) {
                // no generic signature; the getter of a repeated field foo_or_builder comes with getFooOrBuilderCount()
                return !byName.containsKey(removeSuffix(name, "List") + "Count");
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

        private final int number;
        private final String camelCase;
        private final String upperCase;

        /** what protoc appends to the name if it would clash, or an empty string */
        private final String suffix;

        private FieldName(String base, int number, String suffix) {
            this.base = base;
            this.number = number;
            this.camelCase = toJavaCamelCase(base.toLowerCase(Locale.ROOT)) + suffix;
            this.upperCase = base.replace("_", "") + suffix;
            this.suffix = suffix;
        }

        static FieldName of(String base, int number) {
            return new FieldName(base, number, "");
        }

        FieldName withUnderscore() {
            return new FieldName(base, number, "_");
        }

        FieldName withNumber() {
            return new FieldName(base, number, Integer.toString(number));
        }

        /**
         * @param accessorName name of the accessors of the field, e.g. FieldName for getFieldNameList()
         */
        String getJsonName(String accessorName) {
            return toJsonName(base, removeSuffix(accessorName, suffix));
        }
    }

    /**
     * Find the accessors of the fields, those which certainly belong to a field first: the names of the constants do not have the
     * case of the field names, so the accessors of user_data are also found for a field userdata when ignoring case.
     * <br><br>
     * Names without accessors are left out.
     */
    private static List<LiteFieldInfo> createFields(List<FieldName> names, Accessors accessors, Plans plans) {
        List<FieldName> withUnderscore = new ArrayList<>();
        List<FieldName> withNumber = new ArrayList<>();
        for (FieldName name : names) {
            withUnderscore.add(name.withUnderscore());
            withNumber.add(name.withNumber());
        }
        Map<Integer, LiteFieldInfo> fields = new HashMap<>();
        for (boolean ignoreCase : new boolean[] {false, true}) {
            addFields(names, ignoreCase, accessors, plans, fields);
            // protoc appends an underscore to names which would clash with other methods, e.g. getClass_()
            addFields(withUnderscore, ignoreCase, accessors, plans, fields);
            // and the field number if it would clash with the accessors of another field,
            // e.g. a field foo_count with getFooCount() of a repeated field foo
            addFields(withNumber, ignoreCase, accessors, plans, fields);
        }
        return new ArrayList<>(fields.values());
    }

    /**
     * Add the fields which are not found yet, and have accessors with the names.
     */
    private static void addFields(
            List<FieldName> names,
            boolean ignoreCase,
            Accessors accessors,
            Plans plans,
            Map<Integer, LiteFieldInfo> fields) {
        for (FieldName name : names) {
            if (!fields.containsKey(name.number)) {
                LiteFieldInfo info = createField(name, ignoreCase, accessors, plans);
                if (info != null) {
                    fields.put(name.number, info);
                }
            }
        }
    }

    /**
     * @return the field, or null if it has no accessors with the name
     */
    private static LiteFieldInfo createField(FieldName name, boolean ignoreCase, Accessors accessors, Plans plans) {
        Method mapGetter = accessors.findMapGetter(name, ignoreCase);
        if (mapGetter != null) {
            accessors.assign(mapGetter, "Map");
            return createMapField(name, mapGetter, accessors, plans);
        }
        Method listGetter = accessors.findListGetter(name, ignoreCase);
        if (listGetter != null) {
            accessors.assign(listGetter, "List");
            return createRepeatedField(name, listGetter, accessors, plans);
        }
        Method getter = accessors.findGetter(name, ignoreCase);
        if (getter != null) {
            accessors.assign(getter, "");
            return createSingularField(name, getter, accessors, plans);
        }
        return null;
    }

    private static LiteFieldInfo createMapField(FieldName name, Method getter, Accessors accessors, Plans plans) {
        String accessorName = getAccessorName(getter, "Map");
        LiteValueType keyType = getValueType(getTypeArgument(getter, 0));
        Class<?> valueClass = getMapValueClass(getter);
        Method valueGetter = accessors.getEnumNumberGetter("get" + accessorName + "ValueMap", Map.class);

        LiteValueType valueType = getValueType(valueClass);
        LiteEnumNames enumNames = getEnumNames(valueType, valueClass, plans);
        return new LiteFieldInfo(
                name.number,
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

    private static LiteFieldInfo createRepeatedField(FieldName name, Method getter, Accessors accessors, Plans plans) {
        String accessorName = getAccessorName(getter, "List");
        Class<?> valueClass = getElementClass(getter);
        Method valueGetter = accessors.getEnumNumberGetter("get" + accessorName + "ValueList", List.class);

        LiteValueType valueType = getValueType(valueClass);
        LiteEnumNames enumNames = getEnumNames(valueType, valueClass, plans);
        return new LiteFieldInfo(
                name.number,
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

    private static LiteFieldInfo createSingularField(FieldName name, Method getter, Accessors accessors, Plans plans) {
        String accessorName = getAccessorName(getter, "");
        Method hazzer = accessors.get("has" + accessorName, boolean.class);
        Class<?> valueClass = getter.getReturnType();
        Method valueGetter = accessors.getEnumNumberGetter("get" + accessorName + "Value", int.class);

        LiteValueType valueType = getValueType(valueClass);
        LiteEnumNames enumNames = getEnumNames(valueType, valueClass, plans);
        return new LiteFieldInfo(
                name.number,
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

    /**
     * @param getter getFooList()
     * @return class of the elements, or null if it is not known
     */
    private static Class<?> getElementClass(Method getter) {
        Class<?> elementClass = getTypeArgument(getter, 0);
        if (elementClass == null) {
            // getFoo(int index)
            String name = removeSuffix(getter.getName(), "List");
            return getReturnType(getter.getDeclaringClass(), name, int.class);
        }
        return elementClass;
    }

    /**
     * @param getter getFooMap()
     * @return class of the values, or null if it is not known
     */
    private static Class<?> getMapValueClass(Method getter) {
        Class<?> valueClass = getTypeArgument(getter, 1);
        if (valueClass == null) {
            // getFooOrThrow(key)
            String name = removeSuffix(getter.getName(), "Map") + "OrThrow";
            for (Method method : getter.getDeclaringClass().getDeclaredMethods()) {
                if (method.getName().equals(name) && method.getParameterTypes().length == 1) {
                    return method.getReturnType();
                }
            }
        }
        return valueClass;
    }

    private static Class<?> getReturnType(Class<?> type, String methodName, Class<?> parameterType) {
        try {
            return type.getDeclaredMethod(methodName, parameterType).getReturnType();
        } catch (NoSuchMethodException e) {
            return null;
        }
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
