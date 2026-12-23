package _dev.test;

import com.sun.net.httpserver.HttpServer;
import dev.jeka.core.api.depmanagement.JkRepo;
import dev.jeka.core.api.depmanagement.resolution.JkDependencyResolver;
import dev.jeka.core.api.file.JkPathTreeSet;
import dev.jeka.core.api.system.JkException;
import dev.jeka.plugins.pmd.JkPmd;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Imports rules from a fake SonarQube server, answering as the real one.
 */
class SonarImportTest {

    @TempDir
    Path baseDir;

    private HttpServer server;

    private final List<String> requests = new ArrayList<>();

    private String organization = "";

    private String profileRules = "";

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            String request = exchange.getRequestURI().toString();
            requests.add(request);
            int status = 200;
            String body;
            if (!"Bearer my-token".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                status = 401;
                body = "";
            } else if (request.startsWith("/sonar/api/components/show?component=my%3Aproject")) {
                body = "{\"component\":{" + organization + "\"key\":\"my:project\",\"name\":\"My project\"}}";
            } else if (request.startsWith("/sonar/api/qualityprofiles/search?language=java&project=my%3Aproject")) {
                body = "{\"profiles\":[{\"key\":\"AX\",\"name\":\"Caf\\u00e9 \\\"way\\\"\",\"language\":\"java\"}]}";
            } else if (request.startsWith("/sonar/api/qualityprofiles/backup?language=java"
                    + "&qualityProfile=Caf%C3%A9+%22way%22")) {
                body = "<?xml version='1.0' encoding='UTF-8'?><profile><name>x</name><language>java</language><rules>"
                        + profileRules + "</rules></profile>";
            } else {
                status = 404;
                body = "{\"errors\":[{\"msg\":\"Unknown url\"}]}";
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void import_invalidUrl_fails() {
        for (String url : new String[] {null, "", "my-project", "https://sonar.my.org/dashboard",
                "file:///dashboard?id=a", "https://sonar.my.org/dashboard?id="}) {
            JkException exception = assertThrows(JkException.class,
                    () -> offlinePmd().importSonarRules(url, null, rulesetFile()));
            assertTrue(exception.getMessage().contains("dashboard?id=<project key>"), exception.getMessage());
        }
    }

    @Test
    void import_wrongToken_failsWithHintAndWithoutLeakingIt() {
        JkException exception = assertThrows(JkException.class,
                () -> offlinePmd().importSonarRules(projectUrl(), "wrong-token", rulesetFile()));

        assertTrue(exception.getMessage().contains("status 401"), exception.getMessage());
        assertTrue(exception.getMessage().contains("SONAR_TOKEN"), exception.getMessage());
        assertFalse(exception.getMessage().contains("wrong-token"), exception.getMessage());
    }

    @Test
    void import_rulesetWrittenByHand_isNotOverwritten() throws IOException {
        Files.createDirectories(rulesetFile().getParent());
        Files.writeString(rulesetFile(), "<ruleset/>");

        assertThrows(JkException.class,
                () -> offlinePmd().importSonarRules(projectUrl(), "my-token", rulesetFile()));

        assertEquals("<ruleset/>", Files.readString(rulesetFile()));
        assertTrue(requests.isEmpty());
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "JEKA_RUN_SLOW_TEST", matches = "true")
    void import_sonarJavaRules_areReplacedByClosestPmdRules() throws IOException {
        profileRules = rule("java", "S107", "CRITICAL", "max", "7")
                + rule("java", "S1149", "MINOR")
                + rule("java", "S1181", "MAJOR") + rule("java", "S1696", "BLOCKER")
                + rule("java", "S1135", "INFO");

        pmd().importSonarRules(projectUrl(), "my-token", rulesetFile());

        String ruleset = Files.readString(rulesetFile());
        assertTrue(ruleset.contains("4 of 5 Sonar rules"), ruleset);
        assertTrue(ruleset.contains("Café &quot;way&quot;"), ruleset);
        assertTrue(ruleset.contains("""
                    <rule ref="category/java/design.xml/ExcessiveParameterList">
                        <priority>2</priority>
                        <properties>
                            <property name="minimum" value="8"/>
                """.indent(0).stripTrailing()), ruleset);
        assertTrue(ruleset.contains("bestpractices.xml/ReplaceHashtableWithMap"), ruleset);
        assertTrue(ruleset.contains("bestpractices.xml/ReplaceJavaUtilVector"), ruleset);

        // Two Sonar rules with the same PMD equivalent: highest priority, merged properties
        assertTrue(ruleset.contains("value=\"java.lang.Throwable,java.lang.Error,java.lang.NullPointerException\""),
                ruleset);
        assertTrue(ruleset.contains("AvoidCatchingGenericException\">\n        <priority>1</priority>"), ruleset);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "JEKA_RUN_SLOW_TEST", matches = "true")
    void import_rulesOfSonarPmdPlugin_areImportedWithParameters() throws IOException {
        profileRules = rule("pmd", "ExcessiveParameterList", "MAJOR", "minimum", "4")
                + rule("pmd", "UnusedImports", "MINOR")    // former name, or unknown to PMD 7
                + rule("pmd", "GodClass", "BLOCKER", "violationSuppressRegex", "")
                + rule("pmd", "MyCustomXPathRule", "MAJOR", "xpath", "//A");
        write("src/demo/A.java", "package demo;\nclass A {\n    void a(int a, int b, int c, int d) { }\n}\n");

        pmd().importSonarRules(projectUrl(), "my-token", rulesetFile());

        String ruleset = Files.readString(rulesetFile());
        assertTrue(ruleset.contains("design.xml/GodClass"), ruleset);
        assertFalse(ruleset.contains("violationSuppressRegex"), ruleset);
        assertFalse(ruleset.contains("MyCustomXPathRule"), ruleset);
        assertEquals(1, run().violations());
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "JEKA_RUN_SLOW_TEST", matches = "true")
    void import_sonarQubeCloud_passesTheOrganization() throws IOException {
        organization = "\"organization\":\"my-org\",";
        profileRules = rule("java", "S106", "MAJOR");

        pmd().importSonarRules(projectUrl(), "my-token", rulesetFile());

        assertFalse(requests.get(0).contains("organization"));
        assertTrue(requests.get(1).endsWith("&organization=my-org"));
        assertTrue(requests.get(2).endsWith("&organization=my-org"));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "JEKA_RUN_SLOW_TEST", matches = "true")
    void import_again_overwritesGeneratedFile() throws IOException {
        profileRules = rule("java", "S106", "MAJOR");
        pmd().importSonarRules(projectUrl(), "my-token", rulesetFile());
        profileRules = rule("java", "S1118", "MAJOR");
        pmd().importSonarRules(projectUrl(), "my-token", rulesetFile());

        String ruleset = Files.readString(rulesetFile());
        assertTrue(ruleset.contains("InstantiableUtilityClass"), ruleset);
        assertFalse(ruleset.contains("SystemPrintln"), ruleset);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "JEKA_RUN_SLOW_TEST", matches = "true")
    void import_noEquivalentRule_failsWithoutWriting() {
        profileRules = rule("java", "S1135", "INFO");

        assertThrows(JkException.class, () -> pmd().importSonarRules(projectUrl(), "my-token", rulesetFile()));

        assertFalse(Files.exists(rulesetFile()));
    }

    // Every rule and property named in sonar-to-pmd.properties exists in the default PMD version
    @Test
    @EnabledIfEnvironmentVariable(named = "JEKA_RUN_SLOW_TEST", matches = "true")
    void import_allMappedRules_giveARulesetThatPmdLoads() throws IOException {
        Properties mapping = new Properties();
        try (InputStream inputStream = JkPmd.class.getResourceAsStream("sonar-to-pmd.properties")) {
            mapping.load(inputStream);
        }
        assertTrue(mapping.size() > 150);
        StringBuilder rules = new StringBuilder();
        int pmdRuleCount = 0;
        for (String key : mapping.stringPropertyNames()) {
            rules.append(rule("java", key, "MAJOR", "format", "^[a-z]+$", "max", "3", "Threshold", "3",
                    "threshold", "3", "minimalLength", "5", "maximumMethodThreshold", "3",
                    "maximumFieldThreshold", "3", "MaximumAssertionNumber", "3"));
            for (String target : mapping.getProperty(key).split(",\\s+")) {
                pmdRuleCount++;
                assertTrue(target.matches("\\w+( \\w+=(\\w+(\\+1)?|'[\\w.,]+'))*"), key + "=" + target);
            }
        }
        profileRules = rules.toString();
        write("src/demo/Clean.java", JkPmdTest.CLEAN_CLASS);

        pmd().importSonarRules(projectUrl(), "my-token", rulesetFile());

        String ruleset = Files.readString(rulesetFile());
        assertTrue(ruleset.contains(mapping.size() + " of " + mapping.size() + " Sonar rules"), ruleset);
        for (String target : String.join(", ", mapping.values().stream().map(Object::toString).toList())
                .split(",\\s+")) {
            assertTrue(ruleset.contains("/" + target.split(" ")[0] + "\">"), "Not a rule of PMD: " + target);
        }
        assertTrue(pmdRuleCount > 150);
        assertEquals(0, run().errors());   // fails if PMD rejects a property
    }

    private JkPmd.Result run() {
        return pmd().setFailOnViolation(false).run(baseDir, JkPathTreeSet.ofRoots(baseDir.resolve("src")),
                baseDir.resolve("jeka-output/pmd"));
    }

    private String projectUrl() {
        return "http://localhost:" + server.getAddress().getPort() + "/sonar/dashboard?branch=main&id=my%3Aproject";
    }

    private Path rulesetFile() {
        return baseDir.resolve("config/pmd/ruleset.xml");
    }

    private static JkPmd pmd() {
        return JkPmd.of(JkDependencyResolver.of(JkRepo.ofMavenCentral()));
    }

    private static JkPmd offlinePmd() {
        return JkPmd.of(JkPmdTest.OFFLINE_RESOLVER);
    }

    private static String rule(String repository, String key, String severity, String... params) {
        StringBuilder sb = new StringBuilder("<rule><repositoryKey>" + repository + "</repositoryKey><key>" + key
                + "</key><priority>" + severity + "</priority><parameters>");
        for (int i = 0; i < params.length; i += 2) {
            sb.append("<parameter><key>").append(params[i]).append("</key><value>").append(params[i + 1])
                    .append("</value></parameter>");
        }
        return sb.append("</parameters></rule>").toString();
    }

    private void write(String relativePath, String content) throws IOException {
        Path file = baseDir.resolve(relativePath);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

}
