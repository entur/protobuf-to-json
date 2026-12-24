# Contributing

## Build

You need Java 25. The first command compiles, tests and packages all modules, the second fixes the format of the code:

```bash
./mvnw verify
./mvnw spotless:apply
```

A single module, with what it depends on: `./mvnw verify -pl transcode -am`.

## A tour of the code

All writers implement `ProtobufJsonWriter`, and have a builder with the same filter options. Each has two versions: one without
filtering, which is as fast as possible, and one with. They write the same JSON, but read the message in different ways:

| Module | Start reading at | How it reads the message |
|---|---|---|
| `transcode` | `TranscodingProtobufJsonWriter` | serializes it to bytes, and reads those field by field |
| `accessor` | `MessageWriters`, and [its README](accessor/README.md) | with code generated for each message type, which calls the getters |
| `stream` | `CodedOutputStreamProtobufJsonWriter`, then `AbstractJsonSink` | lets protobuf serialize it, to a `CodedOutputStream` which writes JSON |
| `lite` | `LiteProtobufJsonWriter` | with reflection over the getters, for protobuf lite |

What they share:

- `path` matches paths such as `$.customer.name` while a message is written
- `api` has the builder options, and `FilterContext`, which decides what fits within the max size
- the `plan` package in `transcode` has what must be known about each message type (`MessagePlan`), and writes single values
  (`JsonValues`, and `FilteredJsonValues` with filtering)

The `accessor` and `stream` writers fall back to `transcode` for messages they cannot handle.

How the output is tested: without filtering it must be the same as protobuf's `JsonFormat`, and with filtering the same as
`ReferenceFilter`, a simple and slow implementation of the filters, applied to the unfiltered output. Both are checked with random
messages, in abstract test classes which each writer extends.

## Code style

Spotless checks the format in every build. It does not check the rest, so keep an eye on these in reviews:

- no ternaries (`a ? b : c`): use `if`, or a method with a good name
- at most two `&&` or `||` in a condition: give the parts names, such as `isPublicGetter(method)`
- no assignments within conditions or other expressions
- methods of at most 60 lines, which do one thing
- names which say what something is; no single letters, except for loop indexes
- enums for states, rather than numbers or several booleans
- tests use [Truth](https://truth.dev): `assertThat(actual).isEqualTo(expected)`. Use JUnit's `assertThrows` for exceptions
- a comment explains why, when the code cannot

The writers are fast because of details which can look odd, such as strings copied to a `char[]`. Such places have a comment. Run the
[benchmarks](benchmarks/README.md) before and after changing code which runs for every value.

## Upgrading protobuf

See [docs/protobuf-upgrades.md](docs/protobuf-upgrades.md).
