package no.entur.protobuf.json.filter;

import static com.google.common.truth.Truth.assertWithMessage;

import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import no.entur.protobuf.json.path.OverlappingPaths;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.ObjectWriteContext;
import tools.jackson.core.json.JsonFactory;

/**
 * Filtering via {@linkplain FilterContext} gives the same output as the {@linkplain ReferenceFilter}, for random documents and
 * filters.
 */
public class FilterContextConformanceTest {

    private static final JsonFactory FACTORY = new JsonFactory();

    private static final String[] KEYS = {"a", "b", "c", "name", "password", "æøå", "x/y", "@type", "k\"ey", "\ud83dx"};

    // some of these are matched by OverlappingPaths
    private static final String[] OVERLAPPING_KEYS = {
        "a", "b", "c", "section1", "section2", "own1", "own2", "key1", "key2"
    };

    private static final String[] PATHS = {
        "$.a",
        "$.b",
        "$.a.b",
        "$.a.c",
        "$.b.c",
        "$.*.a",
        "$.a.*",
        "$.*.b.c",
        "$..password",
        "$..name",
        "$..æøå",
        "$..x/y",
        "$.x/y",
        "$.@type",
        "$.c.*.a",
        "$.a.b.c",
        "$.*",
        "$.k\"ey"
    };

    private static final String[] TRUNCATE_MESSAGES = {JsonFilter.DEFAULT_TRUNCATE_MESSAGE, "", "…", "✂️😀", "\"\n"};

    private static final int[] MAX_STRING_LENGTHS = {-1, -1, 0, 1, 2, 5, 10};

    @Test
    public void sameAsReferenceFilter() {
        Random random = new Random(1);
        int compared = 0;
        for (int i = 0; i < 20000; i++) {
            String json = randomJson(random, KEYS);

            List<String> anonymizes = randomPaths(random, 3);
            List<String> prunes = randomPaths(random, 2);
            int maxStringLength = MAX_STRING_LENGTHS[random.nextInt(MAX_STRING_LENGTHS.length)];
            int maxSize = randomMaxSize(random, json);
            boolean hasPaths = !anonymizes.isEmpty() || !prunes.isEmpty();
            boolean hasLimits = maxStringLength != -1 || maxSize != -1;
            if (hasPaths || hasLimits) {
                assertSameAsReferenceFilter(json, anonymizes, prunes, maxStringLength, maxSize);
                compared++;
            }
        }
        assertWithMessage("compared").that(compared).isGreaterThan(15000);
    }

    /**
     * With so many overlapping wildcards that they are not merged into one tree, but resolved while filtering.
     */
    @Test
    public void sameAsReferenceFilterWithManyOverlappingWildcards() {
        Random random = new Random(2);
        int filtered = 0;
        for (int i = 0; i < 3000; i++) {
            String json = randomJson(random, OVERLAPPING_KEYS);
            List<String> anonymizes = randomPaths(random, 4);
            List<String> prunes = randomPaths(random, 4);
            // would cover all the other paths
            anonymizes.remove("$.*");
            prunes.remove("$.*");
            String withoutOverlapping = filterPaths(json, anonymizes, prunes);
            anonymizes.addAll(OverlappingPaths.create());
            OverlappingPaths.assertNotMerged(anonymizes, prunes);
            if (!filterPaths(json, anonymizes, prunes).equals(withoutOverlapping)) {
                filtered++;
            }
            assertSameAsReferenceFilter(json, anonymizes, prunes, -1, randomMaxSize(random, json));
        }
        assertWithMessage("filtered by the overlapping paths").that(filtered).isGreaterThan(200);
    }

    private static String filterPaths(String json, List<String> anonymizes, List<String> prunes) {
        return new ReferenceFilter(anonymizes, prunes, -1, -1).process(json, ReferenceFilter.CHARS);
    }

    private static void assertSameAsReferenceFilter(
            String json, List<String> anonymizes, List<String> prunes, int maxStringLength, int maxSize) {
        String description = json + " anonymize " + anonymizes + " prune " + prunes + " max string length "
                + maxStringLength + " max size " + maxSize;
        for (String truncateMessage : TRUNCATE_MESSAGES) {
            assertSameAsReferenceFilter(
                    json, anonymizes, prunes, maxStringLength, maxSize, truncateMessage, description);
            if (maxStringLength == -1) {
                // the message is not used
                return;
            }
        }
    }

