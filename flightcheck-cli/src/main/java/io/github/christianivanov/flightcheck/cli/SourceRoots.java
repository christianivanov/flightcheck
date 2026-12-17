package io.github.christianivanov.flightcheck.cli;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Finds the Java source roots of a checkout, so multi-module projects need no configuration. */
final class SourceRoots {

    private static final Path MAIN_JAVA = Path.of("src", "main", "java");
    private static final Set<String> SKIPPED = Set.of(".git", "target", "build", "node_modules", ".gradle", ".idea");

    private SourceRoots() {
    }

    /** Every {@code src/main/java} under {@code repo}, relative to it, outside build output. */
    static List<Path> discover(Path repo) throws IOException {
        var roots = new ArrayList<Path>();
        Files.walkFileTree(repo, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attributes) {
                if (SKIPPED.contains(String.valueOf(dir.getFileName()))) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                if (dir.endsWith(MAIN_JAVA)) {
                    roots.add(repo.relativize(dir));
                    return FileVisitResult.SKIP_SUBTREE;
                }
                return FileVisitResult.CONTINUE;
            }
        });
        roots.sort(null);
        return roots;
    }
}
