package io.github.christianivanov.flightcheck.attrib;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Optional;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A parsed {@code git diff}: for every file that still exists after the change, which of its
 * lines were added and where lines were removed, plus the hunks themselves for display. Line
 * numbers are those of the file after the change.
 */
public final class UnifiedDiff {

    /**
     * Changes to one file.
     *
     * @param path      path after the change, relative to the repository root
     * @param added     lines that were added or modified
     * @param deletions positions of removed lines: {@code p} means lines were removed between
     *                  line {@code p - 1} and line {@code p}
     * @param hunks     the hunks of the file, in order
     */
    public record FileChange(
            String path, NavigableSet<Integer> added, NavigableSet<Integer> deletions, List<Hunk> hunks) {

        public FileChange {
            added = Collections.unmodifiableNavigableSet(new TreeSet<>(added));
            deletions = Collections.unmodifiableNavigableSet(new TreeSet<>(deletions));
            hunks = List.copyOf(hunks);
        }

        /** Whether anything changed within lines {@code start..end}, both inclusive. */
        public boolean touches(int start, int end) {
            Integer firstAddedLine = added.ceiling(start);
            if (firstAddedLine != null && firstAddedLine <= end) {
                return true;
            }
            // A removal right before `start` belongs to whatever precedes the range.
            Integer firstDeletion = deletions.higher(start);
            return firstDeletion != null && firstDeletion <= end;
        }
    }

    /**
     * One hunk.
     *
     * @param newStart line of the new file where the hunk starts
     * @param lines    the hunk's lines, each starting with {@code ' '}, {@code '+'} or {@code '-'}
     */
    public record Hunk(int newStart, List<String> lines) {

        public Hunk {
            lines = List.copyOf(lines);
        }
    }

    private final Map<String, FileChange> files;

    private UnifiedDiff(Map<String, FileChange> files) {
        this.files = Collections.unmodifiableMap(files);
    }

    /** Parses the output of {@code git diff}. Deleted and binary files are left out. */
    public static UnifiedDiff parse(String text) {
        var parser = new Parser();
        text.lines().forEach(parser::accept);
        return new UnifiedDiff(parser.finish());
    }

    /** Files that exist after the change, by path. */
    public Map<String, FileChange> files() {
        return files;
    }

    public Optional<FileChange> file(String path) {
        return Optional.ofNullable(files.get(path));
    }

    /** Reads a diff line by line. Inside a hunk, its header says how many lines are left. */
    private static final class Parser {

        private static final Pattern HUNK_HEADER = Pattern.compile("^@@ -\\d+(?:,(\\d+))? \\+(\\d+)(?:,(\\d+))? @@.*");

        private final Map<String, FileChange> files = new LinkedHashMap<>();

        // The file being read; null between files and for deleted files.
        private String path;
        private NavigableSet<Integer> added;
        private NavigableSet<Integer> deletions;
        private List<Hunk> hunks;

        // The hunk being read; null outside hunks.
        private List<String> hunkLines;
        private int hunkStart;
        private int nextNewLine;
        private int oldLinesLeft;
        private int newLinesLeft;

        void accept(String line) {
            if (insideHunk(line)) {
                hunkLine(line);
                return;
            }
            closeHunk();
            if (line.startsWith("diff --git ")) {
                closeFile();
            } else if (line.startsWith("+++ ")) {
                openFile(line.substring(4));
            } else if (path != null) {
                Matcher header = HUNK_HEADER.matcher(line);
                if (header.matches()) {
                    openHunk(header);
                }
            }
        }

        Map<String, FileChange> finish() {
            closeHunk();
            closeFile();
            return files;
        }

        private boolean insideHunk(String line) {
            boolean linesLeft = hunkLines != null && (oldLinesLeft > 0 || newLinesLeft > 0);
            // A header always ends the hunk, even when its line counts were wrong.
            return linesLeft && !line.startsWith("@@ ") && !line.startsWith("diff --git ");
        }

        private void openFile(String target) {
            closeFile();
            String cleaned = target.strip();
            if (cleaned.equals("/dev/null")) {
                return; // the file was deleted
            }
            path = withoutPrefix(cleaned);
            added = new TreeSet<>();
            deletions = new TreeSet<>();
            hunks = new ArrayList<>();
        }

        private void openHunk(Matcher header) {
            oldLinesLeft = header.group(1) == null ? 1 : Integer.parseInt(header.group(1));
            nextNewLine = Integer.parseInt(header.group(2));
            newLinesLeft = header.group(3) == null ? 1 : Integer.parseInt(header.group(3));
            hunkStart = nextNewLine;
            hunkLines = new ArrayList<>();
        }

        private void hunkLine(String line) {
            char kind = line.isEmpty() ? ' ' : line.charAt(0); // some tools strip the space of empty context lines
            switch (kind) {
                case '+' -> {
                    added.add(nextNewLine);
                    nextNewLine++;
                    newLinesLeft--;
                }
                case '-' -> {
                    deletions.add(nextNewLine);
                    oldLinesLeft--;
                }
                case '\\' -> {
                    return; // "\ No newline at end of file"
                }
                default -> {
                    nextNewLine++;
                    oldLinesLeft--;
                    newLinesLeft--;
                }
            }
            hunkLines.add(line.isEmpty() ? " " : line);
        }

        private void closeHunk() {
            if (hunkLines != null) {
                hunks.add(new Hunk(hunkStart, hunkLines));
                hunkLines = null;
            }
        }

        private void closeFile() {
            if (path != null) {
                files.put(path, new FileChange(path, added, deletions, hunks));
                path = null;
            }
        }

        /** {@code b/src/Main.java} to {@code src/Main.java}; drops quotes and trailing timestamps. */
        private static String withoutPrefix(String target) {
            String unquoted = target.startsWith("\"") && target.endsWith("\"")
                    ? target.substring(1, target.length() - 1)
                    : target;
            int tab = unquoted.indexOf('\t');
            String file = tab >= 0 ? unquoted.substring(0, tab) : unquoted;
            return file.startsWith("b/") ? file.substring(2) : file;
        }
    }
}
