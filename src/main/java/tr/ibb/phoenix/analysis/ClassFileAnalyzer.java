package tr.ibb.phoenix.analysis;

import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.RecordComponentVisitor;
import org.objectweb.asm.signature.SignatureReader;
import org.objectweb.asm.signature.SignatureVisitor;
import org.objectweb.asm.Type;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;

/**
 * Reads one Java class file and extracts its version, annotations and referenced packages.
 */
@Component
public class ClassFileAnalyzer {
    private static final List<String> JDK_PACKAGE_ROOTS =
            List.of("java", "javax/accessibility", "javax/annotation", "javax/crypto",
                    "javax/imageio", "javax/lang/model", "javax/management", "javax/naming",
                    "javax/net", "javax/print", "javax/rmi", "javax/script", "javax/security",
                    "javax/sound", "javax/sql", "javax/swing", "javax/tools", "javax/xml",
                    "jdk", "sun", "com/sun", "org/w3c", "org/xml", "org/ietf/jgss");

    /**
     * Parses one class on its own. Only the class itself and its inner classes count as internal,
     * so every other non-JDK reference is reported as an external package.
     */
    public ClassFileInfo analyze(byte[] classBytes) {
        return analyze(classBytes, Set.of());
    }

    /**
     * Parses bytecode bytes without loading the class into the running JVM.
     *
     * @param internalClasses internal names ({@code com/app/service/UserService}, inner classes
     *                        included) of every class in the same application. References to these
     *                        classes are not external, whatever package they are in. The check is
     *                        per class, not per package: a class of the same package that is not in
     *                        the JAR comes from a library and its package stays external.
     */
    public ClassFileInfo analyze(byte[] classBytes, Set<String> internalClasses) {
        InfoVisitor visitor = new InfoVisitor(internalClasses);
        new ClassReader(classBytes).accept(visitor, 0);
        return visitor.toInfo();
    }

    private static String javaVersion(int majorVersion) {
        if (majorVersion >= 49) {
            return "Java " + (majorVersion - 44);
        }
        if (majorVersion >= 45) {
            return "Java 1." + (majorVersion - 44);
        }
        return "Unknown";
    }

    /** Collects bytecode facts and type references without loading the class. */
    private static final class InfoVisitor extends ClassVisitor {
        private final SortedSet<String> annotations = new TreeSet<>();
        private final SortedSet<String> externalPackages = new TreeSet<>();
        private final Set<String> internalClasses;
        private String className;
        private String ownTopLevelName;
        private int majorVersion;

        private InfoVisitor(Set<String> internalClasses) {
            super(Opcodes.ASM9);
            this.internalClasses = internalClasses == null ? Set.of() : internalClasses;
        }

        @Override
        public void visit(
                int version,
                int access,
                String name,
                String signature,
                String superName,
                String[] interfaces) {
            majorVersion = version & 0xFFFF;
            className = name.replace('/', '.');
            ownTopLevelName = topLevelName(name);
            addInternalName(superName);
            if (interfaces != null) {
                for (String interfaceName : interfaces) {
                    addInternalName(interfaceName);
                }
            }
            addSignature(signature, false);
        }

        @Override
        public void visitOuterClass(String owner, String name, String descriptor) {
            addInternalName(owner);
            addDescriptor(descriptor);
        }

        @Override
        public void visitInnerClass(String name, String outerName, String innerName, int access) {
            addInternalName(name);
            addInternalName(outerName);
        }

        @Override
        public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            addAnnotation(descriptor);
            return annotationVisitor();
        }

        @Override
        public AnnotationVisitor visitTypeAnnotation(
                int typeRef,
                org.objectweb.asm.TypePath typePath,
                String descriptor,
                boolean visible) {
            addAnnotation(descriptor);
            return annotationVisitor();
        }

        @Override
        public RecordComponentVisitor visitRecordComponent(
                String name,
                String descriptor,
                String signature) {
            addDescriptor(descriptor);
            addSignature(signature, true);
            return new RecordComponentVisitor(Opcodes.ASM9) {
                @Override
                public AnnotationVisitor visitAnnotation(String annotationDescriptor, boolean visible) {
                    addAnnotation(annotationDescriptor);
                    return annotationVisitor();
                }

                @Override
                public AnnotationVisitor visitTypeAnnotation(
                        int typeRef,
                        org.objectweb.asm.TypePath typePath,
                        String annotationDescriptor,
                        boolean visible) {
                    addAnnotation(annotationDescriptor);
                    return annotationVisitor();
                }
            };
        }

