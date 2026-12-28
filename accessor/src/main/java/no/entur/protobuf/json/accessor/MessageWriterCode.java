package no.entur.protobuf.json.accessor;

import static java.lang.constant.ConstantDescs.CD_Object;
import static java.lang.constant.ConstantDescs.CD_boolean;
import static java.lang.constant.ConstantDescs.CD_int;
import static java.lang.constant.ConstantDescs.CD_void;
import static java.lang.constant.ConstantDescs.INIT_NAME;
import static java.lang.constant.ConstantDescs.MTD_void;

import com.google.protobuf.ByteString;
import com.google.protobuf.Message;
import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.DirectMethodHandleDesc;
import java.lang.constant.DynamicConstantDesc;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import no.entur.protobuf.json.accessor.MessageAccessors.Field;
import no.entur.protobuf.json.plan.FilteredJsonValues;
import no.entur.protobuf.json.plan.MessagePlan.EnumNames;
import no.entur.protobuf.json.plan.MessagePlan.FieldInfo;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.SerializableString;

/**
 * The code of a generated writer: a class whose code reads each field with its accessor and writes it with the methods of
 * {@linkplain AccessorJsonValues} (called out of line, see {@linkplain OutOfLineJsonValues}), in field number order. The
 * writers of the message types of the fields are linked with invokedynamic when first called, see
 * {@linkplain MessageWriters#bootstrap}. This class generates the class and its methods, and {@linkplain FieldCodeEmitter}
 * the code for the fields.
 * <br><br>
 * The unfiltered writer has a static method
 * <pre>
 * void write(JsonGenerator generator, SerializableString name, M message, AccessorProtobufJsonWriter writer)
 * </pre>
 * and the filtering writer
 * <pre>
 * boolean write(FilteredJsonValues values, SerializableString name, int nameSize, M message, boolean anonymize,
 *         FilteringAccessorProtobufJsonWriter writer)
 * </pre>
 * Messages with many fields are written by several methods, so that no method is too large for the JIT to compile, or to
 * inline the accessors into: void fields0(generator, message, writer), fields1 and so on, or
 * boolean fields0(values, message, anonymize, writer) for the filtering writer.
 */
final class MessageWriterCode {

    /** fields per method */
    static final int FIELDS_PER_METHOD = 16;

    static final ClassDesc CD_JsonGenerator = desc(JsonGenerator.class);
    static final ClassDesc CD_SerializableString = desc(SerializableString.class);
    static final ClassDesc CD_FilteredJsonValues = desc(FilteredJsonValues.class);
    static final ClassDesc CD_FieldInfo = desc(FieldInfo.class);
    static final ClassDesc CD_EnumNames = desc(EnumNames.class);
    // the methods of AccessorJsonValues, called out of line
    static final ClassDesc CD_Values = ClassDesc.of(OutOfLineJsonValues.NAME);
    static final ClassDesc CD_Writer = desc(AccessorProtobufJsonWriter.class);
    static final ClassDesc CD_FilteringWriter = desc(FilteringAccessorProtobufJsonWriter.class);
    static final ClassDesc CD_MessageWriter = desc(MessageWriter.class);
    static final ClassDesc CD_FilteringMessageWriter = desc(FilteringMessageWriter.class);
    static final ClassDesc CD_Message = desc(Message.class);
    static final ClassDesc CD_ByteString = desc(ByteString.class);
    static final ClassDesc CD_Map = desc(Map.class);
    static final ClassDesc CD_Set = desc(Set.class);
    static final ClassDesc CD_Iterator = desc(Iterator.class);
    static final ClassDesc CD_Entry = desc(Map.Entry.class);

    /** links the call of the writer of another message type */
    static final DirectMethodHandleDesc BOOTSTRAP =
            ConstantDescs.ofCallsiteBootstrap(desc(MessageWriters.class), "bootstrap", ConstantDescs.CD_CallSite);

    final ClassDesc messageType;

    private final ClassDesc self;
    private final MessageAccessors accessors;
    private final boolean filtering;

