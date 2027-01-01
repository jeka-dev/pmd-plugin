<img src="https://raw.githubusercontent.com/jeka-dev/jeka/master/docs/images/plugins/pmd.png" alt="PMD + JeKa" width="360">

# PMD Plugin for JeKa

[![Build](https://img.shields.io/github/actions/workflow/status/jeka-dev/pmd-plugin/main.yml?branch=master)](https://github.com/jeka-dev/pmd-plugin/actions/workflows/main.yml)
[![Maven Central](https://img.shields.io/badge/dynamic/xml?url=https%3A%2F%2Frepo1.maven.org%2Fmaven2%2Fdev%2Fjeka%2Fpmd-plugin%2Fmaven-metadata.xml&query=%2F%2Frelease&label=maven-central&color=orange)](https://central.sonatype.com/artifact/dev.jeka/pmd-plugin)
[![JeKa](https://img.shields.io/badge/JeKa-0.12.0-blue)](https://jeka.dev)
[![License](https://img.shields.io/github/license/jeka-dev/pmd-plugin)](LICENSE)

Run [PMD](https://pmd.github.io) on JeKa projects.

The `pmd` KBean finds common programming flaws in the main Java sources of a `project` (or the code of `jeka-src`, without project), prints the
violations, writes XML and HTML reports, and fails the build when there are too many violations. It can also import its
rules from a SonarQube project.

*This plugin requires JeKa 0.12.0 or greater. Tested with JeKa 0.12.1.*

## Initialization

**Optional.** Its own methods work without it. Initialize the plugin to run it as part of the project build. Either:

- add `@pmd=on` to *jeka.properties*, to [initialize it](https://jeka-dev.github.io/jeka/concepts/kbean-lifecycle/#which-kbeans-are-initialized) on every run of `jeka`;
- or name it on the command line, to initialize it for that run only: `jeka project: build pmd:`.

| Command | Without initialization | With initialization |
|---|---|---|
| `jeka pmd: check` | Runs PMD. | Same. |
| `jeka project: checkQuality` | Doesn't run PMD. | Runs PMD. |
| `jeka project: build` | Doesn't run PMD. | Runs PMD, after the tests and the packaging. |
| `jeka pmd: importSonarRules` | Imports the rules. | Same. |

## Configuration

Add the plugin and initialize it in the *jeka.properties* file of your project:

```properties
jeka.classpath=dev.jeka:pmd-plugin:0.12.0-0
@pmd=on
```

`@pmd=on` is optional: see [Initialization](#initialization).

Then:

- `jeka project: build` cleans, compiles, tests, packs, then runs the quality checks, now including PMD;
- `jeka project: checkQuality` runs the quality checks only;
- `jeka pmd: check` runs PMD only. It needs no `@pmd=on`.

PMD is downloaded from Maven Central (or from your `jeka.repos.download` repositories) on first use, then cached.

Example of output, with the default ruleset:

```text
Run PMD 7.30.0 with rulesets/java/quickstart.xml on 1 file(s).
[P3] jeka-src/app/Hello.java:9:30: This statement should have braces [ControlStatementBraces]
ERROR: PMD 7.30.0 with rulesets/java/quickstart.xml: 1 violation(s) (max allowed: 0). Report: jeka-output/pmd/pmd-report.xml
```

`P3` is the priority of the rule, from 1 (the most important) to 5.

### Rulesets

PMD applies, in this order:

1. the rulesets of `@pmd.rulesets`, separated by commas: file paths relative to the base dir, or
   [rulesets shipped with PMD](https://docs.pmd-code.org/latest/pmd_rules_java.html);
2. `config/pmd/ruleset.xml`, if it exists;
3. `rulesets/java/quickstart.xml`, the starter ruleset shipped with PMD.

```properties
@pmd.rulesets=category/java/errorprone.xml, config/pmd/team-rules.xml
```

To suppress a violation in the code, use `// NOPMD` or `@SuppressWarnings("PMD.<RuleName>")`, as
[documented by PMD](https://docs.pmd-code.org/latest/pmd_userdocs_suppressing_warnings.html).

### Import the rules of a SonarQube project

`pmd: importSonarRules` writes `config/pmd/ruleset.xml` from the Java quality profile of a project, on a SonarQube server
or on SonarQube Cloud. Pass the URL of the project, as shown in your browser:

```shell
jeka pmd: importSonarRules sonarUrl="https://sonar.my.org/dashboard?id=my-project"
```

```text
SonarQube profile 'Sonar way comprehensive': 142 of 671 rules imported, as 151 PMD rules, in config/pmd/ruleset.xml.
529 rules have no PMD equivalent (use -v to list them).
```

Commit the file: `pmd: check` then applies it, without access to SonarQube. Run the command again to update it.

**The imported ruleset approximates the profile, it doesn't replace a SonarQube analysis:**

- The rules of the SonarQube Java analyzer (`java:S107`...) are not PMD rules. Each one is replaced by the closest PMD
  rules, listed in [sonar-to-pmd.properties](jeka-src/dev/jeka/plugins/pmd/sonar-to-pmd.properties), which may report
  slightly different violations. Many have no equivalent, and are not imported.
- The rules of the [PMD plugin of SonarQube](https://github.com/jborgers/sonar-pmd), if your server has it, are imported
  as they are, with their parameters. Custom XPath rules are not imported.
- Parameters such as the maximum number of method parameters, the complexity thresholds and the naming patterns are kept.
- The severity gives the PMD priority: blocker 1, critical 2, major 3, minor 4, info 5.

For a private project, set a SonarQube token in the `SONAR_TOKEN` environment variable, or in the `sonar.token` property,
as for the `sonarqube` plugin. Don't commit it: put the property in `~/.jeka/global.properties`.

A `config/pmd/ruleset.xml` written by hand is never overwritten: the command fails. To edit a generated file and protect
it from the next import, remove its first comment.

### Failing the build

By default, the check fails on any violation.

```properties
# Tolerate up to 20 violations
@pmd.maxViolations=20

# Ignore the rules of priority 4 and 5
@pmd.minimumPriority=3

# Print violations, but never fail
@pmd.failOnViolation=false
```

A file that PMD can't analyze also fails the check, unless `failOnViolation` is `false`: its violations are unknown.
An invalid ruleset always fails.

## Properties

| Property | Default | Description |
|---|---|---|
| `@pmd.pmdVersion` | `7.30.0` | PMD version, 7 or above, resolved against `net.sourceforge.pmd:pmd-java`. |
| `@pmd.rulesets` | see above | Comma-separated ruleset files or rulesets shipped with PMD. |
| `@pmd.minimumPriority` | `5` | Lowest priority of the rules to apply, from 1 (only the most important rules) to 5 (all rules). |
| `@pmd.failOnViolation` | `true` | If `false`, violations are only printed. |
| `@pmd.maxViolations` | `0` | Number of violations tolerated before failing. |
| `@pmd.javaVersion` | see description | Java version of the sources, as `21`, or `26-preview` for preview features. By default, `@project.javaVersion` when it is set, the latest version known by PMD otherwise. |
| `@pmd.htmlReport` | `true` | Also writes an HTML report. |
| `@pmd.sonarUrl` | | URL of the SonarQube project read by `importSonarRules`. |

With version `0.12.0-0` or older, `pmdVersion` is named `version`.

Properties can also be passed on the command line: `jeka pmd: check failOnViolation=false`.

Run `jeka pmd: --doc` for the KBean documentation.

## Commands

| Command | Description |
|---|---|
| `pmd: check` | Checks the main Java sources of the project, or the code of `jeka-src` when there is no project. |
| `pmd: importSonarRules` | Writes `config/pmd/ruleset.xml` from the Java quality profile of the SonarQube project at `sonarUrl`. |

## What Is Checked

- **project** (`@project=on`, or a `src` dir): the main Java sources (`src/main/java` by default). Generated sources and
  test sources are not checked. The check is added to the project quality checks, run by `project: build` and
  `project: checkQuality`.
- **base** (`@jekasrc=on`): the Java files of `jeka-src`, except those in dirs starting with `_` (as `_dev`), which are
  not part of the application. A base has no quality-check phase: run `jeka pmd: check`.

PMD resolves types with the compile dependencies and the compiled classes. `pmd: check` doesn't compile a project: if it
has generated sources, compile it first, or run `project: build`, for the most accurate results.

## Reports

Reports are written in `jeka-output/pmd`: `pmd-report.xml` (the PMD XML format, read by CI tools and SonarQube) and
`pmd-report.html`, where each violation links to the documentation of its rule.

## Up-to-Date Check

PMD doesn't run again when the checked sources, the rulesets (and the other files of their directory, unless it is the
base dir), the dependencies, the compiled classes and the PMD version are unchanged since the last run: the previous
report is evaluated again, with the current `failOnViolation` and `maxViolations`. The checksum is stored in
`.jeka-work/pmd`.

## How It Runs

PMD runs in a separate JVM, with the Java running JeKa, so that its libraries can't conflict with those of your build.

## Programmatic Usage

`JkPmd` runs PMD on any sources. For example, to also check the test sources, without failing the build:

```java
import dev.jeka.core.api.project.JkProject;
import dev.jeka.core.tool.JkPostInit;
import dev.jeka.core.tool.KBean;
import dev.jeka.core.tool.builtins.project.ProjectKBean;
import dev.jeka.plugins.pmd.JkPmd;

class Build extends KBean {

    @JkPostInit
    private void postInit(ProjectKBean projectKBean) {
        JkProject project = projectKBean.project;
        project.qualityCheck.add("pmd-test", () -> JkPmd.of(project.dependencyResolver)
                .setRulesets("category/java/bestpractices.xml")
                .setAuxClasspath(project.test.compilation.resolveDependenciesAsFiles())
                .setFailOnViolation(false)
                .run(project.getBaseDir(), project.test.compilation.layout.resolveSources(),
                        project.getOutputDir().resolve("pmd-test")));
    }
}
```

`JkPmd.importSonarRules` imports the rules of a SonarQube project in the file of your choice.

## Examples

- [samples/project-passing](samples/project-passing): a project with its own `config/pmd/ruleset.xml`.
  `jeka project: build` passes.
- [samples/base-failing](samples/base-failing): a base with the default ruleset. `jeka pmd: check` fails with 1
  violation; `jeka pmd: check failOnViolation=false` only prints it.

The samples use the plugin classes of this repo: build them first with `./jeka jekasrc: pack` at the repo root. From a
sample dir, run `jeka project: build`.

## Build this Repo

```shell
./jeka jekasrc: test pack
```

Tests downloading PMD run only with the environment variable `JEKA_RUN_SLOW_TEST=true`, as on CI.
