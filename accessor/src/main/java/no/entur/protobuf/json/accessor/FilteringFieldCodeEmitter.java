package no.entur.protobuf.json.accessor;

import static java.lang.constant.ConstantDescs.CD_String;
import static java.lang.constant.ConstantDescs.CD_boolean;
import static java.lang.constant.ConstantDescs.CD_int;
import static java.lang.constant.ConstantDescs.MTD_void;
import static no.entur.protobuf.json.accessor.MessageWriterCode.BOOTSTRAP;
import static no.entur.protobuf.json.accessor.MessageWriterCode.CD_EnumNames;
import static no.entur.protobuf.json.accessor.MessageWriterCode.CD_FieldInfo;
import static no.entur.protobuf.json.accessor.MessageWriterCode.CD_FilteredJsonValues;
import static no.entur.protobuf.json.accessor.MessageWriterCode.CD_FilteringWriter;
import static no.entur.protobuf.json.accessor.MessageWriterCode.CD_SerializableString;
import static no.entur.protobuf.json.accessor.MessageWriterCode.CD_Values;
import static no.entur.protobuf.json.accessor.MessageWriterCode.desc;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;
import java.lang.constant.DynamicCallSiteDesc;
import java.lang.constant.MethodTypeDesc;
import no.entur.protobuf.json.accessor.MessageAccessors.Field;
import no.entur.protobuf.json.accessor.MessageAccessors.Kind;

/**
 * Emits the code for the fields of a filtering writer. The emitted code jumps to the stop label if writing stopped because of
 * max size.
 */
final class FilteringFieldCodeEmitter extends FieldCodeEmitter {

    // slots of the parameters
    private final int values;
    private final int anonymize;
    private final int writer;

    private final Label stop;

    // locals, allocated when first used
    private int count = NOT_ALLOCATED;
    private int index = NOT_ALLOCATED;
    private int action = NOT_ALLOCATED;
    private int entryAction = NOT_ALLOCATED;
    private int key = NOT_ALLOCATED;

    FilteringFieldCodeEmitter(
            MessageWriterCode writerCode,
            CodeBuilder code,
            int values,
            int message,
            int anonymize,
            int writer,
            Label stop) {
        super(writerCode, code, message);
        this.values = values;
        this.anonymize = anonymize;
        this.writer = writer;
        this.stop = stop;
    }

    // ---- singular fields ----

    @Override
    void emitSingularValue(Field field, Runnable loadValue, Label skip) {
        action = allocate(action, TypeKind.INT);
        if (field.kind == Kind.MESSAGE || field.kind == Kind.WELL_KNOWN) {
            // anonymized messages keep their structure
            filterStructure(field, skip);
            writeFilteredValue(
                    field, () -> loadName(field), () -> loadNameSize(field), loadValue, () -> code.iload(action));
        } else {
            filterScalar(field, skip);
            writeFilteredValue(field, () -> loadName(field), () -> loadNameSize(field), loadValue, code::iconst_0);
        }
        code.ifeq(stop);
    }

    // ---- repeated fields ----

    @Override
    void emitRepeated(Field field) {
        count = allocate(count, TypeKind.INT);
        index = allocate(index, TypeKind.INT);

        Label skip = code.newLabel();
        Label loop = code.newLabel();
        Label end = code.newLabel();

        loadCount(field);
        code.istore(count).iload(count).ifeq(skip);

        action = allocate(action, TypeKind.INT);
        Label stopInArray = code.newLabel();
        filterStructure(field, skip);
        start(field, "startArray");
        code.iconst_0()
                .istore(index)
                .labelBinding(loop)
                .iload(index)
                .iload(count)
                .if_icmpge(end);
        writeFilteredValue(
                field, code::aconst_null, code::iconst_0, () -> loadElement(field, index), () -> code.iload(action));
        code.ifeq(stopInArray).iinc(index, 1).goto_(loop);
        end("endArray", stopInArray, end);
        code.labelBinding(skip);
    }

    // ---- map fields ----

    @Override
    void emitMap(Field field) {
        allocateEntryLocals();

        Label skip = code.newLabel();
        Label loop = code.newLabel();
        Label end = code.newLabel();

        loadCount(field);
        code.ifeq(skip);

        action = allocate(action, TypeKind.INT);
        entryAction = allocate(entryAction, TypeKind.INT);
        key = allocate(key, TypeKind.REFERENCE);
        Label stopInObject = code.newLabel();

        filterStructure(field, skip);
        start(field, "startObject");
        startIteration(field, loop, end);
        loadKey(field);
        code.invokestatic(CD_Values, "keyName", MethodTypeDesc.of(CD_SerializableString, CD_String))
                .astore(key);
        filterEntry(loop, stopInObject);
        writeFilteredValue(
                field,
                () -> code.aload(key),
                this::loadKeySize,
                () -> loadEntryValue(field),
                () -> code.iload(entryAction));
        code.ifeq(stopInObject).goto_(loop);
        end("endObject", stopInObject, end);
        code.labelBinding(skip);
    }

    // ---- arrays and objects ----

    /**
     * Start the array or object of a repeated or map field. Jumps to stop if it was not started.
     */
    private void start(Field field, String method) {
        code.aload(values);
        loadName(field);
        loadNameSize(field);
        code.invokevirtual(CD_FilteredJsonValues, method, MethodTypeDesc.of(CD_boolean, CD_SerializableString, CD_int))
                .ifeq(stop);
    }

