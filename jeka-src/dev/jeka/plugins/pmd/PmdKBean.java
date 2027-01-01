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
import dev.jeka.core.api.file.JkPathTreeSet;
import dev.jeka.core.api.project.JkProject;
import dev.jeka.core.api.system.JkLocator;
import dev.jeka.core.api.system.JkLog;
import dev.jeka.core.tool.JkDoc;
import dev.jeka.core.tool.JkDocUrl;
import dev.jeka.core.tool.JkPostInit;
import dev.jeka.core.tool.KBean;
import dev.jeka.core.tool.builtins.jekasrc.JekasrcKBean;
import dev.jeka.core.tool.builtins.project.ProjectKBean;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

@JkDoc("""
        Finds common programming flaws in Java sources with PMD.

        Checks the main Java sources of the 'project' KBean, or the code of 'jeka-src' (KBean 'jekasrc') when there is no project.
        For a project, the check is added to its quality checks, run by 'project: build' and 'project: checkQuality'.
        PMD is downloaded on first use. Reports are written in 'jeka-output/pmd'.""")
@JkDocUrl("https://github.com/jeka-dev/pmd-plugin")
public class PmdKBean extends KBean {

    @JkDoc("Version of PMD to run (7 or above), resolved against 'net.sourceforge.pmd:pmd-java'.")
    @JkDepSuggest(versionOnly = true, hint = "net.sourceforge.pmd:pmd-java:")
    public String pmdVersion = JkPmd.DEFAULT_VERSION;

    @JkDoc("Comma-separated PMD rulesets: file paths relative to the base dir, or rulesets shipped with PMD, " +
            "such as 'category/java/errorprone.xml'. " +
            "If empty: 'config/pmd/ruleset.xml' when it exists, 'rulesets/java/quickstart.xml' otherwise.")
    public String rulesets;

    @JkDoc("Lowest priority of the rules to apply, from 1 (only the most important rules) to 5 (all rules).")
    public int minimumPriority = JkPmd.LOWEST_PRIORITY;

    @JkDoc("If true, the check fails when PMD reports more violations than 'maxViolations', or can't analyze a file. " +
            "If false, violations are only logged.")
    public boolean failOnViolation = true;

    @JkDoc("Number of violations tolerated before failing.")
    public int maxViolations = 0;

    @JkDoc("Java version of the sources, such as '21', or '26-preview' to accept preview features. " +
            "If empty: the JVM target version of the project when it is set, the latest version known by PMD otherwise.")
    public String javaVersion;

    @JkDoc("If true, an HTML report is written next to the XML one.")
    public boolean htmlReport = true;

    @JkDoc("URL of the SonarQube project to import the rules from with 'importSonarRules', " +
            "such as 'https://sonar.my.org/dashboard?id=my-project'.")
    public String sonarUrl;

    @JkDoc("Checks the main Java sources of the project, or the code of jeka-src when there is no project.")
    public void check() {
        if (getRunbase().getBuildableKBeanClass() == ProjectKBean.class) {
            check(load(ProjectKBean.class).project);
        } else {
            JekasrcKBean jekasrcKBean = load(JekasrcKBean.class);
            List<Path> classpath = new ArrayList<>(jekasrcKBean.getAppClasspath());
            classpath.add(JkLocator.getJekaJarPath());   // the code of a base may use the JeKa API
            pmd().setAuxClasspath(classpath).run(getBaseDir(), JkPathTreeSet.of(jekasrcKBean.getAppSources()),
                    getBaseDir().resolve(JkLocator.OUTPUT_PATH).resolve("pmd"));
        }
    }

    @JkDoc("Generates 'config/pmd/ruleset.xml' from the Java quality profile of the SonarQube project at 'sonarUrl'. " +
            "Sonar rules are replaced by the closest PMD rules; those without equivalent are not imported. " +
            "For a private project, set the token in the property 'sonar.token' or the environment variable SONAR_TOKEN.")
    public void importSonarRules() {
        String token = getRunbase().getProperties().get("sonar.token");
        if (token == null || token.isBlank()) {
            token = System.getenv("SONAR_TOKEN");
        }
        pmd().importSonarRules(sonarUrl, token, getBaseDir().resolve(JkPmd.CONVENTIONAL_RULESET_FILE));
        if (rulesets != null && !rulesets.isBlank()) {
            JkLog.warn("'rulesets' is set to '%s': add '%s' to it to apply the imported rules.",
                    rulesets, JkPmd.CONVENTIONAL_RULESET_FILE);
        }
    }

    @JkDoc("Adds the PMD check to the quality checks of the project.")
    @JkPostInit
    private void postInit(ProjectKBean projectKBean) {
        JkProject project = projectKBean.project;
        project.qualityCheck.add("pmd", () -> check(project));
    }

    private void check(JkProject project) {
        List<Path> classpath = new ArrayList<>();
        classpath.add(project.compilation.layout.resolveClassDir());   // holds the types of the generated sources
        classpath.addAll(project.compilation.resolveDependenciesAsFiles());
        JkPmd pmd = pmd().setAuxClasspath(classpath);
        if ((javaVersion == null || javaVersion.isBlank()) && project.getJvmTargetVersion() != null) {
            pmd.setJavaVersion(project.getJvmTargetVersion().toString());
        }
        pmd.run(project.getBaseDir(), project.compilation.layout.resolveSources(),
                project.getOutputDir().resolve("pmd"));
    }

    private JkPmd pmd() {
        return JkPmd.of(getRunbase().getDependencyResolver())
                .setVersion(pmdVersion)
                .setRulesets(rulesets == null ? new String[0] : rulesets.split(","))
                .setMinimumPriority(minimumPriority)
                .setFailOnViolation(failOnViolation)
                .setMaxViolations(maxViolations)
                .setJavaVersion(javaVersion)
                .setHtmlReport(htmlReport);
    }

}
