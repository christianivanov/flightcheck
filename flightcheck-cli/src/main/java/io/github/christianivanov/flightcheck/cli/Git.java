package io.github.christianivanov.flightcheck.cli;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** The few git operations {@code flightcheck run} needs, through the git command line. */
final class Git {

    /** A git command that failed; its message is what git printed. */
    static final class GitException extends IOException {
        private static final long serialVersionUID = 1L;

        GitException(String message) {
            super(message);
        }
    }

    /**
     * A second checkout of the repository, sharing its history, in a directory of its own.
     * Closing it removes it again.
     */
    record Worktree(Git git, Path root) implements AutoCloseable {
        @Override
        public void close() throws IOException {
            git.run("worktree", "remove", "--force", root.toString());
        }
    }

    private final Path root;

    private Git(Path root) {
        this.root = root;
    }

    /** The repository {@code dir} belongs to. */
    static Git containing(Path dir) throws IOException {
        String root = new Git(dir).run("rev-parse", "--show-toplevel").strip();
        return new Git(Path.of(root));
    }

    Path root() {
        return root;
    }

    /** Where {@code dir} is inside the repository: {@code orders-service} for a module, empty for the root. */
    Path pathInRepository(Path dir) throws IOException {
        return Path.of(new Git(dir).run("rev-parse", "--show-prefix").strip());
    }

    /** The full id of the commit {@code ref} names. */
    String commit(String ref) throws IOException {
        try {
            return run("rev-parse", "--verify", "--quiet", ref + "^{commit}").strip();
        } catch (GitException e) {
            throw new GitException("Not a commit in " + root + ": " + ref);
        }
    }

    /**
     * The commit {@code head} branched off from {@code base}: what a pull request is measured
     * against, so that changes merged into {@code base} since are not charged to it.
     */
    String mergeBase(String base, String head) throws IOException {
        try {
            return run("merge-base", base, head).strip();
        } catch (GitException e) {
            throw new GitException("Found no common history for " + base + " and " + head
                    + ". In a shallow clone, fetch the full history (actions/checkout: fetch-depth: 0).");
        }
    }

    /** The current branch, or the short commit id when none is checked out. */
    String currentBranch() throws IOException {
        String branch = run("rev-parse", "--abbrev-ref", "HEAD").strip();
        return branch.equals("HEAD") ? run("rev-parse", "--short", "HEAD").strip() : branch;
    }

    /** The changes from one commit to another, as a unified diff. */
    String diff(String from, String to) throws IOException {
        return run("diff", "--no-color", "--no-ext-diff", from, to);
    }

    /** Checks out {@code commit} in {@code dir}, without touching the current checkout. */
    Worktree addWorktree(Path dir, String commit) throws IOException {
        run("worktree", "add", "--quiet", "--detach", dir.toString(), commit);
        return new Worktree(this, dir);
    }

    private String run(String... arguments) throws IOException {
        var command = new ArrayList<>(List.of("git", "-C", root.toString()));
        command.addAll(List.of(arguments));
        // stderr goes to a file: with both streams as pipes, git could stall writing to the one
        // nobody is reading yet.
        Path errors = Files.createTempFile("flightcheck-git-", ".log");
        try {
            var process =
                    new ProcessBuilder(command).redirectError(errors.toFile()).start();
            String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (waitFor(process) != 0) {
                String message =
                        Files.readString(errors, StandardCharsets.UTF_8).strip();
                throw new GitException("git " + String.join(" ", arguments) + " failed: " + message);
            }
            return out;
        } finally {
            Files.deleteIfExists(errors);
        }
    }

    private static int waitFor(Process process) throws IOException {
        try {
            return process.waitFor();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while running git", e);
        }
    }
}
