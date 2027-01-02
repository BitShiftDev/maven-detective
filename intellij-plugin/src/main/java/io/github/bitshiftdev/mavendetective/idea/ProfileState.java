package io.github.bitshiftdev.mavendetective.idea;

/** Was für einen Lauf mit einem Profil geschieht. */
enum ProfileState {
    ON,
    OFF,
    /** Maven entscheidet: Das Profil steht nicht im Befehl. */
    MAVEN
}
