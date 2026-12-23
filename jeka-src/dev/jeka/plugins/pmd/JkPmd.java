/*
 * Copyright 2014-2026  the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *       https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 *  limitations under the License.
 */

package dev.jeka.plugins.pmd;

import dev.jeka.core.api.depmanagement.JkDepSuggest;
import dev.jeka.core.api.depmanagement.JkDependencySet;
import dev.jeka.core.api.depmanagement.resolution.JkDependencyResolver;
import dev.jeka.core.api.file.JkPathFile;
import dev.jeka.core.api.file.JkPathMatcher;
import dev.jeka.core.api.file.JkPathTree;
import dev.jeka.core.api.file.JkPathTreeSet;
import dev.jeka.core.api.java.JkJavaProcess;
import dev.jeka.core.api.system.JkException;
import dev.jeka.core.api.system.JkLog;
import dev.jeka.core.api.system.JkProcResult;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Runs <a href="https://pmd.github.io">PMD</a> on Java source files.<p>
 *
 * PMD is downloaded on demand, with its dependencies, and runs in a forked JVM. It writes an XML report,
 * and optionally an HTML one, in the specified report dir. The run is skipped when the sources, the rulesets, the
 * auxiliary classpath and the PMD version are unchanged since the last run: the previous report is evaluated again.
 *
 * <pre><code>
 * JkPmd.of(project.dependencyResolver)
 *     .setRulesets("category/java/errorprone.xml", "config/pmd/test-ruleset.xml")
 *     .setAuxClasspath(project.test.compilation.resolveDependenciesAsFiles())
 *     .setMaxViolations(10)
 *     .run(project.getBaseDir(), project.test.compilation.layout.resolveSources(),
 *          project.getOutputDir().resolve("pmd-test"));
 * </code></pre>
 */
public final class JkPmd {

    /**
     * PMD version used when none is specified.
     */
    public static final String DEFAULT_VERSION = "7.30.0";

    /**
     * Ruleset file used by convention, relative to the base dir, when it exists.
     */
    public static final String CONVENTIONAL_RULESET_FILE = "config/pmd/ruleset.xml";

    /**
     * Ruleset shipped with PMD, used when no ruleset is found.
     */
    public static final String BUILT_IN_RULESET = "rulesets/java/quickstart.xml";

    static final int LOWEST_PRIORITY = 5;

    static final String XML_REPORT_NAME = "pmd-report.xml";

    static final String HTML_REPORT_NAME = "pmd-report.html";

    private static final String PMD_JAVA_MODULE = "net.sourceforge.pmd:pmd-java";

    private static final String PMD_CLI_MODULE = "net.sourceforge.pmd:pmd-cli";

    private static final String MAIN_CLASS = "net.sourceforge.pmd.cli.PmdCli";

    private final JkDependencyResolver dependencyResolver;

    private String version = DEFAULT_VERSION;

    private List<String> rulesets = List.of();

    private int minimumPriority = LOWEST_PRIORITY;

    private boolean failOnViolation = true;

    private int maxViolations = 0;

    private String javaVersion;

    private List<Path> auxClasspath = List.of();

    private boolean htmlReport = true;

    private JkPmd(JkDependencyResolver dependencyResolver) {
        this.dependencyResolver = dependencyResolver;
    }

    /**
     * Creates a {@link JkPmd} downloading PMD with the specified resolver.
     */
    public static JkPmd of(JkDependencyResolver dependencyResolver) {
        return new JkPmd(dependencyResolver);
    }

    /**
     * Sets the PMD version, 7 or above, resolved against 'net.sourceforge.pmd:pmd-java'.
     * A blank value means {@link #DEFAULT_VERSION}.
     */
    public JkPmd setVersion(@JkDepSuggest(versionOnly = true, hint = PMD_JAVA_MODULE + ":") String version) {
        this.version = isBlank(version) ? DEFAULT_VERSION : version.trim();
        return this;
    }

