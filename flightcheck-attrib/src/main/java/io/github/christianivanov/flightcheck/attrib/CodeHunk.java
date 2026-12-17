package io.github.christianivanov.flightcheck.attrib;

/**
 * The part of a diff that changed one method.
 *
 * @param file      path relative to the repository root
 * @param startLine first line shown, in the new file
 * @param endLine   last line shown, in the new file
 * @param diff      the lines, each starting with {@code ' '}, {@code '+'} or {@code '-'}
 */
public record CodeHunk(String file, int startLine, int endLine, String diff) {

    /** How the report and the LLM refer to this hunk, for example {@code hunk:OrderMapper.java:78-90}. */
    public String reference() {
        return "hunk:" + file.substring(file.lastIndexOf('/') + 1) + ":" + startLine + "-" + endLine;
    }
}
