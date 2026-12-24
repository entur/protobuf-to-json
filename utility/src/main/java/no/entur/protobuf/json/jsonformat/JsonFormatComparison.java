package no.entur.protobuf.json.jsonformat;

import com.google.protobuf.MessageOrBuilder;
import com.google.protobuf.util.JsonFormat;
import java.io.ByteArrayOutputStream;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import no.entur.protobuf.json.ProtobufJsonWriter;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.ObjectReadContext;
import tools.jackson.core.ObjectWriteContext;
import tools.jackson.core.json.JsonFactory;

/**
 * Utility for checking that a {@linkplain ProtobufJsonWriter} writes the same JSON as {@linkplain JsonFormat}
 * for a given message, e.g. in a unit test before opting in to use another implementation than JsonFormat:
 *
 * <pre>
 * JsonFormatComparison comparison = JsonFormatComparison.newBuilder()
 *         .withTypeRegistry(typeRegistry)
 *         .withWriter(TranscodingProtobufJsonWriter.newBuilder().withTypeRegistry(typeRegistry).build())
 *         .build();
 *
 * comparison.verify(myMessage);
 * </pre>
 *
 * The outputs are compared as JSON values, so differences in escaping (JsonFormat escapes some characters, like
 * {@code =}, as unicode) or number notation do not count. Object properties are compared regardless of order;
 * duplicate properties are reported as differences.
 * <br><br>
 * Both byte-based (UTF-8) and char-based JSON generators are checked, as implementations might write
 * strings differently for the two.
 */
public final class JsonFormatComparison {

    private static final int MAX_DIFFERENCES = 20;

    private static final Object NULL = new Object() {
        @Override
        public String toString() {
            return "null";
        }
    };

    public static Builder newBuilder() {
        return new Builder();
    }

    public static class Builder {

        private JsonFormat.TypeRegistry typeRegistry = JsonFormat.TypeRegistry.getEmptyTypeRegistry();
        private ProtobufJsonWriter<MessageOrBuilder, JsonGenerator> writer;

        /**
         * @param typeRegistry types for resolving google.protobuf.Any, for JsonFormat
         * @return this builder
         */
        public Builder withTypeRegistry(JsonFormat.TypeRegistry typeRegistry) {
            this.typeRegistry = typeRegistry;
            return this;
        }

        /**
         * @param writer the implementation to compare with JsonFormat
         * @return this builder
         */
        public Builder withWriter(ProtobufJsonWriter<MessageOrBuilder, JsonGenerator> writer) {
            this.writer = writer;
            return this;
        }

        public JsonFormatComparison build() {
            if (writer == null) {
                throw new IllegalStateException("Expected writer");
            }
            JsonFormat.Printer printer =
                    JsonFormat.printer().usingTypeRegistry(typeRegistry).omittingInsignificantWhitespace();
            return new JsonFormatComparison(printer, writer);
        }
    }

    /**
     * Result of a comparison.
     */
    public static final class Result {

        private final String expected;
        private final Exception expectedFailure;
        private final String actual;
        private final Exception actualFailure;
        private final List<String> differences;

        private Result(
                String expected,
                Exception expectedFailure,
                String actual,
                Exception actualFailure,
                List<String> differences) {
            this.expected = expected;
            this.expectedFailure = expectedFailure;
            this.actual = actual;
            this.actualFailure = actualFailure;
            this.differences = differences;
        }

        /**
         * @return true if the outputs are the same JSON, or both failed
         */
        public boolean isSame() {
            return differences.isEmpty();
        }

        /**
         * @return JsonFormat output, or null if it failed
         */
        public String getExpected() {
            return expected;
        }

        /**
         * @return JsonFormat failure, or null
         */
        public Exception getExpectedFailure() {
            return expectedFailure;
        }

        /**
         * @return writer output (byte-based generator), or null if it failed
         */
        public String getActual() {
            return actual;
        }

