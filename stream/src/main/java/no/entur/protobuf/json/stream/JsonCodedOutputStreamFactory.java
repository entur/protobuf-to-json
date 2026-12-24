package no.entur.protobuf.json.stream;

import com.google.protobuf.CodedOutputStream;
import java.lang.invoke.MethodHandle;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Factory for {@linkplain CodedOutputStream}s which forward all writes to a {@linkplain CodedOutputStreamSink}, so that
 * the generated (reflection-free) serialization code of a message can drive JSON output. See
 * {@linkplain JsonCodedOutputStreamGenerator} for the class.
 * <br><br>
 * If the class cannot be generated, e.g. for an incompatible protobuf version, or if protobuf is loaded by a class loader
 * which cannot see this library, or if the sinks do not handle how this protobuf version writes messages (see
 * {@linkplain CodedOutputStreamConventions}), the writers delegate to the transcoding writers, which write the same JSON
 * (more slowly), rather than fail or drop or garble fields. This is checked once for the unfiltered and once for the
 * filtering writers, when the first such writer is created, and logged as a warning (see {@linkplain #isAvailable(SinkType)}).
 */
final class JsonCodedOutputStreamFactory {

    private static final Logger LOGGER = Logger.getLogger(JsonCodedOutputStreamFactory.class.getName());

    private static final MethodHandle CONSTRUCTOR;
    private static final Throwable FAILURE;

    static {
        MethodHandle constructor = null;
        Throwable failure = null;
        try {
            constructor = JsonCodedOutputStreamGenerator.defineConstructor();

            // smoke test: resolves the sink interface from protobuf's class loader
            CodedOutputStream output =
                    (CodedOutputStream) constructor.invokeExact((CodedOutputStreamSink) new NoopSink());
            output.writeInt32(1, 1);
        } catch (Throwable e) {
            constructor = null;
            failure = e;
        }
        CONSTRUCTOR = constructor;
        FAILURE = failure;
    }

    private JsonCodedOutputStreamFactory() {}

    /**
     * Check that JSON-writing {@linkplain CodedOutputStream}s can be created, and that a sink handles how this protobuf
     * version writes messages to it.
     *
     * @param sinkType the sink to check
     * @throws IllegalStateException if not
     */
    static void verify(SinkType sinkType) {
        verifyConstructor();
        CodedOutputStreamConventions.verify(sinkType);
    }

    /**
     * Whether the unfiltered or the filtering stream writers can write messages themselves (see {@linkplain #verify(SinkType)}).
     * Checked once for each, when the first such writer is created. If not, the reason is logged once as a warning, and the
     * writers delegate to the transcoding writers.
     *
     * @param sinkType the sink the writer uses
     * @return true if JSON-writing {@linkplain CodedOutputStream}s can be used
     */
    static boolean isAvailable(SinkType sinkType) {
        if (sinkType == SinkType.FILTERING) {
            return FilteringAvailability.AVAILABLE;
        }
        return UnfilteredAvailability.AVAILABLE;
    }

    /**
     * Run a check, and log a warning if it fails.
     *
     * @param check the check, e.g. {@linkplain #verify(SinkType)}
     * @return true if the check passed
     */
    static boolean check(Runnable check) {
        try {
            check.run();
            return true;
        } catch (RuntimeException | LinkageError e) {
            LOGGER.log(
                    Level.WARNING,
                    "The CodedOutputStream writers cannot write messages with this protobuf version and class loader, "
                            + "and delegate to the transcoding writers, which write the same JSON more slowly",
                    e);
            return false;
        }
    }

    // the convention check creates sinks, which use the constructor, so it is checked after the factory is initialized

    private static final class UnfilteredAvailability {

        private static final boolean AVAILABLE = check(() -> verify(SinkType.UNFILTERED));

        private UnfilteredAvailability() {}
    }

    private static final class FilteringAvailability {

        private static final boolean AVAILABLE = check(() -> verify(SinkType.FILTERING));

        private FilteringAvailability() {}
    }

    private static void verifyConstructor() {
        if (CONSTRUCTOR == null) {
            throw new IllegalStateException(
                    "Unable to generate a JSON-writing CodedOutputStream for this protobuf version and class loader",
                    FAILURE);
        }
    }

    static CodedOutputStream create(CodedOutputStreamSink sink) {
        // not verify(SinkType): the convention check creates sinks
        verifyConstructor();
        try {
            return (CodedOutputStream) CONSTRUCTOR.invokeExact(sink);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }
}
