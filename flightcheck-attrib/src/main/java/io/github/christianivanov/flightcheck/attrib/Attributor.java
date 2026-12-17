package io.github.christianivanov.flightcheck.attrib;

import io.github.christianivanov.flightcheck.attrib.MethodIndex.Method;
import io.github.christianivanov.flightcheck.core.FrameKey;
import io.github.christianivanov.flightcheck.diff.Comparison;
import io.github.christianivanov.flightcheck.diff.Finding;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Relates findings to the methods a pull request changed.
 *
 * <p>The changed methods are the ones whose lines the diff touches, found by parsing the changed
 * Java files of the head checkout. A finding on a changed method is {@link AttributionKind#DIRECT};
 * one on an unchanged method that a changed method calls is {@link AttributionKind#CALLEE};
 * anything else is {@link AttributionKind#UNATTRIBUTED}. Whole-scenario findings have no method
 * and get no attribution.
 */
public final class Attributor {

    /** Longest hunk handed to the report and the LLM. */
    public static final int MAX_HUNK_LINES = 60;

    /** Unchanged lines shown around a method's changes. */
    private static final int CONTEXT_LINES = 3;

    private final Path repoRoot;
    private final List<Path> sourceRoots;
    private final UnifiedDiff diff;
    private final List<Method> changedMethods;
    private final Map<Path, MethodIndex> indexedFiles = new LinkedHashMap<>();

    /**
     * @param repoRoot    root of the head checkout; diff paths are relative to it
     * @param sourceRoots Java source roots, relative to {@code repoRoot}, such as {@code src/main/java}
     * @param diff        the pull request's diff
     */
    public Attributor(Path repoRoot, List<Path> sourceRoots, UnifiedDiff diff) throws IOException {
        this.repoRoot = repoRoot;
        this.sourceRoots = sourceRoots.stream().map(repoRoot::resolve).map(Path::normalize).toList();
        this.diff = diff;
        this.changedMethods = findChangedMethods();
    }

    /** Attributions of the findings that have a method, by finding id. */
    public Map<String, Attribution> attribute(Comparison comparison) throws IOException {
        var attributions = new LinkedHashMap<String, Attribution>();
        for (Finding finding : comparison.findings()) {
            if (finding.frame().isPresent()) {
                attributions.put(finding.id(), attribute(finding.frame().get(), finding));
            }
        }
        return attributions;
    }

    private Attribution attribute(FrameKey frame, Finding finding) throws IOException {
        Optional<Method> declaration = declarationOf(frame);
        var location = declaration.map(m -> new Attribution.Location(relative(m.file()), m.startLine(), m.endLine()));

        Optional<Method> changedItself = changedMethod(frame);
        if (changedItself.isPresent()) {
            return new Attribution(AttributionKind.DIRECT, location,
                    List.of(changedItself.get().displayName()), hunksOf(List.of(changedItself.get())));
        }

        List<Method> changedCallers = finding.callers().stream().sorted()
                .flatMap(caller -> changedMethod(caller).stream())
                .distinct()
                .toList();
        if (!changedCallers.isEmpty()) {
            return new Attribution(AttributionKind.CALLEE, location,
                    changedCallers.stream().map(Method::displayName).toList(), hunksOf(changedCallers));
        }
        return new Attribution(AttributionKind.UNATTRIBUTED, location, List.of(), List.of());
    }

    private List<Method> findChangedMethods() throws IOException {
        var changedJavaFiles = new ArrayList<Path>();
        for (String path : diff.files().keySet()) {
            Path file = repoRoot.resolve(path).normalize();
            if (path.endsWith(".java") && Files.isRegularFile(file) && underSourceRoot(file)) {
                changedJavaFiles.add(file);
            }
        }
        return MethodIndex.of(changedJavaFiles).methods().stream()
                .filter(method -> fileChange(method.file())
                        .map(change -> change.touches(method.startLine(), method.endLine()))
                        .orElse(false))
                .toList();
    }

    private Optional<Method> changedMethod(FrameKey frame) {
        return MethodIndex.ofMethods(changedMethods).find(frame);
    }

    /** Finds the frame's declaration in {@code <source root>/<package path>/<TopLevelClass>.java}. */
    private Optional<Method> declarationOf(FrameKey frame) throws IOException {
        String topLevelClass = frame.className().split("\\$", 2)[0];
        String relativeFile = topLevelClass.replace('.', '/') + ".java";
        for (Path root : sourceRoots) {
            Path file = root.resolve(relativeFile);
            if (Files.isRegularFile(file)) {
                if (!indexedFiles.containsKey(file)) {
                    indexedFiles.put(file, MethodIndex.of(List.of(file)));
                }
                return indexedFiles.get(file).find(frame);
            }
        }
        return Optional.empty();
    }

    private List<CodeHunk> hunksOf(List<Method> methods) {
        var hunks = new ArrayList<CodeHunk>();
        for (Method method : methods) {
            fileChange(method.file()).ifPresent(change -> {
                for (var hunk : change.hunks()) {
                    excerpt(change.path(), hunk, method).ifPresent(hunks::add);
                }
            });
        }
        return hunks;
    }

    /** The lines of {@code hunk} that fall within {@code method}, with a little context, if any. */
    private static Optional<CodeHunk> excerpt(String path, UnifiedDiff.Hunk hunk, Method method) {
        int from = method.startLine() - CONTEXT_LINES;
        int to = method.endLine() + CONTEXT_LINES;
        var kept = new ArrayList<String>();
        int firstShown = -1;
        int lastShown = -1;
        int newLine = hunk.newStart();
        for (String line : hunk.lines()) {
            boolean removed = line.startsWith("-");
            if (newLine >= from && newLine <= to && kept.size() < MAX_HUNK_LINES) {
                kept.add(line);
                firstShown = firstShown < 0 ? newLine : firstShown;
                lastShown = removed ? lastShown : newLine;
            }
            if (!removed) {
                newLine++;
            }
        }
        boolean hasChange = kept.stream().anyMatch(l -> l.startsWith("+") || l.startsWith("-"));
        if (!hasChange) {
            return Optional.empty();
        }
        return Optional.of(new CodeHunk(path, firstShown, Math.max(firstShown, lastShown), String.join("\n", kept)));
    }

    private Optional<UnifiedDiff.FileChange> fileChange(Path file) {
        return diff.file(relative(file));
    }

    private boolean underSourceRoot(Path file) {
        return sourceRoots.stream().anyMatch(file::startsWith);
    }

    private String relative(Path file) {
        return repoRoot.toAbsolutePath().normalize().relativize(file.toAbsolutePath().normalize())
                .toString().replace('\\', '/');
    }
}
