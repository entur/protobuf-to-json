package no.entur.protobuf.json;

import com.google.protobuf.MessageOrBuilder;
import com.google.protobuf_test_messages.proto3.TestMessagesProto3.TestAllTypesProto3;
import no.entur.protobuf.json.jsonformat.JsonFormatComparison;
import no.entur.protobuf.json.stream.CodedOutputStreamProtobufJsonWriter;
import no.entur.protobuf.json.stream.StreamingAssertions;
import no.entur.protobuf.json.test.RandomMessages;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JsonGenerator;

public class CodedOutputStreamJsonFormatConformanceTest extends AbstractJsonFormatConformanceTest {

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

    @Test
    public void verify() {
        JsonFormatComparison comparison = TestSupport.comparison(writer());
        comparison.verify(new RandomMessages(1).fill(TestAllTypesProto3.newBuilder()));
    }
}
