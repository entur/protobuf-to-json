package no.entur.protobuf.json;

import com.google.protobuf.MessageOrBuilder;
import no.entur.protobuf.json.stream.CodedOutputStreamProtobufJsonWriter;
import no.entur.protobuf.json.stream.StreamingAssertions;
import org.junit.jupiter.api.BeforeAll;
import tools.jackson.core.JsonGenerator;

public class CodedOutputStreamProtobufJacksonConformanceTest extends AbstractProtobufJacksonConformanceTest {

    @BeforeAll
    public static void streamWritersDoNotDelegate() {
        StreamingAssertions.assertStreamWritersDoNotDelegate();
    }

    @Override
    protected ProtobufJsonWriter<MessageOrBuilder, JsonGenerator> writer() {
        return CodedOutputStreamProtobufJsonWriter.newBuilder()
                .withTypeRegistry(TestSupport.TYPE_REGISTRY)
                .build();
    }
}
