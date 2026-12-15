package org.quarser;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Keeps the layers one-directional (see docs/ARCHITECTURE.md): a package may import only the
 * packages listed for it. "" is the root package (Engine, Result).
 */
class ArchitectureTest {
    static final Map<String, Set<String>> ALLOWED = Map.of(
            "", Set.of(),
            "jsonld", Set.of(),
            "parse", Set.of("jsonld"),
            "bind", Set.of("parse"),
            "engine", Set.of("", "bind", "parse", "jsonld"),
            "baseline", Set.of(""),
            "contenders", Set.of("", "jsonld", "parse", "bind", "engine", "baseline"),   // the engines the benchmarks compare
            "tools", Set.of("", "jsonld", "parse", "bind", "engine", "baseline"),
            "quickstart", Set.of("", "jsonld", "parse", "bind", "engine", "baseline"));   // entry points may use anything below them

    static final Pattern IMPORT = Pattern.compile("^import\\s+(?:static\\s+)?org\\.quarser\\.(?:([a-z]+)\\.)?[A-Z*]", Pattern.MULTILINE);

    @Test
    void layersOnlyDependDownwards() throws IOException {
        Path root = Path.of("src/main/java/org/quarser");
        List<String> violations = new ArrayList<>();
        try (Stream<Path> files = Files.walk(root)) {
            for (Path f : files.filter(x -> x.toString().endsWith(".java")).toList()) {
                String pkg = root.relativize(f).getParent() == null ? "" : root.relativize(f).getParent().toString().split("/")[0];
                assertTrue(ALLOWED.containsKey(pkg), "package '" + pkg + "' is not declared in ArchitectureTest.ALLOWED");
                Matcher m = IMPORT.matcher(Files.readString(f));
                while (m.find()) {
                    String dep = m.group(1) == null ? "" : m.group(1);
                    if (!dep.equals(pkg) && !ALLOWED.get(pkg).contains(dep))
                        violations.add(f.getFileName() + " (" + (pkg.isEmpty() ? "root" : pkg) + ") imports " + (dep.isEmpty() ? "root" : dep));
                }
            }
        }
        assertTrue(violations.isEmpty(), "layer violations: " + violations);
    }
}
