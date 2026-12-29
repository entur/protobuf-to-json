package no.entur.protobuf.json.filter;

import static com.google.common.truth.Truth.assertWithMessage;

import java.io.ByteArrayOutputStream;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.ObjectWriteContext;
import tools.jackson.core.json.JsonFactory;

/**
 * The size calculations must match what the Jackson 2 and Jackson 3 generators write, with default settings.
 */
public class JsonOutputSizeTest {

    private static final JsonFactory JACKSON3 = new JsonFactory();
    private static final com.fasterxml.jackson.core.JsonFactory JACKSON2 = new com.fasterxml.jackson.core.JsonFactory();

    @Test
    public void strings() throws Exception {
        for (String value : allRandomStrings()) {
            char[] chars = value.toCharArray();

            assertSize(value, JsonOutputSize.getQuotedSize(value, true), jackson3Bytes(g -> g.writeString(value)));
            assertSize(value, JsonOutputSize.getQuotedSize(value, false), jackson3Chars(g -> g.writeString(value)));
            assertSize(value, JsonOutputSize.getQuotedSize(value, false), jackson2Chars(g -> g.writeString(value)));
            assertSize(
                    value,
                    JsonOutputSize.getQuotedSize(value, true),
                    jackson3Bytes(g -> g.writeString(chars, 0, chars.length)));
        }
    }

    /**
     * Jackson 2 escapes surrogates when writing strings as UTF-8, unless configured to combine them.
     */
    @Test
    public void stringsWithEscapedSurrogates() throws Exception {
        for (String value : allRandomStrings()) {
            assertSize(
                    value, JsonOutputSize.getQuotedSize(value, true, true), jackson2Bytes(g -> g.writeString(value)));
            assertSize(
                    value,
                    JsonOutputSize.getQuotedSize(value, true, false),
                    jackson2CombinedBytes(g -> g.writeString(value)));
        }
    }

    @Test
    public void utf8Strings() throws Exception {
        for (String value : randomStrings()) {
            byte[] utf8 = value.getBytes(StandardCharsets.UTF_8);
            int byteSize = JsonOutputSize.getQuotedUtf8Size(utf8, 0, utf8.length, true);
            int charSize = JsonOutputSize.getQuotedUtf8Size(utf8, 0, utf8.length, false);

            assertSize(value, byteSize, jackson3Bytes(g -> g.writeUTF8String(utf8, 0, utf8.length)));
            assertSize(value, byteSize, jackson2Bytes(g -> g.writeUTF8String(utf8, 0, utf8.length)));
            assertSize(value, charSize, jackson3Chars(g -> g.writeString(value)));
        }
    }

    @Test
    public void names() throws Exception {
        // the brackets and the value
        int otherSize = "{1}".length();
        for (String name : allRandomStrings()) {
            Jackson3Write jackson3Object = g -> {
                g.writeStartObject();
                g.writeName(name);
                g.writeNumber(1);
                g.writeEndObject();
            };
            Jackson2Write jackson2Object = g -> {
                g.writeStartObject();
                g.writeFieldName(name);
                g.writeNumber(1);
                g.writeEndObject();
            };

            assertSize(name, JsonOutputSize.getNameSize(name, true) + otherSize, jackson3Bytes(jackson3Object));
            assertSize(name, JsonOutputSize.getNameSize(name, false) + otherSize, jackson2Chars(jackson2Object));
            assertSize(name, JsonOutputSize.getNameSize(name, true, true) + otherSize, jackson2Bytes(jackson2Object));
        }
    }

    @Test
    public void rawValues() throws Exception {
        for (String value : randomStrings()) {
            String raw = "\"" + value + "\"";
            assertSize(value, JsonOutputSize.getRawSize(raw, true), jackson3Bytes(g -> g.writeRawValue(raw)));
            assertSize(value, JsonOutputSize.getRawSize(raw, false), jackson3Chars(g -> g.writeRawValue(raw)));
        }
    }

