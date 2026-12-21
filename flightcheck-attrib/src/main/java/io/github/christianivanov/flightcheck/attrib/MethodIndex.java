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
import java.nio.charset.StandardCharsets;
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
        var parser =
                new JavaParser(new ParserConfiguration().setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_25));
        var methods = new ArrayList<Method>();
        for (Path file : files) {
            // Not Files.readString, which throws on a file that is not UTF-8: bytes it cannot
            // decode become U+FFFD here, and the line numbers, all that is needed, stay right.
            String source = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
            var result = parser.parse(source);
            result.getResult().ifPresent(unit -> collect(unit, file, methods));
        }
        return new MethodIndex(methods);
    }

    private static void collect(CompilationUnit unit, Path file, List<Method> out) {
        String pkg =
                unit.getPackageDeclaration().map(p -> p.getNameAsString() + ".").orElse("");
        for (TypeDeclaration<?> type : unit.getTypes()) {
            collect(type, pkg + type.getNameAsString(), file, out);
        }
    }

    private static void collect(TypeDeclaration<?> type, String binaryName, Path file, List<Method> out) {
        for (var member : type.getMembers()) {
            switch (member) {
                case MethodDeclaration m -> out.add(method(binaryName, m.getNameAsString(), m, file));
                case ConstructorDeclaration c -> out.add(method(binaryName, "<init>", c, file));
                case InitializerDeclaration i
                when i.isStatic() -> out.add(new Method(binaryName, "<clinit>", List.of(), file, begin(i), end(i)));
                case TypeDeclaration<?> nested ->
                    collect(nested, binaryName + "$" + nested.getNameAsString(), file, out);
                default -> {
                    // Fields and instance initializers hold no frames of their own.
                }
            }
        }
    }

    private static Method method(String className, String name, CallableDeclaration<?> callable, Path file) {
        var types = callable.getParameters().stream()
                .map(MethodIndex::simpleErasedType)
                .toList();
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
        return sameName.stream()
                .filter(m -> m.parameterTypes().equals(parameterTypes))
                .findFirst()
                .or(() -> sameName.stream()
                        .filter(m -> m.parameterTypes().size() == parameterTypes.size())
                        .findFirst());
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

    /**
     * The parameter types of a JVM method descriptor as simple source names:
     * {@code (Ljava/lang/String;[IJ)V} becomes {@code [String, int[], long]}.
     */
    static List<String> descriptorTypes(String descriptor) {
        int open = descriptor.indexOf('(');
        int close = descriptor.indexOf(')');
        if (open < 0 || close < open) {
            return List.of();
        }
        var types = new ArrayList<String>();
        var parameters = new DescriptorReader(descriptor.substring(open + 1, close));
        while (parameters.hasMore()) {
            types.add(parameters.nextType());
        }
        return types;
    }

    /** Reads field descriptors ({@code I}, {@code [J}, {@code Ljava/util/Map$Entry;}) one at a time. */
    private static final class DescriptorReader {

        private final String text;
        private int position;

        DescriptorReader(String text) {
            this.text = text;
        }

        boolean hasMore() {
            return position < text.length();
        }

        String nextType() {
            int dimensions = 0;
            while (text.charAt(position) == '[') {
                dimensions++;
                position++;
            }
            return elementType() + "[]".repeat(dimensions);
        }

        private String elementType() {
            char code = text.charAt(position++);
            if (code != 'L') {
                return primitive(code);
            }
            int semicolon = text.indexOf(';', position);
            String binaryName = text.substring(position, semicolon);
            position = semicolon + 1;
            return simpleName(binaryName);
        }

        /** {@code java/util/Map$Entry} to {@code Entry}, as it is written in source. */
        private static String simpleName(String binaryName) {
            int lastSeparator = Math.max(binaryName.lastIndexOf('/'), binaryName.lastIndexOf('$'));
            return binaryName.substring(lastSeparator + 1);
        }

        private static String primitive(char code) {
            return switch (code) {
                case 'Z' -> "boolean";
                case 'B' -> "byte";
                case 'C' -> "char";
                case 'S' -> "short";
                case 'I' -> "int";
                case 'J' -> "long";
                case 'F' -> "float";
                case 'D' -> "double";
                default -> throw new IllegalArgumentException("not a JVM type code: " + code);
            };
        }
    }
}