    /**
     * Sets the PMD rulesets: file paths, relative to the base dir passed to {@link #run}, or rulesets shipped with PMD,
     * such as 'category/java/errorprone.xml'. Blank values are ignored.
     * No value means {@value #CONVENTIONAL_RULESET_FILE} when it exists, {@value #BUILT_IN_RULESET} otherwise.
     */
    public JkPmd setRulesets(String... rulesets) {
        this.rulesets = Arrays.stream(rulesets).filter(ruleset -> !isBlank(ruleset)).map(String::trim).toList();
        return this;
    }

    /**
     * Sets the lowest priority of the rules to apply, from 1 (only the most important rules) to 5 (all rules, the
     * default).
     */
    public JkPmd setMinimumPriority(int minimumPriority) {
        if (minimumPriority < 1 || minimumPriority > LOWEST_PRIORITY) {
            throw new JkException("PMD minimum priority must be between 1 and 5, was %s.", minimumPriority);
        }
        this.minimumPriority = minimumPriority;
        return this;
    }

    /**
     * If <code>true</code> (the default), {@link #run} throws a {@link JkException} when PMD reports more violations
     * than {@link #setMaxViolations(int)} allows, or can't analyze a file. Otherwise, these are only logged.
     */
    public JkPmd setFailOnViolation(boolean failOnViolation) {
        this.failOnViolation = failOnViolation;
        return this;
    }

    /**
     * Sets the number of violations tolerated before failing. Default is 0.
     */
    public JkPmd setMaxViolations(int maxViolations) {
        this.maxViolations = maxViolations;
        return this;
    }

    /**
     * Sets the Java version of the sources, such as '21', or '26-preview' to accept preview features.
     * A blank value means the latest version known by PMD.
     */
    public JkPmd setJavaVersion(String javaVersion) {
        this.javaVersion = isBlank(javaVersion) ? null : javaVersion.trim();
        return this;
    }

    /**
     * Sets the class dirs and jars that the sources depend on. PMD resolves types with them: without them, some rules
     * miss violations or report false ones. Missing files are ignored.
     */
    public JkPmd setAuxClasspath(List<Path> auxClasspath) {
        this.auxClasspath = List.copyOf(auxClasspath);
        return this;
    }

    /**
     * If <code>true</code> (the default), an HTML report is written next to the XML one.
     */
    public JkPmd setHtmlReport(boolean htmlReport) {
        this.htmlReport = htmlReport;
        return this;
    }

