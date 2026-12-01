package io.github.bitshiftdev.mavendetective.core.env;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class HostTest {

    @TempDir
    Path tmp;

    private Host wslLike() {
        PathMapper paths = text -> text.startsWith("/home/u/") ? tmp.resolve(text.substring("/home/u/".length())) : null;
        return new Host(tmp, Collections.<String, String>emptyMap(), paths, false);
    }

    @Test
    void logPathTakesTheTranslatedPath() {
        assertEquals(tmp.resolve("app/pom.xml"), wslLike().logPath(" /home/u/app/pom.xml "));
    }

    @Test
    void logPathStillRejectsNetworkPathsTheMapperDoesNotKnow() {
        assertNull(wslLike().logPath("//server/share/pom.xml"));
        assertNull(Host.local().logPath("\\\\server\\share\\pom.xml"));
    }

    @Test
    void environmentUsesTheMapperForLogPathsAndSettings() {
        Environment env = Environment.builder().host(wslLike()).build();
        assertEquals(tmp.resolve("app/pom.xml"), env.localPath("/home/u/app/pom.xml"));
        assertNull(env.localPath("//server/share/pom.xml"));
    }

    @Test
    void pathListSeparatorFollowsTheOperatingSystemOfTheHost() {
        assertEquals(":", wslLike().pathListSeparator());
        assertEquals(";", new Host(null, Collections.<String, String>emptyMap(), PathMapper.NONE, true).pathListSeparator());
    }
}
