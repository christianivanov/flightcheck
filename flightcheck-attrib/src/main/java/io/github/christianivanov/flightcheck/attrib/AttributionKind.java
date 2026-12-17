package io.github.christianivanov.flightcheck.attrib;

/** How a finding relates to the code the pull request changed. */
public enum AttributionKind {
    /** The method the finding is attributed to was changed. */
    DIRECT,
    /** The method itself is unchanged, but a changed method calls it: for example, more often. */
    CALLEE,
    /** Nothing on the finding's stacks was changed: an indirect effect, or noise. Lowers confidence. */
    UNATTRIBUTED
}
