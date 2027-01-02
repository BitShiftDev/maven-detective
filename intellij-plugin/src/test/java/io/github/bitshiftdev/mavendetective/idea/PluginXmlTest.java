package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInspection.LocalInspectionTool;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.wm.ToolWindowFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * {@code plugin.xml} gegen den Code: Jede eingetragene Klasse gibt es, sie hat die Art, die der Erweiterungspunkt
 * erwartet, und die Plattform kann sie erzeugen; Beschreibungen, Icons und IDs, auf die der Code sich verlässt,
 * passen. Solche Fehler zeigen sich sonst erst in {@code runIde} – oder beim Nutzer als stumm fehlende Funktion.
 */
class PluginXmlTest {

    private static final Path RESOURCES = Paths.get("src/main/resources");
    private static final Path PLUGIN_XML = RESOURCES.resolve("META-INF/plugin.xml");
    private static Document xml;

    @BeforeAll
    static void lesen() throws Exception {
        xml = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(PLUGIN_XML.toFile());
    }

    private static List<Element> elements(String tag) {
        NodeList nodes = xml.getElementsByTagName(tag);
        List<Element> out = new ArrayList<>();
        for (int i = 0; i < nodes.getLength(); i++) {
            out.add((Element) nodes.item(i));
        }
        return out;
    }

    private static Element only(String tag) {
        List<Element> all = elements(tag);
        assertEquals(1, all.size(), tag);
        return all.get(0);
    }

    private static Class<?> load(String name) {
        try {
            // ohne Initialisierung: statische Blöcke (z. B. IdeCaches) brauchen eine laufende Plattform
            return Class.forName(name, false, PluginXmlTest.class.getClassLoader());
        } catch (ClassNotFoundException e) {
            return fail("plugin.xml nennt eine Klasse, die es nicht gibt: " + name);
        }
    }

    private static void assertKind(Class<?> expected, String className) {
        Class<?> c = load(className);
        assertTrue(expected.isAssignableFrom(c), className + " ist kein " + expected.getSimpleName());
        assertFalse(Modifier.isAbstract(c.getModifiers()), className + " ist abstrakt");
        assertTrue(Modifier.isPublic(c.getModifiers()), className + " ist nicht öffentlich");
    }

    /** Die Plattform erzeugt Erweiterungen und Aktionen über einen öffentlichen Konstruktor ohne Parameter. */
    private static void assertCreatable(String className) {
        try {
            load(className).getConstructor();
        } catch (NoSuchMethodException e) {
            fail(className + " hat keinen öffentlichen Konstruktor ohne Parameter");
        }
    }

    @Test
    void jedeErweiterungIstEineVorhandeneErzeugbareKlasse() {
        Set<String> classes = new HashSet<>();
        Element extensions = only("extensions");
        NodeList children = extensions.getElementsByTagName("*");
        for (int i = 0; i < children.getLength(); i++) {
            Element e = (Element) children.item(i);
            for (String attribute : List.of("implementation", "implementationClass", "factoryClass", "instance")) {
                if (e.hasAttribute(attribute)) {
                    classes.add(e.getAttribute(attribute));
                }
            }
            if (e.getTagName().equals("className")) {
                classes.add(e.getTextContent().trim());
            }
        }
        assertTrue(classes.size() >= 15, "Erweiterungen nicht gefunden: " + classes);
        for (String c : classes) {
            assertTrue(c.startsWith("io.github.bitshiftdev.mavendetective.idea."), c);
            assertCreatable(c);
        }
    }

    @Test
    void erweiterungenHabenDieErwarteteArt() {
        assertKind(ToolWindowFactory.class, only("toolWindow").getAttribute("factoryClass"));
        assertKind(Configurable.class, only("applicationConfigurable").getAttribute("instance"));
        for (Element inspection : elements("localInspection")) {
            assertKind(LocalInspectionTool.class, inspection.getAttribute("implementationClass"));
        }
        for (Element intention : elements("className")) {
            assertKind(IntentionAction.class, intention.getTextContent().trim());
        }
    }

