package no.entur.protobuf.json.stream;

/**
 * The two kinds of stream writers, which are checked separately, so that an application which uses only one of them does not load
 * the classes of the other.
 */

enum SinkType {
    /** {@linkplain CodedOutputStreamJsonSink} */
    UNFILTERED,
    /** {@linkplain FilteringCodedOutputStreamJsonSink} */
    FILTERING
}
