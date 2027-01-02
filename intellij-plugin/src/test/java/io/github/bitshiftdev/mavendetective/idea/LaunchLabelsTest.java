package io.github.bitshiftdev.mavendetective.idea;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Wie der Ordner eines Laufs heißt. */
class LaunchLabelsTest {

    private static final Path SHOP = Path.of("/work/shop").toAbsolutePath();

    @Test
    void folderStartsWithTheNameOfTheProject() {
        assertEquals("shop", LaunchLabels.folder(SHOP, SHOP));
        assertEquals(Path.of("shop/service").toString(), LaunchLabels.folder(SHOP.resolve("service"), SHOP));
    }

    @Test
    void folderElsewhereIsTheWholePath() {
        Path elsewhere = SHOP.resolveSibling("shop2");
        assertEquals(elsewhere.toString(), LaunchLabels.folder(elsewhere, SHOP));
        assertEquals(SHOP.toString(), LaunchLabels.folder(SHOP, null));
    }
}
