package io.github.bitshiftdev.mavendetective.idea;

/** Welche Module ein Lauf baut, ausgehend von den gewählten. */
enum LaunchTarget {
    /** Die gewählten Module samt ihren Untermodulen. */
    MODULE,
    /** Dazu alle Module, die sie brauchen ({@code -am}). */
    WITH_REQUIRED,
    /** Dazu alle Module, die von ihnen abhängen ({@code -amd}). */
    WITH_DEPENDENTS,
    /** Alles unter dem obersten Aggregator. */
    ROOT
}
