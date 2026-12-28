package no.entur.protobuf.json.accessor;

import static java.lang.constant.ConstantDescs.CD_Object;
import static java.lang.constant.ConstantDescs.CD_String;
import static java.lang.constant.ConstantDescs.CD_boolean;
import static java.lang.constant.ConstantDescs.CD_int;
import static java.lang.constant.ConstantDescs.CD_long;
import static no.entur.protobuf.json.accessor.MessageWriterCode.CD_ByteString;
import static no.entur.protobuf.json.accessor.MessageWriterCode.CD_Entry;
import static no.entur.protobuf.json.accessor.MessageWriterCode.CD_Iterator;
import static no.entur.protobuf.json.accessor.MessageWriterCode.CD_Map;
import static no.entur.protobuf.json.accessor.MessageWriterCode.CD_SerializableString;
import static no.entur.protobuf.json.accessor.MessageWriterCode.CD_Set;
import static no.entur.protobuf.json.accessor.MessageWriterCode.CD_Values;
import static no.entur.protobuf.json.accessor.MessageWriterCode.desc;
import static no.entur.protobuf.json.accessor.MessageWriterCode.descs;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import no.entur.protobuf.json.accessor.MessageAccessors.Field;
import no.entur.protobuf.json.accessor.MessageAccessors.Kind;
import no.entur.protobuf.json.plan.MessagePlan.EnumNames;

/**
 * Emits the code for fields, within one method: reading the fields from the message is the same for all writers, while
 * writing them is different for the unfiltered and the filtering writers.
 */
abstract class FieldCodeEmitter {

    /** a local variable which is not allocated yet */
    static final int NOT_ALLOCATED = -1;

    final MessageWriterCode writerCode;
    final CodeBuilder code;
    private final int message;

    // locals, allocated when first used; each always holds the same type
    private int iterator = NOT_ALLOCATED;
    private int entry = NOT_ALLOCATED;
    private final Map<TypeKind, Integer> valueSlots = new IdentityHashMap<>();
    private final Map<ClassDesc, Integer> referenceSlots = new HashMap<>();

    /**
     * @param writerCode the class the method belongs to
     * @param code       the code of the method
     * @param message    slot of the message
     */
    FieldCodeEmitter(MessageWriterCode writerCode, CodeBuilder code, int message) {
        this.writerCode = writerCode;
        this.code = code;
        this.message = message;
    }

    final void emitFields(List<Field> fields) {
        for (Field field : fields) {
            if (field.isMap()) {
                emitMap(field);
            } else if (field.isRepeated()) {
                emitRepeated(field);
            } else {
                emitSingular(field);
            }
        }
    }

    abstract void emitMap(Field field);

    abstract void emitRepeated(Field field);

    /**
     * @param loadValue loads the value
     * @param skip      bound after the field
     */
    abstract void emitSingularValue(Field field, Runnable loadValue, Label skip);

    /**
     * @return the slot, or a new slot if it is not allocated yet
     */
    final int allocate(int slot, TypeKind kind) {
        if (slot != NOT_ALLOCATED) {
            return slot;
        }
        return code.allocateLocal(kind);
    }

    // ---- singular fields ----

    private void emitSingular(Field field) {
        Label skip = code.newLabel();
        Runnable loadValue;
        if (field.has != null) {
            code.aload(message);
            invoke(field.has);
            code.ifeq(skip);
            loadValue = () -> readSingular(field);
        } else {
            // implicit presence: written if not the default value
            readSingular(field);
            ClassDesc type = valueDesc(field);
            TypeKind kind = TypeKind.from(type).asLoadable();
            int slot = getValueSlot(type, kind);
            code.storeLocal(kind, slot);
            skipDefault(field, kind, slot, skip);
            loadValue = () -> code.loadLocal(kind, slot);
        }
        emitSingularValue(field, loadValue, skip);
        code.labelBinding(skip);
    }

    private void readSingular(Field field) {
        code.aload(message);
        invoke(field.get);
        toEnumNumber(field);
    }

    private int getValueSlot(ClassDesc type, TypeKind kind) {
        if (kind == TypeKind.REFERENCE) {
            return referenceSlots.computeIfAbsent(type, referenceType -> code.allocateLocal(TypeKind.REFERENCE));
        }
        return valueSlots.computeIfAbsent(kind, code::allocateLocal);
    }

    /**
     * Jump to skip if the value in the slot is the default value.
     */
    private void skipDefault(Field field, TypeKind kind, int slot, Label skip) {
        code.loadLocal(kind, slot);
        switch (field.kind) {
            case INT32, UINT32, BOOL, ENUM -> code.ifeq(skip);
            case INT64, UINT64 -> code.lconst_0().lcmp().ifeq(skip);
            case FLOAT ->
                code.invokestatic(
                                desc(Float.class),
                                "floatToRawIntBits",
                                MethodTypeDesc.of(CD_int, ConstantDescs.CD_float))
                        .ifeq(skip);
            case DOUBLE ->
                code.invokestatic(
                                desc(Double.class),
                                "doubleToRawLongBits",
                                MethodTypeDesc.of(CD_long, ConstantDescs.CD_double))
                        .lconst_0()
                        .lcmp()
                        .ifeq(skip);
            case STRING ->
                code.invokevirtual(CD_String, "isEmpty", MethodTypeDesc.of(CD_boolean))
                        .ifne(skip);
            case BYTES ->
                code.invokevirtual(CD_ByteString, "isEmpty", MethodTypeDesc.of(CD_boolean))
                        .ifne(skip);
            case CLOSED_ENUM ->
                code.loadConstant(field.info.getDefaultEnumNumber()).if_icmpeq(skip);
            default ->
                throw new IllegalStateException(
                        "Unexpected field without presence " + field.info.descriptor.getFullName());
        }
    }

