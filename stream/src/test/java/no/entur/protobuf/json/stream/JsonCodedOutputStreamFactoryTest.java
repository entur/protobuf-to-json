package no.entur.protobuf.json.stream;

import com.google.protobuf.CodedOutputStream;
import com.google.protobuf.Timestamp;
import org.junit.jupiter.api.Test;

import java.lang.invoke.MethodHandle;
import java.util.List;

import static com.google.common.truth.Truth.assertThat;

public class JsonCodedOutputStreamFactoryTest {

    @Test
    public void definesConstructor() throws Throwable {
        MethodHandle constructor = JsonCodedOutputStreamGenerator.defineConstructor();
        assertThat(constructor.type().returnType()).isEqualTo(CodedOutputStream.class);
        assertThat(constructor.type().parameterList()).containsExactly(CodedOutputStreamSink.class);

        JsonCodedOutputStreamFactory.verify(SinkType.UNFILTERED);
        JsonCodedOutputStreamFactory.verify(SinkType.FILTERING);
    }

    @Test
    public void isAvailableWithThisProtobufVersion() {
        // otherwise the writers delegate to the transcoding writers, and the tests of the stream writers test those instead
        assertThat(JsonCodedOutputStreamFactory.isAvailable(SinkType.UNFILTERED)).isTrue();
        assertThat(JsonCodedOutputStreamFactory.isAvailable(SinkType.FILTERING)).isTrue();
    }

    @Test
    public void forwardsWritesToTheSink() throws Exception {
        List<String> calls = CallRecorder.record(Timestamp.newBuilder().setSeconds(1).setNanos(2).build());

        // writeInt64 is final, and calls writeUInt64
        assertThat(calls).containsExactly("writeUInt64(1, 1)", "writeInt32(2, 2)").inOrder();
    }
}
