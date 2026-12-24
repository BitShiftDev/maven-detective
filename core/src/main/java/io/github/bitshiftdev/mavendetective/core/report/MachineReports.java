package io.github.bitshiftdev.mavendetective.core.report;

import io.github.bitshiftdev.mavendetective.core.Secrets;
import io.github.bitshiftdev.mavendetective.core.Texts;
import io.github.bitshiftdev.mavendetective.core.diagnosis.Diagnosis;
import io.github.bitshiftdev.mavendetective.core.diagnosis.Evidence;
import io.github.bitshiftdev.mavendetective.core.diagnosis.FixAction;
import io.github.bitshiftdev.mavendetective.core.io.Json;
import io.github.bitshiftdev.mavendetective.core.model.BuildFailure;
import io.github.bitshiftdev.mavendetective.core.model.SessionInfo;
import io.github.bitshiftdev.mavendetective.core.snapshot.SnapshotDiff;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Diagnosen für Programme: eigenes JSON mit allen Angaben und SARIF 2.1.0, das GitHub, GitLab und andere CI-Systeme
 * an der betroffenen Zeile eines Pull Requests anzeigen. Beide enthalten keine Zugangsdaten ({@link Secrets}) –
 * auch nicht in den Parametern der Fixes, die deshalb nicht zum Ausführen taugen.
 */
public final class MachineReports {

    /** Steigt nur, wenn Felder wegfallen oder ihre Bedeutung ändern; neue Felder können jederzeit dazukommen. */
    static final int JSON_FORMAT_VERSION = 1;
    private static final String NAME = "Maven Detective";
    private static final String HOME_PAGE = "https://github.com/BitShiftDev/maven-detective";
    private static final String SARIF_SCHEMA = "https://json.schemastore.org/sarif-2.1.0.json";
    /** Stelle für Diagnosen, die keine Datei im Projekt nennen: Code Scanning verwirft Ergebnisse ohne Ort. */
    private static final String FALLBACK_FILE = "pom.xml";

    private MachineReports() {
    }

    /**
     * Alle Angaben der Karte als ein JSON-Objekt in einer Zeile. Ohne Fehler im Build ist {@code diagnoses} leer;
     * {@code failed} sagt, ob der Build trotzdem gescheitert ist (Log mit unbekanntem Zeilenformat).
     */
    public static String json(List<Diagnosis> diagnoses, BuildFailure failure, SnapshotDiff changes) {
        Map<String, Object> root = new LinkedHashMap<String, Object>();
        root.put("formatVersion", (long) JSON_FORMAT_VERSION);
        root.put("tool", tool());
        root.put("failed", !diagnoses.isEmpty() || failure.reportsFailure());
        List<Object> list = new ArrayList<Object>();
        for (Diagnosis d : diagnoses) {
            list.add(diagnosis(d));
        }
        root.put("diagnoses", list);
        if (changes != null && !changes.isEmpty()) {
            Map<String, Object> c = new LinkedHashMap<String, Object>();
            c.put("headline", changes.headline());
            c.put("changes", changes.lines(Integer.MAX_VALUE));
            c.put("limitation", changes.limitationText());
            root.put("sinceLastGreenBuild", c);
        }
        root.put("environment", environment(failure.getSession()));
        return Json.write(Secrets.maskAll(root)) + "\n";
    }

    /**
     * SARIF 2.1.0 mit einem Ergebnis je Diagnose, das wahrscheinlichste als {@code error}, weitere als {@code warning}.
     * Ein grüner Build ergibt eine Datei ohne Ergebnisse; GitHub schließt damit frühere Meldungen.
     *
     * @param project Projektverzeichnis; Pfade gelten ab dem Git-Verzeichnis darüber. {@code null}: unbekannt
     */
    public static String sarif(List<Diagnosis> diagnoses, Path project) {
        SourceRoot root = SourceRoot.of(project);
        List<Object> rules = new ArrayList<Object>();
        List<Object> results = new ArrayList<Object>();
        for (int i = 0; i < diagnoses.size(); i++) {
            rules.add(rule(diagnoses.get(i)));
            results.add(result(diagnoses.get(i), i, root));
        }
        Map<String, Object> driver = tool();
        driver.put("informationUri", HOME_PAGE);
        driver.put("rules", rules);
        Map<String, Object> run = new LinkedHashMap<String, Object>();
        run.put("tool", Collections.singletonMap("driver", driver));
        run.put("results", results);
        Map<String, Object> log = new LinkedHashMap<String, Object>();
        log.put("$schema", SARIF_SCHEMA);
        log.put("version", "2.1.0");
        log.put("runs", Collections.singletonList(run));
        return Json.write(Secrets.maskAll(log)) + "\n";
    }

