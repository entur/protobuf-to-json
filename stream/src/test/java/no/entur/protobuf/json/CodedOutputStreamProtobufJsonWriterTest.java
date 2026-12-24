package no.entur.protobuf.json;

import com.google.protobuf.MessageOrBuilder;
import no.entur.protobuf.json.stream.CodedOutputStreamProtobufJsonWriter;
import no.entur.protobuf.json.stream.StreamingAssertions;
import org.junit.jupiter.api.BeforeAll;
import tools.jackson.core.JsonGenerator;

public class CodedOutputStreamProtobufJsonWriterTest extends AbstractProtobufJsonWriterTest {

    @BeforeAll
    public static void streamWritersDoNotDelegate() {
        StreamingAssertions.assertStreamWritersDoNotDelegate();
    }

    private final ProtobufJsonWriter<MessageOrBuilder, JsonGenerator> writer =
            CodedOutputStreamProtobufJsonWriter.newBuilder()
                    .withTypeRegistry(TestSupport.TYPE_REGISTRY)
                    .build();

    @Override
    protected ProtobufJsonWriter<MessageOrBuilder, JsonGenerator> writer() {
        return writer;
    }
}
