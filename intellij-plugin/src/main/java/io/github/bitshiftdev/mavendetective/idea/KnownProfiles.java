package io.github.bitshiftdev.mavendetective.idea;

import io.github.bitshiftdev.mavendetective.core.pom.PomFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Profile, die die IDE kennt, und welches Modul sie kennt. Maven 4 nimmt nur die der Module, die es baut.
 *
 * @param all     aus allen POMs, ihren Parents und der {@code settings.xml}
 * @param modules Schlüssel ist die POM; ein Modul, das die IDE nicht ganz lesen konnte, fehlt
 */
record KnownProfiles(@NotNull List<String> all, @NotNull Map<Path, Module> modules) {

    static final KnownProfiles NONE = new KnownProfiles(List.of(), Map.of());

    /**
     * @param ids   auch die der Parents und der {@code settings.xml}
     * @param needs Module, die vorher zu bauen sind, eher zu viele als zu wenige; {@code null}: nicht bekannt
     */
    record Module(@NotNull Set<String> ids, @Nullable Set<Path> needs) {
    }

    /**
     * Ein Modul, wie es die IDE kennt.
     *
     * @param parent    POM des Parents im Projekt; {@code null}: Er liegt nicht darin, oder es gibt keinen
     * @param ids       ohne die des Parents im Projekt; ob sie dabei sind, hängt davon ab, wie die IDE ihn gelesen hat
     * @param artifacts {@code artifactId} der Dependencies, die gerade gelten
     */
    record Source(@NotNull Path pom, @NotNull String artifactId, @Nullable Path parent, @NotNull Set<String> ids,
                  @NotNull Set<String> artifacts) {
    }

    /**
     * Profile eines Parents, der nur im lokalen Repository liegt, und die seiner Parents.
     *
     * @return {@code null}: Eine der POMs fehlt dort oder ist nicht lesbar
     */
    static @Nullable Set<String> ofParent(@NotNull Path repository, @Nullable String groupId, @Nullable String artifactId,
                                          @Nullable String version) {
        Set<String> out = new HashSet<>();
        Set<Path> seen = new HashSet<>();
        String g = groupId;
        String a = artifactId;
        String v = version;
        while (a != null) {
            if (g == null || v == null) {
                return null;
            }
            PomFile pom;
            try {
                Path file = repository.resolve(g.replace('.', '/')).resolve(a).resolve(v).resolve(a + "-" + v + ".pom");
                if (!seen.add(file)) {
                    return null;
                }
                pom = PomFile.read(file);
            } catch (Exception ignored) {
                return null;   // fehlt, kein XML oder kein Pfad
            }
            for (PomFile.Profile profile : pom.getProfiles()) {
                out.add(profile.getId());
            }
            g = pom.getParentGroupId();
            a = pom.getParentArtifactId();
            v = pom.getParentVersion();
        }
        return out;
    }

    /** Liest die POMs. Nicht auf dem EDT aufrufen. */
    static @NotNull KnownProfiles of(@NotNull List<String> all, @NotNull List<Source> sources) {
        Map<Path, Source> byPom = new HashMap<>();
        Map<Path, Set<String>> references = new HashMap<>();
        Map<String, Set<Path>> byArtifactId = new HashMap<>();
        for (Source s : sources) {
            byPom.put(s.pom(), s);
            references.put(s.pom(), PomReferences.read(s.pom()));
            byArtifactId.computeIfAbsent(s.artifactId(), id -> new HashSet<>()).add(s.pom());
        }
        Map<Path, Module> modules = new HashMap<>();
        for (Source s : sources) {
            List<Source> chain = withParents(s, byPom);
            if (chain == null) {
                continue;
            }
            Set<String> ids = new HashSet<>();
            for (Source c : chain) {
                ids.addAll(c.ids());
            }
            modules.put(s.pom(), new Module(ids, needs(chain, references, byArtifactId)));
        }
        return new KnownProfiles(all, modules);
    }

    /** Das Modul und seine Parents im Projekt; {@code null}: Einer davon ist nicht ganz bekannt. */
    private static @Nullable List<Source> withParents(Source module, Map<Path, Source> byPom) {
        List<Source> out = new ArrayList<>();
        Source next = module;
        while (next != null && !out.contains(next)) {
            out.add(next);
            if (next.parent() != null && !byPom.containsKey(next.parent())) {
                return null;
            }
            next = byPom.get(next.parent());
        }
        return out;
    }

    /**
     * Was im Parent steht, gilt auch im Modul, und der Parent ist selbst vorher zu bauen.
     *
     * @return {@code null}: Eine der POMs ist nicht lesbar, oder ein Name steht erst im Lauf fest
     */
    private static @Nullable Set<Path> needs(List<Source> chain, Map<Path, Set<String>> references, Map<String, Set<Path>> byArtifactId) {
        Set<Path> out = new LinkedHashSet<>();
        for (Source s : chain) {
            Set<String> names = references.get(s.pom());
            if (names == null) {
                return null;
            }
            out.add(s.pom());
            for (String artifactId : names) {
                if (artifactId.contains("${")) {
                    return null;
                }
                out.addAll(byArtifactId.getOrDefault(artifactId, Set.of()));
            }
            for (String artifactId : s.artifacts()) {
                out.addAll(byArtifactId.getOrDefault(artifactId, Set.of()));
            }
        }
        out.remove(chain.get(0).pom());
        return out;
    }

    /**
     * Die Profile davon, die die IDE kennt, aber keines dieser Module.
     *
     * @return leer auch dann, wenn ein Modul darunter ist, das die IDE nicht ganz lesen konnte
     */
    @NotNull List<String> missingIn(@NotNull Collection<ReactorModule> built, @NotNull Collection<String> wanted) {
        Set<String> known = new HashSet<>();
        for (ReactorModule m : built) {
            Module module = modules.get(m.pom());
            if (module == null) {
                return List.of();
            }
            known.addAll(module.ids());
        }
        List<String> out = new ArrayList<>();
        for (String id : wanted) {
            if (all.contains(id) && !known.contains(id)) {
                out.add(id);
            }
        }
        return out;
    }
}