    // class data: constants loaded with ldc
    private final List<Object> constants = new ArrayList<>();
    private final Map<Object, Integer> constantIndexes = new IdentityHashMap<>();

    /**
     * @param self      the generated class
     * @param accessors accessors of the message type
     * @param filtering whether to generate a filtering writer
     */
    MessageWriterCode(ClassDesc self, MessageAccessors accessors, boolean filtering) {
        this.self = self;
        this.accessors = accessors;
        this.filtering = filtering;
        this.messageType = desc(accessors.type);
    }

    /**
     * @return the constants the generated code loads from its class data; only complete after the class is generated
     */
    List<Object> getClassData() {
        return List.copyOf(constants);
    }

    void generate(ClassBuilder builder) {
        builder.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL | ClassFile.ACC_SUPER);
        if (filtering) {
            builder.withInterfaceSymbols(CD_FilteringMessageWriter);
        } else {
            builder.withInterfaceSymbols(CD_MessageWriter);
        }
        builder.withMethodBody(
                INIT_NAME,
                MTD_void,
                ClassFile.ACC_PUBLIC,
                code -> code.aload(0)
                        .invokespecial(CD_Object, INIT_NAME, MTD_void)
                        .return_());
        builder.withMethodBody("write", writeType(CD_Message), ClassFile.ACC_PUBLIC, this::emitInterfaceMethod);