        /**
         * @return writer failure, or null
         */
        public Exception getActualFailure() {
            return actualFailure;
        }

        /**
         * @return differences, as JSON pointer path and description; empty if the same
         */
        public List<String> getDifferences() {
            return differences;
        }

        @Override
        public String toString() {
            if (isSame()) {
                return "Same as JsonFormat";
            }
            StringBuilder builder = new StringBuilder();
            builder.append("Different from JsonFormat: ").append(differences);
            builder.append("\nJsonFormat: ").append(outputOrFailure(expected, expectedFailure));
            builder.append("\nWriter:     ").append(outputOrFailure(actual, actualFailure));
            return builder.toString();
        }

        private static Object outputOrFailure(String output, Exception failure) {
            if (output != null) {
                return output;
            }
            return failure;
        }
    }

    private final JsonFormat.Printer printer;
    private final ProtobufJsonWriter<MessageOrBuilder, JsonGenerator> writer;
    private final JsonFactory factory = JsonFactory.builder().build();

    private JsonFormatComparison(
            JsonFormat.Printer printer, ProtobufJsonWriter<MessageOrBuilder, JsonGenerator> writer) {
        this.printer = printer;
        this.writer = writer;
    }

    /**
     * Compare the output of JsonFormat and the writer.
     *
     * @param message message or builder
     * @return result
     */
    public Result compare(MessageOrBuilder message) {
        String expected = null;
        Exception expectedFailure = null;
        try {
            expected = printer.print(message);
        } catch (Exception e) {
            expectedFailure = e;
        }

        String actual = null;
        String actualChars = null;
        Exception actualFailure = null;
        try {
            actual = writeBytes(message);
            actualChars = writeChars(message);
        } catch (Exception e) {
            actualFailure = e;
        }

        List<String> differences;
        if (expectedFailure != null || actualFailure != null) {
            differences = compareFailures(expectedFailure, actualFailure);
        } else {
            differences = compareOutput(expected, actual, actualChars);
        }
        return new Result(expected, expectedFailure, actual, actualFailure, differences);
    }

    private static List<String> compareFailures(Exception expectedFailure, Exception actualFailure) {
        if (expectedFailure == null) {
            return List.of("Writer failed: " + actualFailure);
        }
        if (actualFailure == null) {
            return List.of("JsonFormat failed: " + expectedFailure);
        }
        // both failing is the same behaviour
        return List.of();
    }

    private List<String> compareOutput(String expected, String actual, String actualChars) {
        List<String> differences = new ArrayList<>();
        Object expectedValue = parse(expected, "", differences);
        Object actualValue = parse(actual, "", differences);
        diff("", expectedValue, actualValue, differences);

        Object actualCharsValue = parse(actualChars, "", differences);
        List<String> charDifferences = new ArrayList<>();
        diff("", expectedValue, actualCharsValue, charDifferences);
        for (String difference : charDifferences) {
            differences.add("(char-based generator) " + difference);
        }
        return differences;
    }

    /**
     * Verify that the output of JsonFormat and the writer is the same.
     *
     * @param message message or builder
     * @throws IllegalStateException if the output differs
     */
    public void verify(MessageOrBuilder message) {
        Result result = compare(message);
        if (!result.isSame()) {
            throw new IllegalStateException(result.toString());
        }
    }