    @Test
    public void numbersAroundPowersOfTenAndLimits() throws Exception {
        long[] values = {
            0,
            1,
            -1,
            9,
            10,
            -10,
            99,
            100,
            Integer.MAX_VALUE,
            Integer.MIN_VALUE,
            1L + Integer.MAX_VALUE,
            9_999_999_999L,
            10_000_000_000L,
            123_456_789_012_345_678L,
            -999_999_999_999_999_999L,
            Long.MAX_VALUE,
            Long.MIN_VALUE,
            Long.MIN_VALUE + 1
        };
        for (long value : values) {
            assertSize(Long.toString(value), JsonOutputSize.getSize(value), jackson3Chars(g -> g.writeNumber(value)));
        }
    }

    @Test
    public void randomNumbers() throws Exception {
        Random random = new Random(1);
        for (int i = 0; i < 10000; i++) {
            long value = random.nextLong() >> random.nextInt(64);
            assertSize(Long.toString(value), JsonOutputSize.getSize(value), jackson3Chars(g -> g.writeNumber(value)));
            int intValue = (int) value;
            assertSize(
                    Integer.toString(intValue),
                    JsonOutputSize.getSize(intValue),
                    jackson2Chars(g -> g.writeNumber(intValue)));
        }
    }

    private static List<String> randomStrings() {
        Random random = new Random(1);
        List<String> values = new ArrayList<>();
        for (int i = 0; i < 5000; i++) {
            values.add(RandomStrings.randomString(random, random.nextInt(20)));
        }
        return values;
    }

    /** also with surrogates which are not part of a pair, and strings which are longer than the buffers of the generators */
    private static List<String> allRandomStrings() {
        Random random = new Random(2);
        List<String> values = randomStrings();
        for (int i = 0; i < 5000; i++) {
            values.add(RandomStrings.randomStringWithUnpairedSurrogates(random, random.nextInt(20)));
        }
        for (int i = 0; i < 100; i++) {
            values.add(RandomStrings.randomStringWithUnpairedSurrogates(random, 10000 + random.nextInt(10000)));
        }
        return values;
    }

    private static void assertSize(String value, int calculated, int written) {
        assertWithMessage(RandomStrings.escape(value)).that(calculated).isEqualTo(written);
    }

    interface Jackson3Write {
        void write(JsonGenerator generator) throws Exception;
    }

    interface Jackson2Write {
        void write(com.fasterxml.jackson.core.JsonGenerator generator) throws Exception;
    }

    private static int jackson3Bytes(Jackson3Write write) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (JsonGenerator generator = JACKSON3.createGenerator(ObjectWriteContext.empty(), output)) {
            write.write(generator);
        }
        return output.size();
    }

    private static int jackson3Chars(Jackson3Write write) throws Exception {
        StringWriter output = new StringWriter();
        try (JsonGenerator generator = JACKSON3.createGenerator(ObjectWriteContext.empty(), output)) {
            write.write(generator);
        }
        return output.getBuffer().length();
    }

    private static int jackson2Bytes(Jackson2Write write) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (com.fasterxml.jackson.core.JsonGenerator generator = JACKSON2.createGenerator(output)) {
            write.write(generator);
        }
        return output.size();
    }

    private static int jackson2CombinedBytes(Jackson2Write write) throws Exception {
        com.fasterxml.jackson.core.JsonFactory factory = com.fasterxml.jackson.core.JsonFactory.builder()
                .enable(com.fasterxml.jackson.core.json.JsonWriteFeature.COMBINE_UNICODE_SURROGATES_IN_UTF8)
                .build();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (com.fasterxml.jackson.core.JsonGenerator generator = factory.createGenerator(output)) {
            write.write(generator);
        }
        return output.size();
    }

    private static int jackson2Chars(Jackson2Write write) throws Exception {
        StringWriter output = new StringWriter();
        try (com.fasterxml.jackson.core.JsonGenerator generator = JACKSON2.createGenerator(output)) {
            write.write(generator);
        }
        return output.getBuffer().length();
    }
}