    /**
     * End an array or object, at the label for when writing stopped within it, and at the label for when it is complete.
     */
    private void end(String method, Label stopped, Label complete) {
        code.labelBinding(stopped)
                .aload(values)
                .invokevirtual(CD_FilteredJsonValues, method, MTD_void)
                .goto_(stop)
                .labelBinding(complete)
                .aload(values)
                .invokevirtual(CD_FilteredJsonValues, method, MTD_void);
    }

    // ---- filtering ----

    private void loadFieldInfo(Field field) {
        writerCode.loadConstant(code, field.info, CD_FieldInfo);
    }

    private void loadNameSize(Field field) {
        code.aload(values);
        loadFieldInfo(field);
        code.invokevirtual(CD_FilteredJsonValues, "getNameSize", MethodTypeDesc.of(CD_int, CD_FieldInfo));
    }

    private void loadKeySize() {
        code.aload(values)
                .aload(key)
                .invokevirtual(CD_FilteredJsonValues, "getNameSize", MethodTypeDesc.of(CD_int, CD_SerializableString));
    }

    /**
     * Filter a scalar field by path. Jumps to skip if the field was anonymized or pruned, and to stop if writing stopped.
     */
    private void filterScalar(Field field, Label skip) {
        Label write = code.newLabel();
        code.aload(values);
        loadFieldInfo(field);
        code.iload(anonymize)
                .invokestatic(
                        CD_Values,
                        "filterScalar",
                        MethodTypeDesc.of(CD_int, CD_FilteredJsonValues, CD_FieldInfo, CD_boolean))
                .istore(action)
                .iload(action)
                .ifeq(write)
                .iload(action)
                .loadConstant(AccessorJsonValues.DONE)
                .if_icmpeq(skip)
                .goto_(stop)
                .labelBinding(write);
    }

    /**
     * Filter a message, repeated or map field by path. Jumps to skip if the field was pruned, and to stop if writing stopped.
     * Otherwise the action is {@linkplain AccessorJsonValues#WRITE} or {@linkplain AccessorJsonValues#ANONYMIZE}, which is the
     * value of the anonymize parameter for the field's values.
     */
    private void filterStructure(Field field, Label skip) {
        code.aload(values);
        loadFieldInfo(field);
        code.iload(anonymize)
                .invokestatic(
                        CD_Values,
                        "filterStructure",
                        MethodTypeDesc.of(CD_int, CD_FilteredJsonValues, CD_FieldInfo, CD_boolean))
                .istore(action)
                .iload(action)
                .loadConstant(AccessorJsonValues.DONE)
                .if_icmpeq(skip)
                .iload(action)
                .loadConstant(AccessorJsonValues.STOPPED)
                .if_icmpeq(stop);
    }

    /**
     * Filter the current map entry by path, like {@linkplain #filterStructure}. Jumps to next if the entry was pruned, and to
     * stopped if writing stopped.
     */
    private void filterEntry(Label next, Label stopped) {
        code.aload(values)
                .aload(key)
                .iload(action)
                .invokestatic(
                        CD_Values,
                        "filterEntry",
                        MethodTypeDesc.of(CD_int, CD_FilteredJsonValues, CD_SerializableString, CD_int))
                .istore(entryAction)
                .iload(entryAction)
                .loadConstant(AccessorJsonValues.DONE)
                .if_icmpeq(next)
                .iload(entryAction)
                .loadConstant(AccessorJsonValues.STOPPED)
                .if_icmpeq(stopped);
    }

    // ---- values ----

    /**
     * Write a filtered value: values, name, name size, value, anonymize (and writer). Leaves false on the stack if writing stopped.
     */
    private void writeFilteredValue(
            Field field, Runnable loadName, Runnable loadNameSize, Runnable loadValue, Runnable loadAnonymize) {
        code.aload(values);
        loadName.run();
        loadNameSize.run();
        switch (field.kind) {
            case MESSAGE -> {
                loadValue.run();
                loadAnonymize.run();
                code.aload(writer)
                        .invokedynamic(
                                DynamicCallSiteDesc.of(BOOTSTRAP, "write", writerCode.writeType(desc(field.type))));
            }
            case WELL_KNOWN -> {
                loadValue.run();
                loadAnonymize.run();
                code.aload(writer)
                        .invokestatic(
                                CD_Values,
                                AccessorJsonValues.getWriteMethodName(field.wellKnownType),
                                MethodTypeDesc.of(
                                        CD_boolean,
                                        CD_FilteredJsonValues,
                                        CD_SerializableString,
                                        CD_int,
                                        desc(field.type),
                                        CD_boolean,
                                        CD_FilteringWriter));
            }
            case ENUM, CLOSED_ENUM -> {
                writerCode.loadConstant(code, enumNames(field), CD_EnumNames);
                loadValue.run();
                loadAnonymize.run();
                code.invokestatic(
                        CD_Values,
                        "writeEnum",
                        MethodTypeDesc.of(
                                CD_boolean,
                                CD_FilteredJsonValues,
                                CD_SerializableString,
                                CD_int,
                                CD_EnumNames,
                                CD_int,
                                CD_boolean));
            }
            default -> {
                loadValue.run();
                loadAnonymize.run();
                callScalarMethod(field);
            }
        }
    }

    private void callScalarMethod(Field field) {
        code.invokestatic(
                CD_Values,
                scalarMethod(field.kind),
                MethodTypeDesc.of(
                        CD_boolean,
                        CD_FilteredJsonValues,
                        CD_SerializableString,
                        CD_int,
                        valueDesc(field),
                        CD_boolean));
    }
}
