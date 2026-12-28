package no.entur.protobuf.json.accessor;

import static java.lang.constant.ConstantDescs.CD_String;
import static java.lang.constant.ConstantDescs.CD_int;
import static java.lang.constant.ConstantDescs.CD_void;
import static no.entur.protobuf.json.accessor.MessageWriterCode.BOOTSTRAP;
import static no.entur.protobuf.json.accessor.MessageWriterCode.CD_EnumNames;
import static no.entur.protobuf.json.accessor.MessageWriterCode.CD_JsonGenerator;
import static no.entur.protobuf.json.accessor.MessageWriterCode.CD_SerializableString;
import static no.entur.protobuf.json.accessor.MessageWriterCode.CD_Values;
import static no.entur.protobuf.json.accessor.MessageWriterCode.CD_Writer;
import static no.entur.protobuf.json.accessor.MessageWriterCode.desc;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;
import java.lang.constant.DynamicCallSiteDesc;
import java.lang.constant.MethodTypeDesc;
import no.entur.protobuf.json.accessor.MessageAccessors.Field;

/**
 * Emits the code for the fields of an unfiltered writer.
 */
final class UnfilteredFieldCodeEmitter extends FieldCodeEmitter {

    // slots of the parameters
    private final int generator;
    private final int writer;

    // locals, allocated when first used
    private int count = NOT_ALLOCATED;
    private int index = NOT_ALLOCATED;

    UnfilteredFieldCodeEmitter(MessageWriterCode writerCode, CodeBuilder code, int generator, int message, int writer) {
        super(writerCode, code, message);
        this.generator = generator;
        this.writer = writer;
    }

    @Override
    void emitSingularValue(Field field, Runnable loadValue, Label skip) {
        writeValue(field, () -> loadName(field), loadValue);
    }

    @Override
    void emitRepeated(Field field) {
        count = allocate(count, TypeKind.INT);
        index = allocate(index, TypeKind.INT);

        Label skip = code.newLabel();
        Label loop = code.newLabel();
        Label end = code.newLabel();

        loadCount(field);
        code.istore(count).iload(count).ifeq(skip).aload(generator);
        loadName(field);
        code.invokestatic(CD_Values, "startArray", MethodTypeDesc.of(CD_void, CD_JsonGenerator, CD_SerializableString))
                .iconst_0()
                .istore(index)
                .labelBinding(loop)
                .iload(index)
                .iload(count)
                .if_icmpge(end);
        writeValue(field, code::aconst_null, () -> loadElement(field, index));
        code.iinc(index, 1)
                .goto_(loop)
                .labelBinding(end)
                .aload(generator)
                .invokestatic(CD_Values, "endArray", MethodTypeDesc.of(CD_void, CD_JsonGenerator))
                .labelBinding(skip);
    }

    @Override
    void emitMap(Field field) {
        allocateEntryLocals();

        Label skip = code.newLabel();
        Label loop = code.newLabel();
        Label end = code.newLabel();

        loadCount(field);
        code.ifeq(skip).aload(generator);
        loadName(field);
        code.invokestatic(
                CD_Values, "startObject", MethodTypeDesc.of(CD_void, CD_JsonGenerator, CD_SerializableString));
        startIteration(field, loop, end);
        code.aload(generator);
        loadKey(field);
        code.invokestatic(CD_Values, "writeKey", MethodTypeDesc.of(CD_void, CD_JsonGenerator, CD_String));
        writeValue(field, code::aconst_null, () -> loadEntryValue(field));
        code.goto_(loop)
                .labelBinding(end)
                .aload(generator)
                .invokestatic(CD_Values, "endObject", MethodTypeDesc.of(CD_void, CD_JsonGenerator))
                .labelBinding(skip);
    }

    /**
     * Write a value: generator, name, value (and writer).
     */
    private void writeValue(Field field, Runnable loadName, Runnable loadValue) {
        code.aload(generator);
        loadName.run();
        switch (field.kind) {
            case MESSAGE -> {
                loadValue.run();
                code.aload(writer)
                        .invokedynamic(
                                DynamicCallSiteDesc.of(BOOTSTRAP, "write", writerCode.writeType(desc(field.type))));
            }
            case WELL_KNOWN -> {
                loadValue.run();
                code.aload(writer)
                        .invokestatic(
                                CD_Values,
                                AccessorJsonValues.getWriteMethodName(field.wellKnownType),
                                MethodTypeDesc.of(
                                        CD_void, CD_JsonGenerator, CD_SerializableString, desc(field.type), CD_Writer));
            }
            case ENUM, CLOSED_ENUM -> {
                writerCode.loadConstant(code, enumNames(field), CD_EnumNames);
                loadValue.run();
                code.invokestatic(
                        CD_Values,
                        "writeEnum",
                        MethodTypeDesc.of(CD_void, CD_JsonGenerator, CD_SerializableString, CD_EnumNames, CD_int));
            }
            default -> {
                loadValue.run();
                code.invokestatic(
                        CD_Values,
                        scalarMethod(field.kind),
                        MethodTypeDesc.of(CD_void, CD_JsonGenerator, CD_SerializableString, valueDesc(field)));
            }
        }
    }
}