    // ---- repeated and map fields ----

    /**
     * Load the number of elements or entries of a repeated or map field.
     */
    final void loadCount(Field field) {
        code.aload(message);
        invoke(field.count);
    }

    /**
     * Load an element of a repeated field.
     */
    final void loadElement(Field field, int index) {
        code.aload(message).iload(index);
        invoke(field.get);
        toEnumNumber(field);
    }

    /**
     * Allocate the locals for iterating over the entries of a map.
     */
    final void allocateEntryLocals() {
        iterator = allocate(iterator, TypeKind.REFERENCE);
        entry = allocate(entry, TypeKind.REFERENCE);
    }

    /**
     * Start iterating over the entries of a map; at the loop label, jump to the end label when done, otherwise store the
     * next entry.
     */
    final void startIteration(Field field, Label loop, Label end) {
        code.aload(message);
        invoke(field.get);
        code.invokeinterface(CD_Map, "entrySet", MethodTypeDesc.of(CD_Set))
                .invokeinterface(CD_Set, "iterator", MethodTypeDesc.of(CD_Iterator))
                .astore(iterator)
                .labelBinding(loop)
                .aload(iterator)
                .invokeinterface(CD_Iterator, "hasNext", MethodTypeDesc.of(CD_boolean))
                .ifeq(end)
                .aload(iterator)
                .invokeinterface(CD_Iterator, "next", MethodTypeDesc.of(CD_Object))
                .checkcast(CD_Entry)
                .astore(entry);
    }

    /**
     * Load the key of the current entry, as a string.
     */
    final void loadKey(Field field) {
        String method = switch (field.keyKind) {
            case STRING -> "keyString";
            case INT32 -> "keyInt32";
            case UINT32 -> "keyUInt32";
            case INT64 -> "keyInt64";
            case UINT64 -> "keyUInt64";
            case BOOL -> "keyBool";
            default -> throw new IllegalStateException("Unexpected map key " + field.keyKind);
        };
        code.aload(entry)
                .invokeinterface(CD_Entry, "getKey", MethodTypeDesc.of(CD_Object))
                .invokestatic(CD_Values, method, MethodTypeDesc.of(CD_String, CD_Object));
    }

    /**
     * Load the value of the current entry.
     */
    final void loadEntryValue(Field field) {
        code.aload(entry).invokeinterface(CD_Entry, "getValue", MethodTypeDesc.of(CD_Object));
        unbox(field);
        toEnumNumber(field);
    }

    /**
     * Unbox a map value.
     */
    private void unbox(Field field) {
        switch (field.kind) {
            case INT32, UINT32, ENUM -> unbox(Integer.class, "intValue", CD_int);
            case INT64, UINT64 -> unbox(Long.class, "longValue", CD_long);
            case BOOL -> unbox(Boolean.class, "booleanValue", CD_boolean);
            case FLOAT -> unbox(Float.class, "floatValue", ConstantDescs.CD_float);
            case DOUBLE -> unbox(Double.class, "doubleValue", ConstantDescs.CD_double);
            default -> code.checkcast(desc(field.type));
        }
    }

    private void unbox(Class<?> type, String method, ClassDesc primitive) {
        ClassDesc boxed = desc(type);
        code.checkcast(boxed).invokevirtual(boxed, method, MethodTypeDesc.of(primitive));
    }

    // ---- values ----

    final void loadName(Field field) {
        writerCode.loadConstant(code, field.info.name, CD_SerializableString);
    }

    /**
     * Convert a closed enum constant to its number.
     */
    private void toEnumNumber(Field field) {
        if (field.kind == Kind.CLOSED_ENUM) {
            code.invokevirtual(desc(field.type), "getNumber", MethodTypeDesc.of(CD_int));
        }
    }

    private void invoke(Method method) {
        MethodTypeDesc type = MethodTypeDesc.of(desc(method.getReturnType()), descs(method.getParameterTypes()));
        code.invokevirtual(writerCode.messageType, method.getName(), type);
    }

    static EnumNames enumNames(Field field) {
        if (field.isMap()) {
            return field.info.mapValue.enumNames;
        }
        return field.info.enumNames;
    }

    static String scalarMethod(Kind kind) {
        return switch (kind) {
            case INT32 -> "writeInt32";
            case UINT32 -> "writeUInt32";
            case INT64 -> "writeInt64";
            case UINT64 -> "writeUInt64";
            case BOOL -> "writeBool";
            case FLOAT -> "writeFloat";
            case DOUBLE -> "writeDouble";
            case STRING -> "writeString";
            case BYTES -> "writeBytes";
            default -> throw new IllegalStateException("Not a scalar: " + kind);
        };
    }

    /**
     * @return type of a value as passed to the write methods; enums as their number
     */
    static ClassDesc valueDesc(Field field) {
        return switch (field.kind) {
            case ENUM, CLOSED_ENUM -> CD_int;
            default -> desc(field.type);
        };
    }
}
