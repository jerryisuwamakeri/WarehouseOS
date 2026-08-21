package com.warehouse.grain.lot.domain;

/**
 * Quality grade assigned to a lot, best first.
 *
 * <p>{@link #rank()} makes the ordering explicit so that "at least grade B"
 * comparisons do not depend on {@code Enum.ordinal()}.
 */
public enum GrainGrade {

    /** Premium: clean, dry, minimal damage. Suitable for any outlet. */
    A(1),

    /** Merchantable: minor defects within trade tolerance. */
    B(2),

    /** Feed grade: noticeable damage, restricted outlets. */
    C(3),

    /** Fails minimum standards; must not be dispatched for consumption. */
    REJECT(4),

    /** Awaiting first inspection. */
    UNGRADED(99);

    private final int rank;

    GrainGrade(int rank) {
        this.rank = rank;
    }

    public int rank() {
        return rank;
    }

    /** True when this grade is at least as good as {@code minimum}. */
    public boolean meetsAtLeast(GrainGrade minimum) {
        if (minimum == null) {
            return this != UNGRADED;
        }
        return this != UNGRADED && this.rank <= minimum.rank;
    }

    /** Returns the worse of two grades, treating UNGRADED as unknown rather than bad. */
    public static GrainGrade worst(GrainGrade first, GrainGrade second) {
        if (first == null || first == UNGRADED) {
            return second;
        }
        if (second == null || second == UNGRADED) {
            return first;
        }
        return first.rank >= second.rank ? first : second;
    }

    public boolean isDispatchable() {
        return this == A || this == B || this == C;
    }
}