    /**
     * Checks the Java files of the specified sources, and writes the reports in the specified dir.
     *
     * @param baseDir   Dir to resolve relative ruleset paths against, and to display file paths from.
     *                  The up-to-date checksum is stored in its '.jeka-work' dir.
     * @param sources   The sources to check: only their '.java' files are checked.
     * @param reportDir The dir where 'pmd-report.xml' and 'pmd-report.html' are written.
     * @return The numbers of violations and of processing errors found.
     * @throws JkException if PMD can't run, or if {@link #setFailOnViolation(boolean)} is <code>true</code> and there
     *                     are too many violations or a file that PMD can't analyze.
     */
    public Result run(Path baseDir, JkPathTreeSet sources, Path reportDir) {
        baseDir = baseDir.toAbsolutePath().normalize();
        reportDir = baseDir.resolve(reportDir).normalize();
        JkPathTreeSet javaSources = sources.andMatcher(JkPathMatcher.of("*.java", "**/*.java"));
        List<Path> files = javaSources.getFiles();
        if (files.isEmpty()) {
            JkLog.info("No Java source file to check with PMD.");
            return new Result(0, 0, null);
        }
        Path xmlReport = reportDir.resolve(XML_REPORT_NAME);
        List<String> effectiveRulesets = effectiveRulesets(baseDir);
        String rulesetLabel = String.join(", ", effectiveRulesets);
        List<Path> existingAuxClasspath = auxClasspath.stream()
                .map(path -> path.toAbsolutePath().normalize()).filter(Files::exists).distinct().toList();

        // Work files are named after the report dir: checks of other sources in the same base dir don't share them
        Path workFilePrefix = baseDir.resolve(".jeka-work/pmd")
                .resolve(Integer.toHexString(reportDir.toString().hashCode()));
        JkPathFile stamp = JkPathFile.of(workFilePrefix + ".checksum");
        String checksum = checksum(baseDir, javaSources, effectiveRulesets, existingAuxClasspath);
        boolean upToDate = stamp.exists() && checksum.equals(stamp.readAsString()) && Files.exists(xmlReport);
        if (upToDate) {
            JkLog.verbose("Sources, rulesets, classpath and version unchanged: reuse PMD report %s.", xmlReport);
        } else {
            stamp.deleteIfExists();   // no stamp left if the run fails
            JkLog.info("Run PMD %s with %s on %s file(s).", version, rulesetLabel, files.size());
            launch(baseDir, workFilePrefix, files, effectiveRulesets, existingAuxClasspath, xmlReport);
            createParentDirs(stamp.get());
            stamp.write(checksum);
        }
        Report report = Report.parse(xmlReport);
        if (htmlReport) {
            Path htmlFile = reportDir.resolve(HTML_REPORT_NAME);
            if (!upToDate || !Files.exists(htmlFile)) {
                write(htmlFile, report.toHtml(baseDir, version, rulesetLabel));
            }
        }
        return evaluate(report, baseDir, xmlReport, rulesetLabel);
    }

    /**
     * Writes a PMD ruleset from the Java quality profile of a SonarQube project, on a server or on SonarQube Cloud.<p>
     *
     * The rules of the PMD plugin of SonarQube are imported with their parameters. Those of the SonarQube Java analyzer
     * are replaced by the closest PMD rules, when there are some: the ruleset is an approximation of the profile.
     *
     * @param projectUrl  URL of the project, as 'https://sonar.my.org/dashboard?id=my-project'.
     * @param token       SonarQube token. <code>null</code> or blank for a public project.
     * @param rulesetFile The file to write. An existing file is overwritten only if this method generated it.
     * @throws JkException if the profile can't be read, has no rule to import, or if the file was not generated.
     */
    public void importSonarRules(String projectUrl, String token, Path rulesetFile) {
        if (isBlank(projectUrl)) {
            throw new JkException("No SonarQube project URL specified. Expected: "
                    + "https://<server>/dashboard?id=<project key>");
        }
        if (Files.exists(rulesetFile)
                && !JkPathFile.of(rulesetFile).readAsString().contains(SonarRuleset.GENERATED_MARKER)) {
            throw new JkException("%s was not generated by an import from SonarQube: move or delete it first.",
                    rulesetFile);
        }
        SonarClient.Profile profile = SonarClient.of(projectUrl, token).javaProfile();
        SonarRuleset ruleset = SonarRuleset.of(profile.xml(), SonarRuleset.catalog(pmdClasspath()));
        if (ruleset.ruleCount() == 0) {
            throw new JkException("No rule of the SonarQube profile '%s' has a PMD equivalent.", profile.name());
        }
        write(rulesetFile, ruleset.toXml(profile.name(), projectUrl.trim()));
        JkLog.info("SonarQube profile '%s': %s of %s rules imported, as %s PMD rules, in %s.", profile.name(),
                ruleset.importedCount(), ruleset.importedCount() + ruleset.notImported().size(), ruleset.ruleCount(),
                rulesetFile);
        if (!ruleset.notImported().isEmpty()) {
            JkLog.info("%s rules have no PMD equivalent%s", ruleset.notImported().size(),
                    JkLog.isVerbose() ? ": " + String.join(", ", ruleset.notImported()) : " (use -v to list them).");
        }
    }

