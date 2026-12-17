package io.github.christianivanov.flightcheck.attrib;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.CallableDeclaration;
import com.github.javaparser.ast.body.ConstructorDeclaration;
import com.github.javaparser.ast.body.InitializerDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.body.TypeDeclaration;
import io.github.christianivanov.flightcheck.core.FrameKey;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The methods declared in Java source files, with their line ranges, matched to the
 * {@link FrameKey}s of stack traces.
 *
 * <p>Matching works on names, without compiling anything: binary class name, method name, and,
 * between overloads, the parameter count and simple type names from the JVM descriptor. Lambda
 * bodies ({@code lambda$toDto$0}) map to their enclosing method, {@code <init>} to constructors and
 * {@code <clinit>} to static initializers.
 */
final class MethodIndex {

    /**
     * A declared method.
     *
     * @param className      binary name, {@code com.acme.Outer$Inner}
     * @param name           method name; {@code <init>} for constructors, {@code <clinit>} for static initializers
     * @param parameterTypes simple names of the erased parameter types, {@code [String, int[]]}
     * @param file           source file
     * @param startLine      first line, including annotations
     * @param endLine        last line
     */
    record Method(String className, String name, List<String> parameterTypes, Path file, int startLine, int endLine) {

        String displayName() {
            return className.substring(className.lastIndexOf('.') + 1) + "." + name;
        }
    }

    private static final Pattern LAMBDA = Pattern.compile("lambda\\$(.+)\\$\\d+");

    private final List<Method> methods;

    private MethodIndex(List<Method> methods) {
        this.methods = List.copyOf(methods);
    }

    List<Method> methods() {
        return methods;
    }

    /** An index over methods already found. */
    static MethodIndex ofMethods(List<Method> methods) {
        return new MethodIndex(methods);
    }

    /** Indexes the given source files; files that do not parse are skipped. */
    static MethodIndex of(List<Path> files) throws IOException {
        var parser = new JavaParser(new ParserConfiguration().setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_25));
        var methods = new ArrayList<Method>();
        for (Path file : files) {
            var result = parser.parse(Files.readString(file));
            result.getResult().ifPresent(unit -> collect(unit, file, methods));
        }
        return new MethodIndex(methods);
    }

    private static void collect(CompilationUnit unit, Path file, List<Method> out) {
        String pkg = unit.getPackageDeclaration().map(p -> p.getNameAsString() + ".").orElse("");
        for (TypeDeclaration<?> type : unit.getTypes()) {
            collect(type, pkg + type.getNameAsString(), file, out);
        }
    }

    private static void collect(TypeDeclaration<?> type, String binaryName, Path file, List<Method> out) {
        for (var member : type.getMembers()) {
            switch (member) {
                case MethodDeclaration m -> out.add(method(binaryName, m.getNameAsString(), m, file));
                case ConstructorDeclaration c -> out.add(method(binaryName, "<init>", c, file));
                case InitializerDeclaration i when i.isStatic() ->
                        out.add(new Method(binaryName, "<clinit>", List.of(), file, begin(i), end(i)));
                case TypeDeclaration<?> nested -> collect(nested, binaryName + "$" + nested.getNameAsString(), file, out);
                default -> {
                    // Fields and instance initializers hold no frames of their own.
                }
            }
        }
    }

    private static Method method(String className, String name, CallableDeclaration<?> callable, Path file) {
        var types = callable.getParameters().stream().map(MethodIndex::simpleErasedType).toList();
        return new Method(className, name, types, file, begin(callable), end(callable));
    }

    private static String simpleErasedType(Parameter parameter) {
        String type = parameter.getType().asString().replaceAll("<.*>", "");
        type = type.substring(type.lastIndexOf('.') + 1);
        return parameter.isVarArgs() ? type + "[]" : type;
    }

    private static int begin(Node node) {
        return node.getRange().map(r -> r.begin.line).orElse(0);
    }

    private static int end(Node node) {
        return node.getRange().map(r -> r.end.line).orElse(0);
    }

    /** The declaration a stack frame runs in, if it is in the indexed sources. */
    Optional<Method> find(FrameKey frame) {
        String name = declaredName(frame.methodName());
        List<Method> sameName = methods.stream()
                .filter(m -> m.className().equals(frame.className()) && m.name().equals(name))
                .toList();
        boolean inLambda = LAMBDA.matcher(frame.methodName()).matches();
        if (sameName.size() <= 1 || inLambda) {
            // A lambda's descriptor describes the lambda, not its enclosing method: no overload to pick.
            return sameName.stream().findFirst();
        }
        List<String> parameterTypes = descriptorTypes(frame.descriptor());
        return sameName.stream().filter(m -> m.parameterTypes().equals(parameterTypes)).findFirst()
                .or(() -> sameName.stream().filter(m -> m.parameterTypes().size() == parameterTypes.size()).findFirst());
    }

    /**
     * The name in the source of the method a frame runs in: {@code lambda$toDto$0} runs in
     * {@code toDto}, {@code lambda$new$0} in a constructor, {@code lambda$static$0} in a static
     * initializer.
     */
    private static String declaredName(String frameMethodName) {
        var lambda = LAMBDA.matcher(frameMethodName);
        if (!lambda.matches()) {
            return frameMethodName;
        }
        return switch (lambda.group(1)) {
            case "new" -> "<init>";
            case "static" -> "<clinit>";
            default -> lambda.group(1);
        };
    }

    /** {@code (Ljava/lang/String;[IJ)V} to {@code [String, int[], long]}. */
    static List<String> descriptorTypes(String descriptor) {
        var types = new ArrayList<String>();
        int i = descriptor.indexOf('(') + 1;
        int end = descriptor.indexOf(')');
        while (i > 0 && i < end) {
            int dims = 0;
            while (descriptor.charAt(i) == '[') {
                dims++;
                i++;
            }
            String type;
            char c = descriptor.charAt(i);
            if (c == 'L') {
                int semicolon = descriptor.indexOf(';', i);
                String binary = descriptor.substring(i + 1, semicolon);
                type = binary.substring(Math.max(binary.lastIndexOf('/'), binary.lastIndexOf('$')) + 1);
                i = semicolon + 1;
            } else {
                type = switch (c) {
                    case 'Z' -> "boolean";
                    case 'B' -> "byte";
                    case 'C' -> "char";
                    case 'S' -> "short";
                    case 'I' -> "int";
                    case 'J' -> "long";
                    case 'F' -> "float";
                    case 'D' -> "double";
                    default -> String.valueOf(c);
                };
                i++;
            }
            types.add(type + "[]".repeat(dims));
        }
        return types;
    }
}