        @Override
        public FieldVisitor visitField(
                int access,
                String name,
                String descriptor,
                String signature,
                Object value) {
            addDescriptor(descriptor);
            addSignature(signature, true);
            addValue(value);
            return new FieldVisitor(Opcodes.ASM9) {
                @Override
                public AnnotationVisitor visitAnnotation(String annotationDescriptor, boolean visible) {
                    addAnnotation(annotationDescriptor);
                    return annotationVisitor();
                }

                @Override
                public AnnotationVisitor visitTypeAnnotation(
                        int typeRef,
                        org.objectweb.asm.TypePath typePath,
                        String annotationDescriptor,
                        boolean visible) {
                    addAnnotation(annotationDescriptor);
                    return annotationVisitor();
                }
            };
        }

        @Override
        public MethodVisitor visitMethod(
                int access,
                String name,
                String descriptor,
                String signature,
                String[] exceptions) {
            addDescriptor(descriptor);
            addSignature(signature, false);
            if (exceptions != null) {
                for (String exception : exceptions) {
                    addInternalName(exception);
                }
            }

            return new MethodVisitor(Opcodes.ASM9) {
                @Override
                public AnnotationVisitor visitAnnotation(String annotationDescriptor, boolean visible) {
                    addAnnotation(annotationDescriptor);
                    return annotationVisitor();
                }

                @Override
                public AnnotationVisitor visitTypeAnnotation(
                        int typeRef,
                        org.objectweb.asm.TypePath typePath,
                        String annotationDescriptor,
                        boolean visible) {
                    addAnnotation(annotationDescriptor);
                    return annotationVisitor();
                }

                @Override
                public AnnotationVisitor visitParameterAnnotation(
                        int parameter,
                        String annotationDescriptor,
                        boolean visible) {
                    addAnnotation(annotationDescriptor);
                    return annotationVisitor();
                }

                @Override
                public AnnotationVisitor visitAnnotationDefault() {
                    return annotationVisitor();
                }

                @Override
                public void visitTypeInsn(int opcode, String type) {
                    addInternalNameOrDescriptor(type);
                }

                @Override
                public void visitFieldInsn(
                        int opcode,
                        String owner,
                        String fieldName,
                        String fieldDescriptor) {
                    addInternalName(owner);
                    addDescriptor(fieldDescriptor);
                }

                @Override
                public void visitMethodInsn(
                        int opcode,
                        String owner,
                        String methodName,
                        String methodDescriptor,
                        boolean isInterface) {
                    // Array methods such as Type[].clone() use "[Lpkg/Type;" as owner, not a class name.
                    addInternalNameOrDescriptor(owner);
                    addDescriptor(methodDescriptor);
                }

                @Override
                public void visitInvokeDynamicInsn(
                        String name,
                        String descriptor,
                        Handle bootstrapMethodHandle,
                        Object... bootstrapMethodArguments) {
                    addDescriptor(descriptor);
                    addHandle(bootstrapMethodHandle);
                    for (Object argument : bootstrapMethodArguments) {
                        addValue(argument);
                    }
                }

                @Override
                public void visitLdcInsn(Object value) {
                    addValue(value);
                }

                @Override
                public void visitMultiANewArrayInsn(String descriptor, int dimensions) {
                    addDescriptor(descriptor);
                }

                @Override
                public void visitTryCatchBlock(
                        org.objectweb.asm.Label start,
                        org.objectweb.asm.Label end,
                        org.objectweb.asm.Label handler,
                        String type) {
                    addInternalName(type);
                }

                @Override
                public void visitLocalVariable(
                        String variableName,
                        String variableDescriptor,
                        String variableSignature,
                        org.objectweb.asm.Label start,
                        org.objectweb.asm.Label end,
                        int index) {
                    addDescriptor(variableDescriptor);
                    addSignature(variableSignature, true);
                }
            };
        }

