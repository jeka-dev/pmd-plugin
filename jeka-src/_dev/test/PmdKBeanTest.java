package _dev.test;

import dev.jeka.core.api.system.JkOs;
import dev.jeka.core.api.system.JkLocator;
import dev.jeka.core.api.system.JkProcResult;
import dev.jeka.core.api.system.JkProcess;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/**
 * Runs the 'pmd' KBean with the jeka command line of the JeKa running the tests, on small projects.
 */
@EnabledIfEnvironmentVariable(named = "JEKA_RUN_SLOW_TEST", matches = "true")
class PmdKBeanTest {

    private static Path jekaCmd;

    private static Path pluginClasses;

    @TempDir
    Path baseDir;

    @BeforeAll
    static void beforeAll() {
        assumeFalse(JkOs.isWindows(), "Runs the 'jeka' shell script");
        jekaCmd = JkLocator.getJekaJarPath().getParent().resolve("jeka");
        assertTrue(Files.exists(jekaCmd), "No jeka command found at " + jekaCmd);
        pluginClasses = Paths.get(".jeka-work/jeka-src-classes").toAbsolutePath();
        assertTrue(Files.isDirectory(pluginClasses), "Run from the repo root: no " + pluginClasses);
    }

    @Test
    void projectBuild_violations_failsAndWritesReports() throws IOException {
        write("jeka.properties", "@project=on\n@pmd=on\n");
        write("src/main/java/demo/Flawed.java", JkPmdTest.FLAWED_CLASS);

        JkProcResult result = jeka("project: build");

        String output = output(result);
        assertNotEquals(0, result.getExitCode(), output);
        assertTrue(output.contains("[P3] src/main/java/demo/Flawed.java:9:19:"), output);
        assertTrue(output.contains("rulesets/java/quickstart.xml: 2 violation(s) (max allowed: 0)"), output);
        assertTrue(Files.exists(baseDir.resolve("jeka-output/pmd/pmd-report.xml")));
        assertTrue(Files.exists(baseDir.resolve("jeka-output/pmd/pmd-report.html")));
    }

    @Test
    void projectBuild_conventionalRulesetAndCleanSources_passes() throws IOException {
        write("jeka.properties", "@project=on\n@pmd=on\n");
        write("config/pmd/ruleset.xml", JkPmdTest.RULESET.formatted(JkPmdTest.BRACES_RULE));
        write("src/main/java/demo/Clean.java", JkPmdTest.CLEAN_CLASS);

        JkProcResult result = jeka("project: build");

        String output = output(result);
        assertEquals(0, result.getExitCode(), output);
        assertTrue(output.contains("config/pmd/ruleset.xml: 0 violation(s)"), output);
    }

    @Test
    void check_propertiesFromCommandLine_areApplied() throws IOException {
        write("jeka.properties", "@project=on\n");
        write("src/main/java/demo/Flawed.java", JkPmdTest.FLAWED_CLASS);

        JkProcResult lenient = jeka("pmd: check failOnViolation=false");
        assertEquals(0, lenient.getExitCode(), output(lenient));

        JkProcResult oneRule = jeka("pmd: check maxViolations=1 rulesets=" + JkPmdTest.BRACES_RULE);
        assertEquals(0, oneRule.getExitCode(), output(oneRule));
        assertTrue(output(oneRule).contains("1 violation(s) (max allowed: 1)"), output(oneRule));
    }

    @Test
    void check_projectJavaVersion_isUsed() throws IOException {
        write("jeka.properties", "@project=on\n@project.javaVersion=11\n");
        write("src/main/java/demo/Point.java", "package demo;\npublic record Point(int x) { }\n");

        JkProcResult result = jeka("pmd: check");

        assertTrue(output(result).contains("1 processing error(s)"), output(result));
        JkProcResult java21 = jeka("pmd: check javaVersion=21");
        assertTrue(output(java21).contains("0 violation(s)"), output(java21));
    }

    @Test
    void check_base_checksJekaSrcButNotPrivateDirs() throws IOException {
        write("jeka.properties", "@base=on\n");
        write("jeka-src/demo/Flawed.java", JkPmdTest.FLAWED_CLASS);
        write("jeka-src/_dev/Flawed2.java", JkPmdTest.FLAWED_CLASS
                .replace("package demo;", "package _dev;").replace("Flawed", "Flawed2"));

        JkProcResult result = jeka("pmd: check maxViolations=2");

        String output = output(result);
        assertEquals(0, result.getExitCode(), output);
        assertTrue(output.contains("[P3] jeka-src/demo/Flawed.java:9:19:"), output);
        assertFalse(output.contains("Flawed2"), output);
    }

    @Test
    void importSonarRules_noUrl_failsWithExplanation() throws IOException {
        write("jeka.properties", "@project=on\n");

        JkProcResult result = jeka("pmd: importSonarRules");

        assertNotEquals(0, result.getExitCode());
        assertTrue(output(result).contains("No SonarQube project URL specified"), output(result));
    }

    private JkProcResult jeka(String cmdLine) {
        return JkProcess.of(jekaCmd.toString())
                .setWorkingDir(baseDir)
                .addParams("-cp=" + pluginClasses)
                .addParamsAsCmdLine(cmdLine)
                .addEnv("jeka.distrib.location", jekaCmd.getParent().toString())
                .setDestroyAtJvmShutdown(true)
                .setLogCommand(false)
                .setLogWithJekaDecorator(false)
                .setCollectStdout(true)
                .setCollectStderr(true)
                .setFailOnError(false)
                .exec();
    }

    private static String output(JkProcResult result) {
        return result.getStdoutAsString() + result.getStderrAsString();
    }

    private void write(String relativePath, String content) throws IOException {
        Path file = baseDir.resolve(relativePath);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

}
