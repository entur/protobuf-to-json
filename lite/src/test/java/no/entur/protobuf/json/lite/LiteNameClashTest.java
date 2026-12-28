package no.entur.protobuf.json.lite;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.Truth.assertWithMessage;

import com.google.protobuf.CodedOutputStream;
import com.google.protobuf.MessageLite;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.Map;
import java.util.stream.Stream;
import no.entur.protobuf.json.test.names.NameClashProto2.NameClash2;
import no.entur.protobuf.json.test.names.NameClashProto3.NameClash3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Fields next to a field which has an accessor with their name must be written with their own value.
 */
public class LiteNameClashTest {

    private static final Map<String, MessageLite> PROTOTYPES = Map.of(
            "name_clash.NameClash2", NameClash2.getDefaultInstance(),
            "name_clash.NameClash3", NameClash3.getDefaultInstance());

    static Stream<Arguments> messages() throws Exception {
        return LiteTestSupport.readMessages("/payloads/name-clash-messages.tsv").stream()
                .map(columns -> Arguments.of(columns[0], columns[1], columns[2], columns[3]));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("messages")
    public void sameAsJsonFormat(String name, String type, String base64, String json) throws Exception {
        MessageLite message = PROTOTYPES
                .get(type)
                .getParserForType()
                .parseFrom(Base64.getDecoder().decode(base64));

        String actual = LiteTestSupport.writer().writeAsString(message);

        assertWithMessage(name).that(LiteTestSupport.readTree(actual)).isEqualTo(LiteTestSupport.readTree(json));
    }

    @Test
    public void filtersTheMapNextToAFieldWithItsAccessorName() {
        NameClash3 message = NameClash3.newBuilder()
                .setFoo("foo")
                .putFooMap("user", "u")
                .putFooMap("password", "secret")
                .build();

        String json = LiteTestSupport.newBuilder()
                .withAnonymizePaths("$.fooMap.password")
                .build()
                .writeAsString(message);

        assertThat(json).isEqualTo("{\"foo\":\"foo\",\"fooMap\":{\"user\":\"u\",\"password\":\"*\"}}");
    }

    @Test
    public void unknownEnumValuesNextToAFieldWithTheirAccessorName() throws Exception {
        // not with the setters, whose names depend on the version of protoc
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CodedOutputStream output = CodedOutputStream.newInstance(bytes);
        output.writeEnum(NameClash3.KIND_FIELD_NUMBER, 5);
        output.writeInt32(NameClash3.KIND_VALUE_FIELD_NUMBER, 6);
        output.writeEnum(NameClash3.STATUS_FIELD_NUMBER, 7);
        output.writeInt32(NameClash3.STATUS_VALUE_FIELD_NUMBER, 8);
        output.flush();
        NameClash3 message = NameClash3.parseFrom(bytes.toByteArray());

        assertThat(LiteTestSupport.writer().writeAsString(message))
                .isEqualTo("{\"kind\":5,\"kindValue\":[6],\"status\":[7],\"statusValue\":8}");
    }
}
