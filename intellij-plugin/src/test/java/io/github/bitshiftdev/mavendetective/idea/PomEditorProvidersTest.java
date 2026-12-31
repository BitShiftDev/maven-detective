package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.codeInsight.codeVision.CodeVisionEntry;
import com.intellij.codeInsight.codeVision.ui.model.ClickableTextCodeVisionEntry;
import com.intellij.codeInsight.daemon.LineMarkerInfo;
import com.intellij.codeInsight.hints.declarative.CollapseState;
import com.intellij.codeInsight.hints.declarative.CollapsiblePresentationTreeBuilder;
import com.intellij.codeInsight.hints.declarative.HintFormat;
import com.intellij.codeInsight.hints.declarative.InlayActionData;
import com.intellij.codeInsight.hints.declarative.InlayHintsCollector;
import com.intellij.codeInsight.hints.declarative.InlayPayload;
import com.intellij.codeInsight.hints.declarative.InlayPosition;
import com.intellij.codeInsight.hints.declarative.InlayTreeSink;
import com.intellij.codeInsight.hints.declarative.InlineInlayPosition;
import com.intellij.codeInsight.hints.declarative.PresentationTreeBuilder;
import com.intellij.codeInsight.hints.declarative.SharedBypassCollector;
import com.intellij.codeInsight.hints.declarative.StringInlayActionPayload;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.xml.XmlTag;
import io.github.bitshiftdev.mavendetective.core.Cancellation;
import io.github.bitshiftdev.mavendetective.core.deps.ConflictMatrix;
import io.github.bitshiftdev.mavendetective.core.deps.DuplicateClasses;
import io.github.bitshiftdev.mavendetective.core.deps.JarIndex;
import io.github.bitshiftdev.mavendetective.core.pom.PomLocator;
import kotlin.Pair;
import kotlin.Unit;
import kotlin.jvm.functions.Function0;
import kotlin.jvm.functions.Function1;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static io.github.bitshiftdev.mavendetective.idea.ModelProject.dep;

/**
 * Antworten im Editor der {@code pom.xml} (U4), je Provider an echten Befunden aus {@link PomInsights}: Inlay mit
 * der verwalteten Version hinter der {@code <artifactId>}, Code Vision über abweichenden Dependencies, Gutter-Icon
 * bei doppelten Klassen. Aufgerufen wie von der Plattform, nur ohne den Daemon dazwischen.
 */
public class PomEditorProvidersTest extends PomFixtureTestCase {

    private static final String PARENT = """
            <project>
              <modelVersion>4.0.0</modelVersion>
              <groupId>org.example</groupId>
              <artifactId>parent</artifactId>
              <version>1</version>
              <packaging>pom</packaging>
              <dependencyManagement>
                <dependencies>
                  <dependency>
                    <groupId>org.lib</groupId>
                    <artifactId>lib</artifactId>
                    <version>2.5</version>
                  </dependency>
                </dependencies>
              </dependencyManagement>
            </project>
            """;

    private static final String CHILD = """
            <project>
              <modelVersion>4.0.0</modelVersion>
              <parent>
                <groupId>org.example</groupId>
                <artifactId>parent</artifactId>
                <version>1</version>
                <relativePath>parent/pom.xml</relativePath>
              </parent>
              <artifactId>app</artifactId>
              <dependencies>
                <dependency>
                  <groupId>org.lib</groupId>
                  <artifactId>lib</artifactId>
                </dependency>
                <dependency>
                  <groupId>org.other</groupId>
                  <artifactId>pinned</artifactId>
                  <version>1.0</version>
                </dependency>
              </dependencies>
            </project>
            """;

    /** Ein Inlay, wie es die Plattform zeichnen würde. */
    private record Hint(int offset, String text, String tooltip, @Nullable InlayActionData action) {
    }

    /** Sammelt, was der Collector der Plattform übergibt. */
    private static final class Sink implements InlayTreeSink {
        final List<Hint> hints = new ArrayList<>();

        @Override
        public void addPresentation(@NotNull InlayPosition position, @Nullable List<InlayPayload> payloads,
                                    @Nullable String tooltip, @NotNull HintFormat format,
                                    @NotNull Function1<? super PresentationTreeBuilder, Unit> builder) {
            Texts texts = new Texts();
            builder.invoke(texts);
            hints.add(new Hint(((InlineInlayPosition) position).getOffset(), texts.text.toString(), tooltip, texts.action));
        }

