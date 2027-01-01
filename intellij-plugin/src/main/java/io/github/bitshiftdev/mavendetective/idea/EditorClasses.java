package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassOwner;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.util.ClassUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.uast.UClass;
import org.jetbrains.uast.UElement;
import org.jetbrains.uast.UMethod;
import org.jetbrains.uast.UastContextKt;

/**
 * Liest {@link EditorClass} aus der offenen Datei. Über UAST, die gemeinsame Sicht der Plattform auf Java und Kotlin: So
 * geht beides ohne Abhängigkeit vom Kotlin-Plugin.
 */
final class EditorClasses {

    private EditorClasses() {
    }

    /**
     * @param offset Einfügemarke; außerhalb jeder Klasse zählt die Klasse, die wie die Datei heißt, sonst die erste
     * @return {@code null}, wenn es keine Java- oder Kotlin-Datei ist. Nicht auf dem EDT aufrufen
     */
    static @Nullable EditorClass read(@NotNull Project project, @NotNull VirtualFile file, int offset) {
        return IdeMaven.read(() -> {
            PsiFile psi = !file.isValid() || project.isDisposed() ? null : PsiManager.getInstance(project).findFile(file);
            return psi instanceof PsiClassOwner owner ? at(owner, offset) : null;
        });
    }

    private static EditorClass at(PsiClassOwner file, int offset) {
        String method = null;
        PsiClass found = null;
        PsiElement element = file.findElementAt(Math.min(offset, Math.max(0, file.getTextLength() - 1)));
        for (PsiElement e = element; e != null && e != file && found == null; e = e.getParent()) {
            UElement u = UastContextKt.toUElement(e);
            if (u instanceof UMethod m) {
                method = m.isConstructor() ? null : m.getName();
            } else if (u instanceof UClass c) {
                if (c.getQualifiedName() == null) {
                    method = null;   // anonym oder lokal: zählt zur Methode außen herum
                } else {
                    found = c.getJavaPsi();
                }
            }
        }
        if (found == null) {
            method = null;
            found = mainClass(file);
        }
        String name = found == null ? null : ClassUtil.getJVMClassName(found);
        String packageName = file.getPackageName();
        if (name != null && !packageName.isEmpty()) {
            name = name.substring(packageName.length() + 1);
        }
        return new EditorClass(packageName, file.getVirtualFile().getNameWithoutExtension(), name, method);
    }

    private static @Nullable PsiClass mainClass(PsiClassOwner file) {
        PsiClass[] classes = file.getClasses();
        for (PsiClass c : classes) {
            if (file.getVirtualFile().getNameWithoutExtension().equals(c.getName())) {
                return c;
            }
        }
        return classes.length == 0 ? null : classes[0];
    }
}