        List<List<Field>> chunks = splitFields();
        int flags = ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC;
        if (filtering) {
            builder.withMethodBody(
                    "write", writeType(messageType), flags, code -> emitFilteringWriteMethod(code, chunks));
        } else {
            builder.withMethodBody("write", writeType(messageType), flags, code -> emitWriteMethod(code, chunks));
        }
        if (isWrittenByOneMethod(chunks)) {
            return;
        }
        for (int i = 0; i < chunks.size(); i++) {
            List<Field> chunk = chunks.get(i);
            builder.withMethodBody(
                    "fields" + i,
                    fieldsType(),
                    ClassFile.ACC_PRIVATE | ClassFile.ACC_STATIC,
                    code -> emitFieldsMethod(code, chunk));
        }
    }

    private List<List<Field>> splitFields() {
        List<List<Field>> chunks = new ArrayList<>();
        List<Field> fields = accessors.fields;
        for (int i = 0; i < fields.size(); i += FIELDS_PER_METHOD) {
            chunks.add(fields.subList(i, Math.min(fields.size(), i + FIELDS_PER_METHOD)));
        }
        return chunks;
    }

    private static boolean isWrittenByOneMethod(List<List<Field>> chunks) {
        return chunks.size() <= 1;
    }

    // ---- method types ----

    MethodTypeDesc writeType(ClassDesc message) {
        if (filtering) {
            return MethodTypeDesc.of(
                    CD_boolean,
                    CD_FilteredJsonValues,
                    CD_SerializableString,
                    CD_int,
                    message,
                    CD_boolean,
                    CD_FilteringWriter);
        }
        return MethodTypeDesc.of(CD_void, CD_JsonGenerator, CD_SerializableString, message, CD_Writer);
    }

    private MethodTypeDesc fieldsType() {
        if (filtering) {
            return MethodTypeDesc.of(CD_boolean, CD_FilteredJsonValues, messageType, CD_boolean, CD_FilteringWriter);
        }
        return MethodTypeDesc.of(CD_void, CD_JsonGenerator, messageType, CD_Writer);
    }

    // ---- methods ----

    /**
     * The interface method, which calls the static method.
     */
    private void emitInterfaceMethod(CodeBuilder code) {
        if (filtering) {
            // this, values, name, nameSize, message, anonymize, writer
            code.aload(1)
                    .aload(2)
                    .iload(3)
                    .aload(4)
                    .checkcast(messageType)
                    .iload(5)
                    .aload(6)
                    .invokestatic(self, "write", writeType(messageType))
                    .ireturn();
        } else {
            // this, generator, name, message, writer
            code.aload(1)
                    .aload(2)
                    .aload(3)
                    .checkcast(messageType)
                    .aload(4)
                    .invokestatic(self, "write", writeType(messageType))
                    .return_();
        }
    }

    private void emitWriteMethod(CodeBuilder code, List<List<Field>> chunks) {
        int generator = 0;
        int name = 1;
        int message = 2;
        int writer = 3;
        code.aload(generator)
                .aload(name)
                .invokestatic(
                        CD_Values, "startObject", MethodTypeDesc.of(CD_void, CD_JsonGenerator, CD_SerializableString));
        if (isWrittenByOneMethod(chunks)) {
            FieldCodeEmitter emitter = new UnfilteredFieldCodeEmitter(this, code, generator, message, writer);
            chunks.forEach(emitter::emitFields);
        } else {
            for (int i = 0; i < chunks.size(); i++) {
                code.aload(generator).aload(message).aload(writer).invokestatic(self, "fields" + i, fieldsType());
            }
        }
        code.aload(generator)
                .invokestatic(CD_Values, "endObject", MethodTypeDesc.of(CD_void, CD_JsonGenerator))
                .return_();
    }

    private void emitFilteringWriteMethod(CodeBuilder code, List<List<Field>> chunks) {
        int values = 0;
        int name = 1;
        int nameSize = 2;
        int message = 3;
        int anonymize = 4;
        int writer = 5;
        Label started = code.newLabel();
        code.aload(values)
                .aload(name)
                .iload(nameSize)
                .invokevirtual(
                        CD_FilteredJsonValues,
                        "startObject",
                        MethodTypeDesc.of(CD_boolean, CD_SerializableString, CD_int))
                .ifne(started)
                .iconst_0()
                .ireturn()
                .labelBinding(started);
        Label stop = code.newLabel();
        if (isWrittenByOneMethod(chunks)) {
            FieldCodeEmitter emitter =
                    new FilteringFieldCodeEmitter(this, code, values, message, anonymize, writer, stop);
            chunks.forEach(emitter::emitFields);
        } else {
            for (int i = 0; i < chunks.size(); i++) {
                code.aload(values)
                        .aload(message)
                        .iload(anonymize)
                        .aload(writer)
                        .invokestatic(self, "fields" + i, fieldsType())
                        .ifeq(stop);
            }
        }
        code.aload(values)
                .invokevirtual(CD_FilteredJsonValues, "endObject", MTD_void)
                .iconst_1()
                .ireturn()
                .labelBinding(stop)
                .aload(values)
                .invokevirtual(CD_FilteredJsonValues, "endObject", MTD_void)
                .iconst_0()
                .ireturn();
    }

    private void emitFieldsMethod(CodeBuilder code, List<Field> fields) {
        if (filtering) {
            // values, message, anonymize, writer
            Label stop = code.newLabel();
            new FilteringFieldCodeEmitter(this, code, 0, 1, 2, 3, stop).emitFields(fields);
            code.iconst_1().ireturn().labelBinding(stop).iconst_0().ireturn();
        } else {
            // generator, message, writer
            new UnfilteredFieldCodeEmitter(this, code, 0, 1, 2).emitFields(fields);
            code.return_();
        }
    }

    // ---- constants ----

    /**
     * Load a constant from the class data.
     */
    void loadConstant(CodeBuilder code, Object value, ClassDesc type) {
        Integer index = constantIndexes.get(value);
        if (index == null) {
            index = constants.size();
            constants.add(value);
            constantIndexes.put(value, index);
        }
        code.ldc(DynamicConstantDesc.ofNamed(ConstantDescs.BSM_CLASS_DATA_AT, ConstantDescs.DEFAULT_NAME, type, index));
    }

    static ClassDesc desc(Class<?> type) {
        return type.describeConstable().orElseThrow(() -> new IllegalArgumentException("No descriptor for " + type));
    }

    static ClassDesc[] descs(Class<?>[] types) {
        ClassDesc[] descs = new ClassDesc[types.length];
        for (int i = 0; i < types.length; i++) {
            descs[i] = desc(types[i]);
        }
        return descs;
    }
}
