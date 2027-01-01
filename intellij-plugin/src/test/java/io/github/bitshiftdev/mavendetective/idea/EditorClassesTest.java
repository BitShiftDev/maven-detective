package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

import java.util.concurrent.TimeUnit;

/** Klasse und Methode an der Einfügemarke ({@code <caret>}), in Java und Kotlin. */
public class EditorClassesTest extends BasePlatformTestCase {

    private EditorClass read(String path, String text) throws Exception {
        myFixture.configureByText(path, text);
        VirtualFile file = myFixture.getFile().getVirtualFile();
        int offset = myFixture.getCaretOffset();
        return ApplicationManager.getApplication().executeOnPooledThread(() -> EditorClasses.read(getProject(), file, offset))
                .get(60, TimeUnit.SECONDS);
    }

    public void testMethodInJava() throws Exception {
        assertEquals(new EditorClass("com.acme", "OrderTest", "OrderTest", "sumsUp"),
                read("OrderTest.java", "package com.acme;\nclass OrderTest {\n  @Test void sumsUp() { int a<caret> = 1; }\n}\n"));
    }

    public void testNestedClassInJava() throws Exception {
        EditorClass nested = read("OrderTest.java",
                "package com.acme;\nclass OrderTest {\n  @Nested class Totals { class Deep { @Test void su<caret>ms() { } } }\n}\n");
        assertEquals("com.acme.OrderTest$Totals$Deep#sums", nested.qualified(nested.classWithMethod()));
    }

    public void testOutsideOfAMethodOnlyTheClass() throws Exception {
        assertEquals("OrderTest", read("OrderTest.java", "class OrderTest {\n  int a<caret>;\n  void b() { }\n}\n").classWithMethod());
        assertEquals("OrderTest", read("OrderTest.java", "class OrderTest {\n  OrderTest() { <caret> }\n}\n").classWithMethod());
    }

    public void testAnonymousAndLocalClassesBelongToTheMethod() throws Exception {
        assertEquals("OrderTest#sums", read("OrderTest.java",
                "class OrderTest {\n  void sums() { new Runnable() { public void run() { <caret> } }; }\n}\n").classWithMethod());
        assertEquals("OrderTest#sums", read("OrderTest.java",
                "class OrderTest {\n  void sums() { class Local { void run() { <caret> } } }\n}\n").classWithMethod());
        assertEquals("OrderTest", read("OrderTest.java",
                "class OrderTest {\n  Runnable r = new Runnable() { public void run() { <caret> } };\n}\n").classWithMethod());
    }

    public void testOutsideOfEveryClassTheOneNamedLikeTheFile() throws Exception {
        assertEquals("OrderTest", read("OrderTest.java", "import java.<caret>util.List;\nclass Helper { }\nclass OrderTest { }\n").className());
        assertEquals("Helper", read("OrderTest.java", "class Helper { }\n\n<caret>").className());
        assertNull(read("package-info.java", "package com.acme;<caret>\n").className());
    }

    public void testMethodInKotlin() throws Exception {
        assertEquals(new EditorClass("com.acme", "OrderTest", "OrderTest$Totals", "sums up"),
                read("OrderTest.kt", "package com.acme\nclass OrderTest {\n  inner class Totals {\n    fun `sums up`() { val a<caret> = 1 }\n  }\n}\n"));
        assertEquals("OrderTest", read("OrderTest.kt", "package com.acme\nclass OrderTest {\n  val a<caret> = 1\n}\n").classWithMethod());
        assertEquals("OrderTest#sums", read("OrderTest.kt",
                "class OrderTest {\n  fun sums() { listOf(1).forEach { println(it<caret>) } }\n}\n").classWithMethod());
    }

    public void testOtherFilesHaveNoClass() throws Exception {
        assertNull(read("notes.txt", "class<caret>"));
    }
}