    // ---------------------------------------------------------------- JSON

    private static Map<String, Object> diagnosis(Diagnosis d) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("ruleId", d.getRuleId());
        out.put("number", (long) d.getNumber());
        out.put("category", d.getCategory());
        out.put("confidence", lower(d.getConfidence()));
        out.put("cause", d.getCause());
        List<Object> evidence = new ArrayList<Object>();
        for (Evidence e : d.getEvidence()) {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("kind", lower(e.getKind()));
            m.put("text", e.getText());
            m.put("file", e.getFile());
            m.put("line", e.getLine() > 0 ? (long) e.getLine() : null);
            evidence.add(m);
        }
        out.put("evidence", evidence);
        List<Object> fixes = new ArrayList<Object>();
        for (FixAction f : d.getFixes()) {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("type", f.getType());
            m.put("label", f.getLabel());
            m.put("params", f.getParams());
            fixes.add(m);
        }
        out.put("fixes", fixes);
        return out;
    }

    private static Map<String, Object> environment(SessionInfo s) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("maven", s.getMavenVersion());
        out.put("java", s.getJavaVersion());
        out.put("javaHome", s.getJavaHome());
        out.put("offline", s.getOffline());
        out.put("userSettings", s.getUserSettings());
        out.put("profiles", s.getActiveProfiles());
        out.put("goals", s.getGoals());
        return out;
    }

    // ---------------------------------------------------------------- SARIF

    private static Map<String, Object> rule(Diagnosis d) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("id", d.getRuleId());
        out.put("shortDescription", text(d.getCategory()));
        out.put("helpUri", HOME_PAGE + "#what-it-recognises");
        return out;
    }

    private static Map<String, Object> result(Diagnosis d, int index, SourceRoot root) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("ruleId", d.getRuleId());
        out.put("ruleIndex", (long) index);
        out.put("level", index == 0 ? "error" : "warning");
        out.put("message", text(message(d)));
        out.put("locations", Collections.singletonList(location(d, root)));
        Map<String, Object> properties = new LinkedHashMap<String, Object>();
        properties.put("confidence", lower(d.getConfidence()));
        out.put("properties", properties);
        return out;
    }

    /** Ursache und erste Behebung; „Datei öffnen“ entfällt, denn die Meldung steht schon an dieser Stelle. */
    private static String message(Diagnosis d) {
        for (FixAction f : d.getFixes()) {
            if (!FixAction.OPEN_FILE.equals(f.getType())) {
                return d.getCause() + "\n\n" + Texts.t("card.fix") + " " + Reports.fixLine(f);
            }
        }
        return d.getCause();
    }

    private static Map<String, Object> location(Diagnosis d, SourceRoot root) {
        String uri = null;
        int line = 1;
        for (Evidence e : d.getEvidence()) {
            uri = e.getFile() == null ? null : root.relativeUri(e.getFile());
            if (uri != null) {
                line = Math.max(1, e.getLine());
                break;
            }
        }
        Map<String, Object> physical = new LinkedHashMap<String, Object>();
        physical.put("artifactLocation", Collections.singletonMap("uri", uri != null ? uri : root.projectUri(FALLBACK_FILE)));
        physical.put("region", Collections.singletonMap("startLine", (long) line));
        return Collections.<String, Object>singletonMap("physicalLocation", physical);
    }

    /** SARIF liest {@code [text](ziel)} auch in einfachem Text als Link; Logzeilen meinen das nie so. */
    private static Map<String, Object> text(String s) {
        return Collections.<String, Object>singletonMap("text", s.replace("](", "] ("));
    }

    // ---------------------------------------------------------------- gemeinsam

    private static Map<String, Object> tool() {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("name", NAME);
        String version = MachineReports.class.getPackage().getImplementationVersion();
        if (version != null) {   // fehlt nur, wenn die Klassen nicht aus dem JAR kommen; SARIF erlaubt kein null
            out.put("version", version);
        }
        return out;
    }

    /** {@code LOG_LINE} → {@code log-line}, wie die Typen der Fixes geschrieben. */
    private static String lower(Enum<?> e) {
        return e.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
}