        @Override
        public void whenOptionEnabled(@NotNull String optionId, @NotNull Function0<Unit> block) {
            block.invoke();
        }
    }

    private static final class Texts implements PresentationTreeBuilder {
        final StringBuilder text = new StringBuilder();
        InlayActionData action;

        @Override
        public void list(@NotNull Function1<? super PresentationTreeBuilder, Unit> builder) {
            builder.invoke(this);
        }

        @Override
        public void collapsibleList(@NotNull CollapseState state,
                                    @NotNull Function1<? super CollapsiblePresentationTreeBuilder, Unit> expanded,
                                    @NotNull Function1<? super CollapsiblePresentationTreeBuilder, Unit> collapsed) {
            throw new AssertionError("nicht erwartet");
        }

        @Override
        public void text(@NotNull String s, @Nullable InlayActionData data) {
            text.append(s);
            if (data != null) {
                action = data;
            }
        }

        @Override
        public void clickHandlerScope(@NotNull InlayActionData data, @NotNull Function1<? super PresentationTreeBuilder, Unit> builder) {
            action = data;
            builder.invoke(this);
        }
    }

    private PsiFile open(VirtualFile file) {
        myFixture.configureFromExistingVirtualFile(file);
        settle();
        return myFixture.getFile();
    }

    private List<Hint> inlays(PsiFile file) {
        InlayHintsCollector collector = new ManagedVersionInlayProvider().createCollector(file, myFixture.getEditor());
        Sink sink = new Sink();
        if (collector != null) {
            for (PsiElement e : PsiTreeUtil.collectElements(file, x -> true)) {
                ((SharedBypassCollector) collector).collectFromElement(e, sink);
            }
        }
        return sink.hints;
    }

    private static String artifactOf(PsiElement inDependency) {
        XmlTag dep = PsiTreeUtil.getParentOfType(inDependency, XmlTag.class, false);
        while (dep != null && !"dependency".equals(dep.getLocalName())) {
            dep = dep.getParentTag();
        }
        assertNotNull(dep);
        return dep.getSubTagText("artifactId");
    }

    // --- Inlay „2.5 · parent“ ---

    public void testInlayZeigtDieVerwalteteVersionHinterDerArtifactId() throws Exception {
        write(root.resolve("parent/pom.xml"), PARENT);
        PsiFile file = open(writePom(CHILD));

        List<Hint> hints = inlays(file);

        assertEquals(hints.toString(), 1, hints.size());
        Hint hint = hints.get(0);
        String text = file.getText();
        assertEquals("direkt hinter </artifactId> von lib",
                text.indexOf("<artifactId>lib</artifactId>") + "<artifactId>lib</artifactId>".length(), hint.offset());
        assertTrue(hint.text(), hint.text().startsWith("2.5"));
        assertNotNull(hint.tooltip());
        assertEquals(ManagedVersionInlayProvider.HANDLER_ID, hint.action().getHandlerId());
        String location = ((StringInlayActionPayload) hint.action().getPayload()).getText();
        assertTrue("Klick springt in die Parent-POM: " + location, location.startsWith(root.resolve("parent/pom.xml") + ":"));
    }

    public void testOhneVerwalteteVersionenKeinCollector() throws Exception {
        PsiFile file = open(writePom(CHILD));   // Parent fehlt
        assertNull(new ManagedVersionInlayProvider().createCollector(file, myFixture.getEditor()));
    }

    public void testNurPomXmlBekommtInlays() throws Exception {
        write(root.resolve("parent/pom.xml"), PARENT);
        PsiFile other = open(write(root.resolve("other.xml"), CHILD));
        assertNull(new ManagedVersionInlayProvider().createCollector(other, myFixture.getEditor()));
    }

    // --- Code Vision „2 Module · 2 Versionen“ ---

    /** Reactor mit {@code app} (lib 1.0) und {@code svc} (lib 2.0, common gleich): Matrix wie aus der Seite „Konflikt-Matrix“. */
    private ModelProject reactor() throws Exception {
        return new ModelProject(root).parent("", "app", "svc")
                .module("app", dep("org.lib:lib:1.0") + dep("org.lib:common:1.0"))
                .module("svc", dep("org.lib:lib:2.0") + dep("org.lib:common:1.0"));
    }

    private VirtualFile vf(Path file) {
        VirtualFile vf = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(file);
        assertNotNull(file.toString(), vf);
        return vf;
    }