    private List<Path> pmdClasspath() {
        return dependencyResolver.resolveFiles(JkDependencySet.of()
                .and(PMD_CLI_MODULE + ":" + version)
                .and(PMD_JAVA_MODULE + ":" + version));
    }

    private Result evaluate(Report report, Path baseDir, Path xmlReport, String rulesetLabel) {
        report.violations().forEach(violation -> JkLog.info(violation.toLine(baseDir)));
        report.errors().forEach(error -> JkLog.warn(error.toLine(baseDir)));
        Result result = new Result(report.violations().size(), report.errors().size(), xmlReport);
        String summary = String.format("PMD %s with %s: %s violation(s) (max allowed: %s)%s. Report: %s",
                version, rulesetLabel, result.violations(), maxViolations,
                result.errors() == 0 ? "" : ", " + result.errors() + " processing error(s)",
                displayPath(baseDir, xmlReport));
        if (!result.exceeds(maxViolations)) {
            JkLog.info(summary);
        } else if (failOnViolation) {
            throw new JkException("%s", summary);
        } else {
            JkLog.warn(summary);
        }
        return result;
    }

    private void launch(Path baseDir, Path workFilePrefix, List<Path> files, List<String> effectiveRulesets,
                        List<Path> existingAuxClasspath, Path xmlReport) {
        List<Path> classpath = pmdClasspath();

        // Passed in files, so the command line stays short on large projects
        Path fileList = Path.of(workFilePrefix + "-files.txt");
        write(fileList, lines(files));
        String rulesetArg = effectiveRulesets.stream()
                .map(ruleset -> isFile(baseDir, ruleset) ? baseDir.resolve(ruleset).normalize().toString() : ruleset)
                .collect(Collectors.joining(","));

        // Violations and processing errors are read from the report: the exit code tells only if PMD could run
        JkJavaProcess process = JkJavaProcess.ofJava(MAIN_CLASS)
                .setClasspath(classpath)
                .setWorkingDir(baseDir)
                .addParams("check", "--no-progress", "--no-cache", "--no-fail-on-violation", "--no-fail-on-error")
                .addParams("--file-list", fileList.toString())
                .addParams("--rulesets", rulesetArg)
                .addParams("--minimum-priority", Integer.toString(minimumPriority))
                .addParams("--format", "xml", "--report-file", xmlReport.toString())
                .setFailOnError(false)
                .setCollectStdout(true)
                .setCollectStderr(true)
                .setLogWithJekaDecorator(JkLog.isVerbose())
                .setLogCommand(JkLog.isVerbose());
        if (javaVersion != null) {
            process.addParams("--use-version", "java-" + javaVersion);
        }
        if (!existingAuxClasspath.isEmpty()) {
            Path auxClasspathFile = Path.of(workFilePrefix + "-classpath.txt");
            write(auxClasspathFile, lines(existingAuxClasspath));
            process.addParams("--aux-classpath", auxClasspathFile.toUri().toString());
        }
        createParentDirs(xmlReport);
        try {
            Files.deleteIfExists(xmlReport);   // a report left by a previous run is not a result of this one
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        JkProcResult procResult = process.exec();
        if (procResult.getExitCode() != 0 || !Files.exists(xmlReport)) {
            throw new JkException("PMD failed with exit code %s:%n%s%s",
                    procResult.getExitCode(), procResult.getStdoutAsString(), procResult.getStderrAsString());
        }
    }

    private List<String> effectiveRulesets(Path baseDir) {
        if (!rulesets.isEmpty()) {
            return rulesets;
        }
        return List.of(isFile(baseDir, CONVENTIONAL_RULESET_FILE) ? CONVENTIONAL_RULESET_FILE : BUILT_IN_RULESET);
    }

    // A ruleset that is not a file is resolved by PMD as a resource or a URL
    private static boolean isFile(Path baseDir, String ruleset) {
        return !ruleset.contains("://") && Files.isRegularFile(baseDir.resolve(ruleset));
    }

    private String checksum(Path baseDir, JkPathTreeSet javaSources, List<String> effectiveRulesets,
                            List<Path> existingAuxClasspath) {
        StringBuilder result = new StringBuilder();
        result.append(javaSources.checksum("SHA-256")).append('|').append(version).append('|')
                .append(minimumPriority).append('|').append(javaVersion);
        Set<Path> rulesetDirs = new LinkedHashSet<>();
        for (String ruleset : effectiveRulesets) {
            result.append('|').append(ruleset);
            if (isFile(baseDir, ruleset)) {
                Path file = baseDir.resolve(ruleset).normalize();
                result.append('=').append(JkPathFile.of(file).checksum("SHA-256"));

                // A ruleset in its own dir, as 'config/pmd', may refer to its siblings.
                // The base dir holds the outputs: not an input.
                if (!file.getParent().equals(baseDir)) {
                    rulesetDirs.add(file.getParent());
                }
            }
        }
        rulesetDirs.forEach(dir -> result.append('|').append(JkPathTree.of(dir).checksum("SHA-256")));
        for (Path path : existingAuxClasspath) {
            result.append('|').append(path).append('=');
            if (Files.isDirectory(path)) {
                result.append(JkPathTree.of(path).checksum("SHA-256"));
            } else {
                try {
                    result.append(Files.size(path)).append('-').append(Files.getLastModifiedTime(path).toMillis());
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        }
        return result.toString();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String lines(List<Path> paths) {
        return paths.stream().map(path -> path.toAbsolutePath() + "\n").collect(Collectors.joining());
    }

    private static String displayPath(Path baseDir, Path file) {
        Path absolute = file.toAbsolutePath().normalize();
        return absolute.startsWith(baseDir) ? baseDir.relativize(absolute).toString() : absolute.toString();
    }

    private static void write(Path file, String content) {
        createParentDirs(file);
        try {
            Files.writeString(file, content);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void createParentDirs(Path file) {
        try {
            Files.createDirectories(file.getParent());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Outcome of a PMD run.
     *
     * @param violations Number of rule violations.
     * @param errors     Number of processing errors: files that PMD can't parse, rules that crash or are misconfigured.
     *                   The violations are then incomplete.
     * @param xmlReport  The XML report, or <code>null</code> when there was no file to check.
     */
    public record Result(int violations, int errors, Path xmlReport) {

        /**
         * Returns <code>true</code> if there is a processing error, or more violations than the specified maximum.
         */
        public boolean exceeds(int maxViolations) {
            return errors > 0 || violations > maxViolations;
        }
    }

    // A violation read from the PMD XML report
    private record Violation(Path file, String line, String column, String priority, String message, String rule,
                             String ruleset, String url) {

        // [P3] src/Foo.java:4:19: message [RuleName]
        String toLine(Path baseDir) {
            return "[P" + priority + "] " + displayPath(baseDir, file) + ":" + line + ":" + column + ": " + message
                    + " [" + rule + "]";
        }
    }

    // A file that PMD can't analyze, or a misconfigured rule
    private record ProcessingError(String subject, boolean onFile, String message) {

        String toLine(Path baseDir) {
            return "[ERROR] " + label(baseDir) + ": " + message;
        }

        String label(Path baseDir) {
            return onFile ? displayPath(baseDir, Path.of(subject)) : "rule " + subject;
        }
    }

    // The content of the PMD XML report
    private record Report(List<Violation> violations, List<ProcessingError> errors) {

        static Report parse(Path xmlReport) {
            Document document;
            try {
                DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
                factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
                factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
                document = factory.newDocumentBuilder().parse(xmlReport.toFile());
            } catch (Exception e) {
                throw new JkException("Can't read the PMD report %s: %s", xmlReport, e.getMessage());
            }
            List<Violation> violations = new ArrayList<>();
            for (Element file : elements(document.getDocumentElement(), "file")) {
                for (Element violation : elements(file, "violation")) {
                    violations.add(new Violation(Path.of(file.getAttribute("name")),
                            violation.getAttribute("beginline"), violation.getAttribute("begincolumn"),
                            violation.getAttribute("priority"), oneLine(violation.getTextContent()),
                            violation.getAttribute("rule"), violation.getAttribute("ruleset"),
                            violation.getAttribute("externalInfoUrl")));
                }
            }
            List<ProcessingError> errors = new ArrayList<>();
            for (Element error : elements(document.getDocumentElement(), "error")) {
                errors.add(new ProcessingError(error.getAttribute("filename"), true,
                        oneLine(error.getAttribute("msg"))));
            }
            for (Element error : elements(document.getDocumentElement(), "configerror")) {
                errors.add(new ProcessingError(error.getAttribute("rule"), false,
                        oneLine(error.getAttribute("msg"))));
            }
            return new Report(violations, errors);
        }

        String toHtml(Path baseDir, String version, String rulesets) {
            Map<String, List<Violation>> byFile = new TreeMap<>();
            violations.forEach(v -> byFile.computeIfAbsent(displayPath(baseDir, v.file), k -> new ArrayList<>()).add(v));
            StringBuilder sb = new StringBuilder();
            sb.append("<!DOCTYPE html>\n<html><head><meta charset=\"UTF-8\"><title>PMD report</title>\n")
                    .append("<style>body{font-family:sans-serif}table{border-collapse:collapse}")
                    .append("td,th{border:1px solid #ccc;padding:2px 6px;text-align:left}")
                    .append(".p1,.p2{color:#b00}.p3{color:#a60}</style></head><body>\n")
                    .append("<h1>PMD report</h1>\n<p>PMD ").append(escape(version))
                    .append(", rulesets ").append(escape(rulesets)).append(": ")
                    .append(violations.size()).append(" violation(s) in ").append(byFile.size()).append(" file(s), ")
                    .append(errors.size()).append(" processing error(s).</p>\n");
            if (!errors.isEmpty()) {
                sb.append("<h2>Processing errors</h2>\n<ul>\n");
                errors.forEach(e -> sb.append("<li>").append(escape(e.label(baseDir))).append(": ")
                        .append(escape(e.message)).append("</li>\n"));
                sb.append("</ul>\n");
            }
            byFile.forEach((file, fileViolations) -> {
                sb.append("<h2>").append(escape(file)).append("</h2>\n<table><tr><th>Priority</th><th>Line</th>")
                        .append("<th>Column</th><th>Message</th><th>Rule</th><th>Category</th></tr>\n");
                fileViolations.forEach(v -> sb.append("<tr class=\"p").append(escape(v.priority)).append("\"><td>")
                        .append(escape(v.priority)).append("</td><td>").append(escape(v.line)).append("</td><td>")
                        .append(escape(v.column)).append("</td><td>").append(escape(v.message)).append("</td><td>")
                        .append(ruleLink(v)).append("</td><td>").append(escape(v.ruleset)).append("</td></tr>\n"));
                sb.append("</table>\n");
            });
            return sb.append("</body></html>\n").toString();
        }

        // The URL comes from the ruleset: only a web link is followed
        private static String ruleLink(Violation violation) {
            String rule = escape(violation.rule);
            return violation.url.startsWith("https://") || violation.url.startsWith("http://")
                    ? "<a href=\"" + escape(violation.url) + "\">" + rule + "</a>" : rule;
        }

        private static List<Element> elements(Element parent, String name) {
            List<Element> result = new ArrayList<>();
            NodeList nodes = parent.getElementsByTagName(name);
            for (int i = 0; i < nodes.getLength(); i++) {
                result.add((Element) nodes.item(i));
            }
            return result;
        }

        private static String oneLine(String text) {
            return text.trim().replaceAll("\\s+", " ");
        }

        private static String escape(String text) {
            return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                    .replace("\"", "&quot;").replace("'", "&#39;");
        }
    }

}