    private static void assertSameAsReferenceFilter(
            String json,
            List<String> anonymizes,
            List<String> prunes,
            int maxStringLength,
            int maxSize,
            String truncateMessage,
            String description) {

        ReferenceFilter expectedFilter = new ReferenceFilter(
                anonymizes,
                prunes,
                maxStringLength,
                maxSize,
                JsonFilter.DEFAULT_ANONYMIZE_RAW_JSON_VALUE,
                JsonFilter.DEFAULT_PRUNE_RAW_JSON_VALUE,
                truncateMessage);
        JsonFilter filter = new JsonFilter(
                maxStringLength,
                maxSize,
                anonymizes,
                prunes,
                JsonFilter.DEFAULT_ANONYMIZE_RAW_JSON_VALUE,
                JsonFilter.DEFAULT_PRUNE_RAW_JSON_VALUE,
                truncateMessage);

        String expectedChars = expectedFilter.process(json, ReferenceFilter.CHARS);
        assertWithMessage(description).that(TokenReplay.toChars(json, filter)).isEqualTo(expectedChars);

        String expectedBytes = expectedFilter.process(json, ReferenceFilter.UTF8);
        assertWithMessage(description).that(TokenReplay.toBytes(json, filter)).isEqualTo(expectedBytes);

        // a scalar root value is always kept
        boolean scalarRoot = !json.startsWith("{") && !json.startsWith("[");
        if (maxSize != -1 && !scalarRoot) {
            assertWithMessage(description).that(expectedChars.length()).isAtMost(maxSize);
            assertWithMessage(description)
                    .that(expectedBytes.getBytes(StandardCharsets.UTF_8).length)
                    .isAtMost(maxSize);
        }
    }

    private static int randomMaxSize(Random random, String json) {
        if (random.nextInt(3) == 0) {
            return -1;
        }
        return 2 + random.nextInt(json.getBytes(StandardCharsets.UTF_8).length + 4);
    }

    private static List<String> randomPaths(Random random, int max) {
        List<String> paths = new ArrayList<>(Arrays.asList(PATHS));
        Collections.shuffle(paths, random);
        return new ArrayList<>(paths.subList(0, random.nextInt(max + 1)));
    }

    private static String randomJson(Random random, String[] names) {
        StringWriter output = new StringWriter();
        try (JsonGenerator generator = FACTORY.createGenerator(ObjectWriteContext.empty(), output)) {
            int kind = random.nextInt(10);
            if (kind < 8) {
                writeObject(random, generator, names, 0);
            } else if (kind == 8) {
                writeArray(random, generator, names, 0);
            } else {
                writeValue(random, generator, names, 3);
            }
        }
        return output.toString();
    }

    private static void writeObject(Random random, JsonGenerator generator, String[] names, int depth) {
        generator.writeStartObject();
        List<String> keys = new ArrayList<>(Arrays.asList(names));
        Collections.shuffle(keys, random);
        int count = random.nextInt(5);
        for (int i = 0; i < count; i++) {
            generator.writeName(keys.get(i));
            writeValue(random, generator, names, depth + 1);
        }
        generator.writeEndObject();
    }

    private static void writeArray(Random random, JsonGenerator generator, String[] names, int depth) {
        generator.writeStartArray();
        int count = random.nextInt(4);
        for (int i = 0; i < count; i++) {
            writeValue(random, generator, names, depth + 1);
        }
        generator.writeEndArray();
    }

    private static void writeValue(Random random, JsonGenerator generator, String[] names, int depth) {
        int kind;
        if (depth >= 3) {
            // only scalars
            kind = 2 + random.nextInt(6);
        } else {
            kind = random.nextInt(8);
        }
        switch (kind) {
            case 0 -> writeObject(random, generator, names, depth);
            case 1 -> writeArray(random, generator, names, depth);
            case 2, 3 ->
                generator.writeString(RandomStrings.randomStringWithUnpairedSurrogates(random, random.nextInt(25)));
            case 4 -> generator.writeNumber(random.nextInt(2000) - 1000);
            case 5 -> generator.writeNumber(random.nextDouble() * 1000);
            case 6 -> generator.writeBoolean(random.nextBoolean());
            default -> generator.writeNull();
        }
    }
}
