package no.entur.protobuf.json.stream;

import static java.lang.constant.ConstantDescs.CD_void;
import static java.lang.constant.ConstantDescs.INIT_NAME;
import static java.lang.constant.ConstantDescs.MTD_void;

import com.google.protobuf.CodedOutputStream;
import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.HashSet;
import java.util.Set;

/**
 * Generates the subclass of {@linkplain CodedOutputStream} which forwards all writes to a {@linkplain CodedOutputStreamSink}, with
 * the ClassFile API. The class is roughly:
 * <pre>
 * package com.google.protobuf;
 *
 * public final class JsonCodedOutputStream extends CodedOutputStream {
 *     private final CodedOutputStreamSink sink;
 *
 *     public JsonCodedOutputStream(CodedOutputStreamSink sink) {
 *         this.sink = sink;
 *     }
 *
 *     public void writeInt32(int fieldNumber, int value) {
 *         sink.writeInt32(fieldNumber, value);
 *     }
 *     // and so on, for all methods of CodedOutputStreamSink
 * }
 * </pre>
 * {@linkplain CodedOutputStream} only has a private constructor, so the subclass is defined as a hidden class in its nest
 * ({@linkplain MethodHandles.Lookup.ClassOption#NESTMATE}).
 */
final class JsonCodedOutputStreamGenerator {

    private static final ClassDesc CLASS =
            ClassDesc.of(CodedOutputStream.class.getPackageName() + ".JsonCodedOutputStream");
    private static final ClassDesc SUPERCLASS = ClassDesc.of(CodedOutputStream.class.getName());
    private static final ClassDesc SINK = ClassDesc.of(CodedOutputStreamSink.class.getName());
    private static final String SINK_FIELD = "sink";

    private static final String LOOKUP_CLASS_NAME =
            CodedOutputStream.class.getPackageName() + ".JsonCodedOutputStreamLookup";
    private static final String LOOKUP_METHOD = "lookup";

    private JsonCodedOutputStreamGenerator() {}

    /**
     * Generate the subclass.
     *
     * @return the constructor, of type (CodedOutputStreamSink)CodedOutputStream
     * @throws IllegalStateException if this protobuf version has abstract methods which {@linkplain CodedOutputStreamSink} does not have
     */
    static MethodHandle defineConstructor() throws ReflectiveOperationException {
        checkAllAbstractMethodsAreForwarded();

        byte[] bytes = ClassFile.of().build(CLASS, JsonCodedOutputStreamGenerator::generate);
        MethodHandles.Lookup hidden =
                getLookup().defineHiddenClass(bytes, true, MethodHandles.Lookup.ClassOption.NESTMATE);
        return hidden.findConstructor(
                        hidden.lookupClass(), MethodType.methodType(void.class, CodedOutputStreamSink.class))
                .asType(MethodType.methodType(CodedOutputStream.class, CodedOutputStreamSink.class));
    }

    private static void checkAllAbstractMethodsAreForwarded() {
        Set<String> missing = new HashSet<>();
        for (Class<?> type = CodedOutputStream.class; type != Object.class; type = type.getSuperclass()) {
            for (Method method : type.getDeclaredMethods()) {
                if (Modifier.isAbstract(method.getModifiers())) {
                    missing.add(getSignature(method));
                }
            }
        }
        for (Method method : CodedOutputStreamSink.class.getMethods()) {
            missing.remove(getSignature(method));
        }
        if (!missing.isEmpty()) {
            throw new IllegalStateException("CodedOutputStreamSink does not implement " + missing);
        }
    }

    // ---- the class ----

    private static void generate(ClassBuilder builder) {
        builder.withSuperclass(SUPERCLASS).withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL);
        builder.withField(SINK_FIELD, SINK, ClassFile.ACC_PRIVATE | ClassFile.ACC_FINAL);

        builder.withMethodBody(
                INIT_NAME,
                MethodTypeDesc.of(CD_void, SINK),
                ClassFile.ACC_PUBLIC,
                code -> code.aload(0)
                        .invokespecial(SUPERCLASS, INIT_NAME, MTD_void) // private constructor, accessible for nestmates
                        .aload(0)
                        .aload(1)
                        .putfield(CLASS, SINK_FIELD, SINK)
                        .return_());

