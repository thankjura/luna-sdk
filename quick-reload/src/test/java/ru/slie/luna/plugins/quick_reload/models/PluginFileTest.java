package ru.slie.luna.plugins.quick_reload.models;

import org.apache.maven.artifact.versioning.ComparableVersion;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PluginFileTest {

    @Test
    void compareSatisfiesComparableContractIncludingSameVersionWithDeps() {
        List<PluginFile> items = List.of(
                new PluginFile("demo", new ComparableVersion("1.0.0"), false, Path.of("demo-1.0.0.jar")),
                new PluginFile("demo", new ComparableVersion("1.0.0"), true, Path.of("demo-1.0.0-a-jar-with-dependencies.jar")),
                new PluginFile("demo", new ComparableVersion("1.0.0"), true, Path.of("demo-1.0.0-b-jar-with-dependencies.jar")),
                new PluginFile("demo", new ComparableVersion("1.1.0-SNAPSHOT"), false, Path.of("demo-1.1.0-SNAPSHOT.jar")),
                new PluginFile("demo", new ComparableVersion("1.1.0"), false, Path.of("demo-1.1.0.jar"))
        );

        for (PluginFile a : items) {
            assertEquals(0, a.compareTo(a), "Reflexivity failed for " + a);
            for (PluginFile b : items) {
                int ab = Integer.signum(a.compareTo(b));
                int ba = Integer.signum(b.compareTo(a));
                assertEquals(-ba, ab, "Antisymmetry failed for " + a + " vs " + b);
                for (PluginFile c : items) {
                    if (a.compareTo(b) > 0 && b.compareTo(c) > 0) {
                        assertTrue(a.compareTo(c) > 0, "Transitivity failed for " + a + ", " + b + ", " + c);
                    }
                }
            }
        }
    }

    @Test
    void sortOrdersByVersionThenWithDepsThenFileName() {
        PluginFile v1Plain = new PluginFile("demo", new ComparableVersion("1.0.0"), false, Path.of("demo-1.0.0.jar"));
        PluginFile v1DepsA = new PluginFile("demo", new ComparableVersion("1.0.0"), true, Path.of("demo-1.0.0-a-jar-with-dependencies.jar"));
        PluginFile v1DepsB = new PluginFile("demo", new ComparableVersion("1.0.0"), true, Path.of("demo-1.0.0-b-jar-with-dependencies.jar"));
        PluginFile v2Plain = new PluginFile("demo", new ComparableVersion("2.0.0"), false, Path.of("demo-2.0.0.jar"));

        List<PluginFile> list = new ArrayList<>(List.of(v1DepsB, v2Plain, v1Plain, v1DepsA));
        Collections.sort(list);

        assertEquals(List.of(v1Plain, v1DepsA, v1DepsB, v2Plain), list);
    }
}