    @Test
    void idsStimmenMitDemCodeUeberein() {
        assertEquals(BuildDoctorService.TOOL_WINDOW_ID, only("toolWindow").getAttribute("id"));
        assertEquals(BuildDoctorService.TOOL_WINDOW_ID, only("notificationGroup").getAttribute("id"),
                "Sprechblasen laufen über die Gruppe mit dem Namen des Tool-Windows");
        assertEquals(DetectiveConfigurable.ID, only("applicationConfigurable").getAttribute("id"));
        assertEquals(ManagedVersionInlayProvider.PROVIDER_ID, only("codeInsight.declarativeInlayProvider").getAttribute("providerId"));
        assertEquals(ManagedVersionInlayProvider.HANDLER_ID, only("codeInsight.inlayActionHandler").getAttribute("handlerId"));
    }

    @Test
    void jedeInspectionHatEineBeschreibung() throws Exception {
        List<Element> inspections = elements("localInspection");
        assertEquals(2, inspections.size());
        for (Element inspection : inspections) {
            String shortName = inspection.getAttribute("shortName");
            Path description = RESOURCES.resolve("inspectionDescriptions/" + shortName + ".html");
            assertTrue(Files.isRegularFile(description), "Beschreibung fehlt: " + description);
            assertFalse(Files.readString(description).isBlank(), description.toString());
            assertTrue(Set.of("XML", "JAVA").contains(inspection.getAttribute("language")), shortName);
        }
    }

    /** Ohne {@code description.html} und Vorher/Nachher-Beispiele zeigt die Plattform die Intention nicht in den Einstellungen. */
    @Test
    void jedeIntentionHatBeschreibungUndBeispiele() throws Exception {
        List<Element> intentions = elements("className");
        assertEquals(2, intentions.size());
        for (Element intention : intentions) {
            String simple = load(intention.getTextContent().trim()).getSimpleName();
            Path dir = RESOURCES.resolve("intentionDescriptions").resolve(simple);
            assertTrue(Files.isRegularFile(dir.resolve("description.html")), "Beschreibung fehlt: " + dir);
            assertFalse(Files.readString(dir.resolve("description.html")).isBlank(), simple);
            try (var files = Files.list(dir)) {
                List<String> names = files.map(p -> p.getFileName().toString()).toList();
                assertTrue(names.stream().anyMatch(n -> n.startsWith("before.") && n.endsWith(".template")), simple + ": " + names);
                assertTrue(names.stream().anyMatch(n -> n.startsWith("after.") && n.endsWith(".template")), simple + ": " + names);
            }
        }
    }

    @Test
    void jedeAktionIstEineErzeugbareAnAction() {
        List<Element> actions = elements("action");
        assertTrue(actions.size() >= 10, "Aktionen nicht gefunden");
        Set<String> ids = new HashSet<>();
        for (Element a : actions) {
            String id = a.getAttribute("id");
            assertTrue(id.startsWith("MavenDetective."), id);
            assertTrue(ids.add(id), "doppelte Aktion " + id);
            assertKind(AnAction.class, a.getAttribute("class"));
            assertCreatable(a.getAttribute("class"));
        }
        for (Element g : elements("add-to-group")) {
            String relative = g.getAttribute("relative-to-action");
            if (!relative.isEmpty() && relative.startsWith("MavenDetective.")) {
                assertTrue(ids.contains(relative), "add-to-group verweist auf unbekannte Aktion " + relative);
            }
        }
    }

    /** Listener: Klasse erfüllt das Topic; Projekt-Listener dürfen das Projekt im Konstruktor nehmen. */
    @Test
    void jederListenerErfuelltSeinTopic() {
        List<Element> listeners = elements("listener");
        assertEquals(4, listeners.size());
        for (Element l : listeners) {
            String className = l.getAttribute("class");
            Class<?> type = load(className);
            Class<?> topic = load(l.getAttribute("topic"));
            assertTrue(topic.isAssignableFrom(type), className + " erfüllt nicht " + topic.getName());
            boolean project = l.getParentNode() instanceof Element p && p.getTagName().equals("projectListeners");
            boolean creatable = false;
            for (var c : type.getConstructors()) {
                Class<?>[] params = c.getParameterTypes();
                creatable |= params.length == 0 || project && params.length == 1 && params[0] == Project.class;
            }
            assertTrue(creatable, className + " ist so nicht erzeugbar");
        }
    }