    public void testCodeVisionStehtNurUeberAbweichendenDependencies() throws Exception {
        MavenDetectiveBundle.useForTests(MavenDetectiveBundle.Language.GERMAN);
        try {
            ModelProject p = reactor();
            PomLocator locator = p.locator();
            ConflictMatrix matrix = ConflictMatrix.build(locator, p.root, p.poms(locator), Map.of());
            PsiFile file = open(vf(p.pom("app")));
            PomInsights.getInstance(getProject()).setConflicts(matrix);

            List<Pair<TextRange, CodeVisionEntry>> entries = new ConflictCodeVisionProvider().computeForEditor(myFixture.getEditor(), file);

            assertEquals(entries.toString(), 1, entries.size());
            TextRange range = entries.get(0).getFirst();
            assertEquals("lib", artifactOf(file.findElementAt(range.getStartOffset() + 1)));
            ClickableTextCodeVisionEntry entry = (ClickableTextCodeVisionEntry) entries.get(0).getSecond();
            assertEquals("2 Module · 2 Versionen", entry.getText());
            assertEquals(ConflictCodeVisionProvider.ID, entry.getProviderId());
        } finally {
            MavenDetectiveBundle.useForTests(null);
        }
    }

    public void testOhneMatrixKeineCodeVision() throws Exception {
        ModelProject p = reactor();
        PsiFile file = open(vf(p.pom("app")));
        PomInsights.getInstance(getProject()).setConflicts(null);
        assertEmpty(new ConflictCodeVisionProvider().computeForEditor(myFixture.getEditor(), file));
    }

    // --- Gutter-Icon bei doppelten Klassen ---

    /** {@code a} (über {@code direct}) teilt eine Klasse mit {@code b}: die Exclusion setzt an {@code direct} an. */
    private ModelProject clash() throws Exception {
        return new ModelProject(root).parent("", "app")
                .module("app", dep("org.example:direct:1.0") + dep("org.b:b:1.0") + dep("org.ok:ok:1.0"))
                .repoPom("org.example:direct:1.0", "org.a:a:1.0").repoJar("org.example:direct:1.0", "org.direct.D")
                .repoPom("org.a:a:1.0").repoJar("org.a:a:1.0", "org.x.One=a")
                .repoPom("org.b:b:1.0").repoJar("org.b:b:1.0", "org.x.One=b", "org.b.Own")
                .repoPom("org.ok:ok:1.0").repoJar("org.ok:ok:1.0", "org.ok.Own");
    }

    private List<LineMarkerInfo<?>> markers(PsiFile file) {
        List<LineMarkerInfo<?>> out = new ArrayList<>();
        PomFindingsLineMarkerProvider provider = new PomFindingsLineMarkerProvider();
        for (PsiElement e : PsiTreeUtil.collectElements(file, x -> x.getFirstChild() == null)) {
            LineMarkerInfo<?> info = provider.getLineMarkerInfo(e);
            if (info != null) {
                out.add(info);
            }
        }
        return out;
    }

    /** Beide JARs mit {@code org.x.One} kommen über Dependencies dieser POM: {@code direct} (Exclusion) und {@code b} (direkt). */
    public void testGutterIconAnDenDependenciesDerDoppeltenKlasse() throws Exception {
        ModelProject p = clash();
        PomLocator locator = p.locator();
        DuplicateClasses duplicates = DuplicateClasses.build(locator, p.poms(locator), Map.of(), new JarIndex(), Cancellation.NONE);
        assertFalse("Fund im Kern", duplicates.clashes().isEmpty());
        PsiFile file = open(vf(p.pom("app")));
        PomInsights.getInstance(getProject()).setDuplicates(duplicates);

        List<LineMarkerInfo<?>> markers = markers(file);

        List<String> artifacts = new ArrayList<>();
        for (LineMarkerInfo<?> marker : markers) {
            artifacts.add(artifactOf(marker.getElement()));
            assertEquals("auf dem Namen des öffnenden Tags", "dependency", marker.getElement().getText());
            String tooltip = marker.getLineMarkerTooltip();
            assertTrue(tooltip, tooltip != null && !tooltip.isBlank());
            assertNotNull("Klick öffnet das Popup", marker.getNavigationHandler());
        }
        assertEquals("nicht an org.ok:ok", List.of("direct", "b"), artifacts);
    }

    public void testOhneGepruefteDuplikateKeinGutterIcon() throws Exception {
        ModelProject p = clash();
        PsiFile file = open(vf(p.pom("app")));
        PomInsights.getInstance(getProject()).setDuplicates(null);
        assertEmpty(markers(file));
    }
}
