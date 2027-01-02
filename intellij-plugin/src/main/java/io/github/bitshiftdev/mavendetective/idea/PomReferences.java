package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Welche {@code artifactId} eine POM braucht: als Dependency, Plugin oder Extension, auch in Profilen, die gerade nicht
 * gelten. Das Modell der IDE kennt nur die der geltenden.
 */
final class PomReferences {

    /** Nennen ein Artefakt, ohne dass Maven es deshalb vorher baut, auch nicht bei einer importierten BOM. */
    private static final Set<String> NOT_NEEDED = Set.of("dependencyManagement", "pluginManagement", "exclusions", "parent");
    private static final String ARTIFACT_ID = "artifactId";
    /** {@code project/artifactId} ist der Name des Moduls selbst. */
    private static final int OWN_DEPTH = 2;

    private PomReferences() {
    }

    /** {@code null}: Die Datei fehlt oder ist kein gültiges XML. */
    static @Nullable Set<String> read(@NotNull Path pom) {
        XMLInputFactory factory = XMLInputFactory.newDefaultFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        try (InputStream in = Files.newInputStream(pom)) {
            return artifactIds(factory.createXMLStreamReader(in));
        } catch (IOException | XMLStreamException ignored) {
            return null;
        }
    }

    private static Set<String> artifactIds(XMLStreamReader xml) throws XMLStreamException {
        Set<String> out = new LinkedHashSet<>();
        int depth = 0;
        int skipped = 0;
        while (xml.hasNext()) {
            int event = xml.next();
            if (event == XMLStreamConstants.END_ELEMENT) {
                depth--;
                skipped = Math.max(0, skipped - 1);
            } else if (event == XMLStreamConstants.START_ELEMENT) {
                depth++;
                if (skipped > 0 || NOT_NEEDED.contains(xml.getLocalName())) {
                    skipped++;
                } else if (ARTIFACT_ID.equals(xml.getLocalName()) && depth > OWN_DEPTH) {
                    out.add(xml.getElementText().trim());
                    depth--;   // getElementText steht danach auf dem Ende
                }
            }
        }
        return out;
    }
}