        private AnnotationVisitor annotationVisitor() {
            return new AnnotationVisitor(Opcodes.ASM9) {
                @Override
                public void visit(String name, Object value) {
                    addValue(value);
                }

                @Override
                public void visitEnum(String name, String descriptor, String value) {
                    addDescriptor(descriptor);
                }

                @Override
                public AnnotationVisitor visitAnnotation(String name, String descriptor) {
                    addAnnotation(descriptor);
                    return annotationVisitor();
                }

                @Override
                public AnnotationVisitor visitArray(String name) {
                    return annotationVisitor();
                }
            };
        }

        private void addAnnotation(String descriptor) {
            Type annotationType = Type.getType(descriptor);
            if (annotationType.getSort() == Type.OBJECT) {
                annotations.add(annotationType.getClassName());
                addInternalName(annotationType.getInternalName());
            }
        }

        private void addValue(Object value) {
            if (value instanceof Type type) {
                addType(type);
            } else if (value instanceof Handle handle) {
                addHandle(handle);
            } else if (value instanceof ConstantDynamic constantDynamic) {
                addDescriptor(constantDynamic.getDescriptor());
                addHandle(constantDynamic.getBootstrapMethod());
                for (int index = 0; index < constantDynamic.getBootstrapMethodArgumentCount(); index++) {
                    addValue(constantDynamic.getBootstrapMethodArgument(index));
                }
            }
        }

        private void addHandle(Handle handle) {
            addInternalName(handle.getOwner());
            addDescriptor(handle.getDesc());
        }

        private void addDescriptor(String descriptor) {
            if (descriptor == null || descriptor.isEmpty()) {
                return;
            }
            Type type = descriptor.charAt(0) == '('
                    ? Type.getMethodType(descriptor)
                    : Type.getType(descriptor);
            addType(type);
        }

        private void addType(Type type) {
            switch (type.getSort()) {
                case Type.ARRAY -> addType(type.getElementType());
                case Type.OBJECT -> addInternalName(type.getInternalName());
                case Type.METHOD -> {
                    addType(type.getReturnType());
                    for (Type argument : type.getArgumentTypes()) {
                        addType(argument);
                    }
                }
                default -> {
                    // Primitive types do not add package dependencies.
                }
            }
        }

        private void addInternalNameOrDescriptor(String name) {
            if (name == null) {
                return;
            }
            if (name.startsWith("[")) {
                addDescriptor(name);
            } else {
                addInternalName(name);
            }
        }

        private void addInternalName(String internalName) {
            if (internalName == null || internalName.isEmpty()) {
                return;
            }
            if (isInternalClass(internalName)) {
                return;
            }
            String packageName = packageName(internalName);
            if (!packageName.isEmpty() && !isStandardJdkPackage(packageName)) {
                externalPackages.add(packageName.replace('/', '.'));
            }
        }

        /** The class itself, its inner classes and every other class of the same application. */
        private boolean isInternalClass(String internalName) {
            return internalClasses.contains(internalName)
                    || (ownTopLevelName != null && ownTopLevelName.equals(topLevelName(internalName)));
        }

        private static String topLevelName(String internalName) {
            int innerSeparator = internalName.indexOf('$', internalName.lastIndexOf('/') + 1);
            return innerSeparator < 0 ? internalName : internalName.substring(0, innerSeparator);
        }

        private static boolean isStandardJdkPackage(String packageName) {
            return JDK_PACKAGE_ROOTS.stream()
                    .anyMatch(root -> packageName.equals(root) || packageName.startsWith(root + "/"));
        }

        private void addSignature(String signature, boolean typeSignature) {
            if (signature == null || signature.isEmpty()) {
                return;
            }
            SignatureVisitor signatureVisitor = new SignatureVisitor(Opcodes.ASM9) {
                @Override
                public void visitClassType(String name) {
                    addInternalName(name);
                }
            };
            SignatureReader reader = new SignatureReader(signature);
            if (typeSignature) {
                reader.acceptType(signatureVisitor);
            } else {
                reader.accept(signatureVisitor);
            }
        }

        private ClassFileInfo toInfo() {
            List<String> annotationList = new ArrayList<>(annotations);
            List<String> packageList = new ArrayList<>(externalPackages);
            return new ClassFileInfo(
                    className,
                    majorVersion,
                    javaVersion(majorVersion),
                    annotationList,
                    packageList);
        }

        private static String packageName(String internalName) {
            if (internalName == null) {
                return "";
            }
            int separator = internalName.lastIndexOf('/');
            return separator < 0 ? "" : internalName.substring(0, separator);
        }
    }
}