    private String writeBytes(MessageOrBuilder message) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (JsonGenerator generator = factory.createGenerator(ObjectWriteContext.empty(), output)) {
            writer.write(message, generator);
        }
        return output.toString(StandardCharsets.UTF_8);
    }

    private String writeChars(MessageOrBuilder message) throws Exception {
        StringWriter output = new StringWriter();
        try (JsonGenerator generator = factory.createGenerator(ObjectWriteContext.empty(), output)) {
            writer.write(message, generator);
        }
        return output.toString();
    }

    // ---- JSON comparison, using jackson-core only ----

    private Object parse(String json, String path, List<String> differences) {
        try (JsonParser parser = factory.createParser(ObjectReadContext.empty(), json)) {
            parser.nextToken();
            return readValue(parser, path, differences);
        } catch (Exception e) {
            differences.add("invalid JSON: " + e.getMessage());
            return null;
        }
    }

    private Object readValue(JsonParser parser, String path, List<String> differences) {
        JsonToken token = parser.currentToken();
        switch (token) {
            case START_OBJECT -> {
                return readObject(parser, path, differences);
            }
            case START_ARRAY -> {
                return readArray(parser, path, differences);
            }
            case VALUE_STRING -> {
                return parser.getString();
            }
            case VALUE_NUMBER_INT, VALUE_NUMBER_FLOAT -> {
                return parser.getDecimalValue();
            }
            case VALUE_TRUE -> {
                return Boolean.TRUE;
            }
            case VALUE_FALSE -> {
                return Boolean.FALSE;
            }
            case VALUE_NULL -> {
                return NULL;
            }
            default -> throw new IllegalStateException("Unexpected token " + token);
        }
    }

    private Map<String, Object> readObject(JsonParser parser, String path, List<String> differences) {
        Map<String, Object> object = new LinkedHashMap<>();
        while (parser.nextToken() == JsonToken.PROPERTY_NAME) {
            String name = parser.currentName();
            parser.nextToken();
            String childPath = path + "/" + name;
            Object value = readValue(parser, childPath, differences);
            if (object.containsKey(name)) {
                differences.add(childPath + ": duplicate property");
            }
            object.put(name, value);
        }
        return object;
    }

    private List<Object> readArray(JsonParser parser, String path, List<String> differences) {
        List<Object> array = new ArrayList<>();
        while (parser.nextToken() != JsonToken.END_ARRAY) {
            array.add(readValue(parser, path + "/" + array.size(), differences));
        }
        return array;
    }

    @SuppressWarnings("unchecked")
    private static void diff(String path, Object expected, Object actual, List<String> differences) {
        if (differences.size() >= MAX_DIFFERENCES) {
            return;
        }
        if (expected instanceof Map && actual instanceof Map) {
            diffObjects(path, (Map<String, Object>) expected, (Map<String, Object>) actual, differences);
        } else if (expected instanceof List && actual instanceof List) {
            diffArrays(path, (List<Object>) expected, (List<Object>) actual, differences);
        } else if (!isSameScalar(expected, actual)) {
            differences.add(path + ": expected " + expected + ", got " + actual);
        }
    }

    private static boolean isSameScalar(Object expected, Object actual) {
        if (expected instanceof BigDecimal expectedNumber && actual instanceof BigDecimal actualNumber) {
            // regardless of the scale
            return expectedNumber.compareTo(actualNumber) == 0;
        }
        return Objects.equals(expected, actual);
    }

    private static void diffObjects(
            String path, Map<String, Object> expected, Map<String, Object> actual, List<String> differences) {
        Set<String> names = new LinkedHashSet<>(expected.keySet());
        names.addAll(actual.keySet());
        for (String name : names) {
            String childPath = path + "/" + name;
            if (!expected.containsKey(name)) {
                differences.add(childPath + ": unexpected " + actual.get(name));
            } else if (!actual.containsKey(name)) {
                differences.add(childPath + ": missing, expected " + expected.get(name));
            } else {
                diff(childPath, expected.get(name), actual.get(name), differences);
            }
        }
    }

    private static void diffArrays(String path, List<Object> expected, List<Object> actual, List<String> differences) {
        if (expected.size() != actual.size()) {
            differences.add(path + ": expected " + expected.size() + " elements, got " + actual.size());
            return;
        }
        for (int i = 0; i < expected.size(); i++) {
            diff(path + "/" + i, expected.get(i), actual.get(i), differences);
        }
    }
}
