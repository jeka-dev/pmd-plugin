package _dev.test;

import dev.jeka.core.api.depmanagement.JkRepo;
import dev.jeka.core.api.depmanagement.resolution.JkDependencyResolver;
import dev.jeka.core.api.file.JkPathTreeSet;
import dev.jeka.core.api.system.JkException;
import dev.jeka.plugins.pmd.JkPmd;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class JkPmdTest {

    static final String CLEAN_CLASS = """
            package demo;

            public final class Clean {

                private Clean() {
                }

                public static String value() {
                    return "clean";
                }
            }
            """;

    // Violates ControlStatementBraces (priority 3) at 9:19, and UnnecessaryImport (priority 4) at 3:1
    static final String FLAWED_CLASS = """
            package demo;

            import java.util.List;

            public final class Flawed {
                private Flawed() {
                }
                public static String value(boolean flag) {
                    if (flag) return "yes";
                    return "no";
                }
            }
            """;

    static final String RULESET = """
            <?xml version="1.0"?>
            <ruleset name="test" xmlns="http://pmd.sourceforge.net/ruleset/2.0.0">
              <description>Test</description>
              <rule ref="%s"/>
            </ruleset>
            """;

    static final String BRACES_RULE = "category/java/codestyle.xml/ControlStatementBraces";

    // A resolver failing on any download: proves that PMD is not fetched
    static final JkDependencyResolver OFFLINE_RESOLVER =
            JkDependencyResolver.of(JkRepo.of("http://localhost:1/no-repo"));

    @TempDir
    Path baseDir;

    @Test
    void run_noJavaFile_returnsEmptyResultWithoutDownloading() throws IOException {
        write("src/README.txt", "not java");

        JkPmd.Result result = JkPmd.of(OFFLINE_RESOLVER).run(baseDir, sources(), reportDir());

        assertEquals(new JkPmd.Result(0, 0, null), result);
    }

    @Test
    void result_exceeds_anyErrorOrTooManyViolations() {
        assertFalse(new JkPmd.Result(0, 0, null).exceeds(0));
        assertTrue(new JkPmd.Result(0, 1, null).exceeds(10));
        assertTrue(new JkPmd.Result(3, 0, null).exceeds(2));
        assertFalse(new JkPmd.Result(3, 0, null).exceeds(3));
    }

    @Test
    void setMinimumPriority_outOfRange_fails() {
        assertThrows(JkException.class, () -> JkPmd.of(OFFLINE_RESOLVER).setMinimumPriority(0));
        assertThrows(JkException.class, () -> JkPmd.of(OFFLINE_RESOLVER).setMinimumPriority(6));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "JEKA_RUN_SLOW_TEST", matches = "true")
    void run_cleanSources_passesAndWritesReports() throws IOException {
        write("src/demo/Clean.java", CLEAN_CLASS);

        JkPmd.Result result = pmd().run(baseDir, sources(), reportDir());

        assertEquals(0, result.violations());
        assertEquals(0, result.errors());
        assertTrue(Files.exists(reportDir().resolve("pmd-report.xml")));
        assertTrue(Files.exists(reportDir().resolve("pmd-report.html")));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "JEKA_RUN_SLOW_TEST", matches = "true")
    void run_builtInRuleset_failsOverMaxViolations() throws IOException {
        write("src/demo/Flawed.java", FLAWED_CLASS);

        JkException exception = assertThrows(JkException.class,
                () -> pmd().setMaxViolations(1).run(baseDir, sources(), reportDir()));
        assertTrue(exception.getMessage().contains("2 violation(s) (max allowed: 1)"), exception.getMessage());

        assertEquals(2, pmd().setMaxViolations(2).run(baseDir, sources(), reportDir()).violations());
        assertEquals(2, pmd().setFailOnViolation(false).run(baseDir, sources(), reportDir()).violations());
        String html = Files.readString(reportDir().resolve("pmd-report.html"));
        assertTrue(html.contains("#controlstatementbraces\">ControlStatementBraces</a>"), html);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "JEKA_RUN_SLOW_TEST", matches = "true")
    void run_minimumPriority_skipsRulesOfLowerPriority() throws IOException {
        write("src/demo/Flawed.java", FLAWED_CLASS);

        assertEquals(1, lenientPmd().setMinimumPriority(3).run(baseDir, sources(), reportDir()).violations());
        assertEquals(0, lenientPmd().setMinimumPriority(2).run(baseDir, sources(), reportDir()).violations());
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "JEKA_RUN_SLOW_TEST", matches = "true")
    void run_rulesetFiles_areAppliedAndTracked() throws IOException {
        write("src/demo/Flawed.java", FLAWED_CLASS);
        write("config/pmd/ruleset.xml", RULESET.formatted(BRACES_RULE));
        assertEquals(1, lenientPmd().run(baseDir, sources(), reportDir()).violations());

        // A change of the ruleset is an input change: PMD runs again
        write("config/pmd/ruleset.xml", RULESET.formatted("category/java/design.xml/GodClass"));
        assertEquals(0, lenientPmd().run(baseDir, sources(), reportDir()).violations());

        // Explicit rulesets replace the conventional one. A file and a ruleset shipped with PMD can be mixed.
        write("other.xml", RULESET.formatted(BRACES_RULE));
        assertEquals(2, lenientPmd().setRulesets("other.xml", "category/java/codestyle.xml/UnnecessaryImport")
                .run(baseDir, sources(), reportDir()).violations());
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "JEKA_RUN_SLOW_TEST", matches = "true")
    void run_unchangedInputs_reusesReportWithoutRunningPmd() throws IOException {
        write("src/demo/Flawed.java", FLAWED_CLASS);
        JkPmd.Result first = lenientPmd().run(baseDir, sources(), reportDir());
        assertEquals(2, first.violations());

        // A report that PMD would not produce: it is evaluated only if PMD doesn't run again
        String fakeReport = "<pmd><file name=\"" + baseDir.resolve("src/demo/Flawed.java") + "\"/></pmd>";
        Files.writeString(first.xmlReport(), fakeReport);
        assertEquals(0, lenientPmd().run(baseDir, sources(), reportDir()).violations());

        // A source change is an input change: PMD runs again
        write("src/demo/Clean.java", CLEAN_CLASS);
        assertEquals(2, lenientPmd().run(baseDir, sources(), reportDir()).violations());

        // So is a version change
        Files.writeString(first.xmlReport(), fakeReport);
        assertEquals(2, lenientPmd().setVersion("7.29.0").run(baseDir, sources(), reportDir()).violations());

        // And a change of the auxiliary classpath
        lenientPmd().run(baseDir, sources(), reportDir());
        Files.writeString(first.xmlReport(), fakeReport);
        write("classes/some.txt", "content");
        assertEquals(2, lenientPmd().setAuxClasspath(List.of(baseDir.resolve("classes")))
                .run(baseDir, sources(), reportDir()).violations());
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "JEKA_RUN_SLOW_TEST", matches = "true")
    void run_auxClasspath_resolvesTypes() throws IOException {
        // MissingOverride needs the type of the interface, which is only in the auxiliary classpath
        write("src/demo/MyTest.java", """
                package demo;
                public class MyTest implements org.junit.jupiter.api.extension.BeforeAllCallback {
                    public void beforeAll(org.junit.jupiter.api.extension.ExtensionContext context) { }
                }
                """);
        String rule = "category/java/bestpractices.xml/MissingOverride";
        assertEquals(0, lenientPmd().setRulesets(rule).run(baseDir, sources(), reportDir()).violations());

        List<Path> junit = JkDependencyResolver.of(JkRepo.ofMavenCentral())
                .resolveFiles("org.junit.jupiter:junit-jupiter-api:6.1.3");
        assertEquals(1, lenientPmd().setRulesets(rule).setAuxClasspath(junit)
                .run(baseDir, sources(), reportDir()).violations());
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "JEKA_RUN_SLOW_TEST", matches = "true")
    void run_unparsableSource_isAProcessingError() throws IOException {
        write("src/demo/Broken.java", "package demo;\npublic class {\n");

        JkException exception = assertThrows(JkException.class,
                () -> pmd().setMaxViolations(100).run(baseDir, sources(), reportDir()));
        assertTrue(exception.getMessage().contains("1 processing error(s)"), exception.getMessage());

        assertEquals(1, lenientPmd().run(baseDir, sources(), reportDir()).errors());
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "JEKA_RUN_SLOW_TEST", matches = "true")
    void run_javaVersion_isPassedToPmd() throws IOException {
        write("src/demo/Point.java", "package demo;\npublic record Point(int x, int y) { }\n");

        assertEquals(0, lenientPmd().setJavaVersion("21").run(baseDir, sources(), reportDir()).errors());
        assertEquals(1, lenientPmd().setJavaVersion("11").run(baseDir, sources(), reportDir()).errors());
        JkException exception = assertThrows(JkException.class,
                () -> lenientPmd().setJavaVersion("99").run(baseDir, sources(), reportDir()));
        assertTrue(exception.getMessage().contains("java-99"), exception.getMessage());
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "JEKA_RUN_SLOW_TEST", matches = "true")
    void run_missingRuleset_failsEvenWhenLenient() throws IOException {
        write("src/demo/Clean.java", CLEAN_CLASS);

        JkException exception = assertThrows(JkException.class,
                () -> lenientPmd().setRulesets("missing.xml").run(baseDir, sources(), reportDir()));
        assertTrue(exception.getMessage().contains("missing.xml"), exception.getMessage());
    }

    private static JkPmd pmd() {
        return JkPmd.of(JkDependencyResolver.of(JkRepo.ofMavenCentral()));
    }

    private static JkPmd lenientPmd() {
        return pmd().setFailOnViolation(false);
    }

    private JkPathTreeSet sources() {
        return JkPathTreeSet.ofRoots(baseDir.resolve("src"));
    }

    private Path reportDir() {
        return baseDir.resolve("jeka-output/pmd");
    }

    private void write(String relativePath, String content) throws IOException {
        Path file = baseDir.resolve(relativePath);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

}