        for (Method method : CodedOutputStreamSink.class.getMethods()) {
            MethodTypeDesc type = MethodTypeDesc.ofDescriptor(getDescriptor(method));
            builder.withMethodBody(
                    method.getName(), type, ClassFile.ACC_PUBLIC, code -> forwardToSink(code, method, type));
        }
    }

    private static void forwardToSink(CodeBuilder code, Method method, MethodTypeDesc type) {
        code.aload(0).getfield(CLASS, SINK_FIELD, SINK);
        int slot = 1;
        for (Class<?> parameterType : method.getParameterTypes()) {
            TypeKind kind = TypeKind.from(parameterType);
            code.loadLocal(kind, slot);
            slot += kind.slotSize();
        }
        code.invokeinterface(SINK, method.getName(), type);
        code.return_(TypeKind.from(method.getReturnType()));
    }

    private static String getSignature(Method method) {
        return method.getName() + getDescriptor(method);
    }

    private static String getDescriptor(Method method) {
        return MethodType.methodType(method.getReturnType(), method.getParameterTypes())
                .toMethodDescriptorString();
    }

    // ---- access to the protobuf package ----

    /**
     * Get a lookup on {@linkplain CodedOutputStream} with full privilege access, which defining a nestmate hidden class needs.
     * On the classpath, {@linkplain MethodHandles#privateLookupIn(Class, MethodHandles.Lookup)} gives one. On the module path,
     * protobuf is another module than this library, so it gives one without module access; then a class which provides a
     * lookup is defined in the protobuf package, which only needs package access, and its lookup is used instead.
     *
     * @return lookup on {@linkplain CodedOutputStream} with full privilege access
     */
    static MethodHandles.Lookup getLookup() throws ReflectiveOperationException {
        MethodHandles.Lookup lookup = MethodHandles.privateLookupIn(CodedOutputStream.class, MethodHandles.lookup());
        if (lookup.hasFullPrivilegeAccess()) {
            return lookup;
        }
        Class<?> provider = getOrDefineLookupProvider(lookup);
        return MethodHandles.privateLookupIn(CodedOutputStream.class, getProvidedLookup(lookup, provider));
    }

    private static Class<?> getOrDefineLookupProvider(MethodHandles.Lookup lookup) throws ReflectiveOperationException {
        try {
            return findLookupProvider();
        } catch (ClassNotFoundException e) {
            try {
                return lookup.defineClass(generateLookupProvider());
            } catch (LinkageError duplicate) {
                // defined concurrently
                return findLookupProvider();
            }
        }
    }

    private static Class<?> findLookupProvider() throws ClassNotFoundException {
        return Class.forName(LOOKUP_CLASS_NAME, false, CodedOutputStream.class.getClassLoader());
    }

    private static byte[] generateLookupProvider() {
        ClassDesc lookup = MethodHandles.Lookup.class.describeConstable().orElseThrow();
        ClassDesc methodHandles = MethodHandles.class.describeConstable().orElseThrow();
        MethodTypeDesc type = MethodTypeDesc.of(lookup);
        // package-private, so it only provides lookups to code which already has access to the package
        return ClassFile.of()
                .build(
                        ClassDesc.of(LOOKUP_CLASS_NAME),
                        builder -> builder.withFlags(ClassFile.ACC_FINAL | ClassFile.ACC_SUPER)
                                .withMethodBody(
                                        LOOKUP_METHOD,
                                        type,
                                        ClassFile.ACC_STATIC,
                                        code -> code.invokestatic(methodHandles, "lookup", type)
                                                .areturn()));
    }

    private static MethodHandles.Lookup getProvidedLookup(MethodHandles.Lookup lookup, Class<?> provider)
            throws ReflectiveOperationException {
        MethodHandle method =
                lookup.findStatic(provider, LOOKUP_METHOD, MethodType.methodType(MethodHandles.Lookup.class));
        try {
            return (MethodHandles.Lookup) method.invoke();
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }
}