    /** Alte und neue Oberfläche, hell und dunkel; das Mapping der neuen Oberfläche zeigt auf vorhandene Dateien. */
    @Test
    void iconsGibtEsInAllenVarianten() throws Exception {
        String icon = only("toolWindow").getAttribute("icon");
        assertEquals("/icons/mavenDetective.svg", icon);
        Path classic = RESOURCES.resolve(icon.substring(1));
        assertTrue(Files.isRegularFile(classic), classic.toString());
        assertTrue(Files.isRegularFile(sibling(classic, "_dark")), "dunkle Variante fehlt");

        String mapping = Files.readString(RESOURCES.resolve(only("iconMapper").getAttribute("mappingFile")));
        Matcher m = Pattern.compile("\"([^\"]+\\.svg)\"\\s*:\\s*\"([^\"]+\\.svg)\"").matcher(mapping);
        int pairs = 0;
        while (m.find()) {
            pairs++;
            Path expui = RESOURCES.resolve("icons/expui").resolve(m.group(1));
            assertTrue(Files.isRegularFile(RESOURCES.resolve(m.group(2))), "Mapping-Ziel fehlt: " + m.group(2));
            assertTrue(Files.isRegularFile(expui), expui.toString());
            assertTrue(Files.isRegularFile(sibling(expui, "_dark")), "dunkle Variante fehlt: " + expui);
            assertTrue(Files.isRegularFile(sibling(expui, "@20x20")), "20 × 20 fehlt: " + expui);
            assertTrue(Files.isRegularFile(sibling(expui, "@20x20_dark")), "20 × 20 dunkel fehlt: " + expui);
        }
        assertEquals(1, pairs, mapping);
        assertTrue(Files.isRegularFile(RESOURCES.resolve("META-INF/pluginIcon.svg")), "Marketplace-Icon fehlt");
    }

    private static Path sibling(Path svg, String suffix) {
        String name = svg.getFileName().toString();
        return svg.resolveSibling(name.substring(0, name.length() - ".svg".length()) + suffix + ".svg");
    }

    @Test
    void abhaengigkeitenDieDerCodeBraucht() {
        Set<String> depends = new HashSet<>();
        for (Element d : elements("depends")) {
            if (!d.hasAttribute("optional")) {
                depends.add(d.getTextContent().trim());
            }
        }
        // Maven-Modell der IDE, XML-Inspection, Java-PSI (A5)
        assertEquals(Set.of("com.intellij.modules.platform", "org.jetbrains.idea.maven", "com.intellij.modules.xml",
                "com.intellij.java"), depends);
        assertEquals("messages.MavenDetectiveBundle", only("resource-bundle").getTextContent().trim());
    }

    /** Nur mit Maven Helper gelesen; ein Tippfehler darin fiele sonst nur bei dessen Nutzern auf. */
    @Test
    void mavenHelperMeldetNurSeinKennzeichenAn() throws Exception {
        List<Element> optional = new ArrayList<>();
        for (Element d : elements("depends")) {
            if (d.getAttribute("optional").equals("true")) {
                optional.add(d);
            }
        }
        assertEquals(1, optional.size());
        assertEquals("MavenRunHelper", optional.get(0).getTextContent().trim());

        Path file = PLUGIN_XML.resolveSibling(optional.get(0).getAttribute("config-file"));
        Document config = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file.toFile());
        Element extensions = (Element) config.getElementsByTagName("extensions").item(0);
        NodeList markers = extensions.getElementsByTagName("*");
        assertEquals(1, markers.getLength());
        Element marker = (Element) markers.item(0);
        Element point = only("extensionPoint");
        assertEquals(point.getAttribute("name"), marker.getTagName());
        assertEquals(MavenHelper.EP_NAME.getName(),
                extensions.getAttribute("defaultExtensionNs") + "." + marker.getTagName());
        assertEquals(MavenHelper.class.getName(), point.getAttribute("interface"));
        assertEquals(MavenHelper.class.getName(), marker.getAttribute("implementation"));
        assertCreatable(marker.getAttribute("implementation"));
    }
}
