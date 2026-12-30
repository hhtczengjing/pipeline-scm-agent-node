# Pipeline SCM Agent Node Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** Deliver an independent Jenkins plugin that obtains ordinary Pipeline Jenkinsfiles from a configured agent instead of the built-in controller.

**Architecture:** A job property and global configuration resolve an exact node name/label. A low-priority `TransientBuildActionFactory` contributes a `CpsFlowFactoryAction2`; that action performs a full SCM checkout in an agent-side script workspace, reads the Jenkinsfile, and creates `CpsFlowExecution`. No changes are made to `workflow-cps` or `list-git-branches-parameter`.

**Tech Stack:** Jenkins plugin API, Java 11 for the main HPI, Jenkins `2.346.3` test baseline, workflow-cps `3536`, JenkinsRule/DumbSlave/JGit; separate JDK 21+ smoke build against Jenkins `2.554` and workflow-cps `4275`.

**Spec:** `/Users/zengjing/jenkins_plugins/pipeline-scm-agent-node/docs/superpowers/specs/2026-12-30-pipeline-scm-agent-node-design.md`

## Global Constraints

- Project root: `/Users/zengjing/jenkins_plugins/pipeline-scm-agent-node`.
- artifactId: `pipeline-scm-agent-node`; package: `io.jenkins.plugins.pipelinescmagent`.
- Main build: JDK 11, Jenkins `2.346.3`, Jenkins BOM `1763.v092b_8980a_f5e`, workflow-cps `3536.vb_8a_6628079d5`, workflow-job `1207.ve6191ff089f8`.
- Use `StaplerRequest`, not `StaplerRequest2`, in main source for old/new binary compatibility.
- Never fall back to the controller after a non-empty remote node spec is selected.
- Blank or `(built-in)` effective configuration must not inject the flow factory action.
- Do not modify the list-plugin repository or any workflow-cps source/HPI.
- Do not add reflection access to `CpsFlowExecution.flowStartNodeActions`.
- Git commit steps are intentionally omitted: do not initialize git or commit unless the user explicitly asks.

## Review Focus

1. Offline/nonexistent node: build must fail with the configured spec, never silently use the controller; tested in Task 3.
2. Blank inheritance versus `(built-in)` override: an override must restore native lightweight behavior; tested in Tasks 1–3.
3. `../` or symlink-style Jenkinsfile escape and missing Jenkinsfile: fail after remote path validation; tested in Task 3.
4. Replay or another pre-existing `CpsFlowFactoryAction2`: it must precede the low-priority agent action; tested in Task 3 and manually in Task 4.
5. Modern Jenkins binary compatibility and old job XML: same HPI must load on Jenkins 2.554/workflow-cps 4275, and missing JobProperty must deserialize as unset; tested in Tasks 2 and 4.

---

### Task 1: Maven project, global node configuration, resolver

**Files:**
- Create: `pom.xml`
- Create: `src/main/java/io/jenkins/plugins/pipelinescmagent/AgentNodeResolver.java`
- Create: `src/main/java/io/jenkins/plugins/pipelinescmagent/PipelineScmAgentGlobalConfiguration.java`
- Create: `src/main/resources/io/jenkins/plugins/pipelinescmagent/PipelineScmAgentGlobalConfiguration/config.jelly`
- Create: `src/main/resources/io/jenkins/plugins/pipelinescmagent/PipelineScmAgentGlobalConfiguration/help-agentNode.html`
- Test: `src/test/java/io/jenkins/plugins/pipelinescmagent/AgentNodeResolverTest.java`
- Test: `src/test/java/io/jenkins/plugins/pipelinescmagent/PipelineScmAgentGlobalConfigurationTest.java`

**Interfaces:**
- Produces:
  - `static String AgentNodeResolver.effective(String projectValue)` — trimmed project value, else trimmed global value, else `null`.
  - `static boolean AgentNodeResolver.isBuiltin(String value)`.
  - `static Node AgentNodeResolver.resolveOnline(String spec)` — `null` for blank/built-in or no match; exact node name first, then first online non-built-in label node.
  - `static Node AgentNodeResolver.requireOnline(String spec) throws IOException` — throws `IOException("No online agent matches node/label: " + spec)` for a non-blank, non-built-in unmatched spec.
  - `static ComboBoxModel AgentNodeResolver.nodeItems(boolean includeBuiltin)`.
  - `static FormValidation AgentNodeResolver.validate(String value)`.
  - `static PipelineScmAgentGlobalConfiguration.get()`.
  - `String getAgentNode()` / `void setAgentNode(String)`.

- [x] **Step 1: Create the Maven project skeleton**

Use parent `org.jenkins-ci.plugins:plugin:4.51`, `packaging hpi`, version `1.0.0-SNAPSHOT`, Jenkins `2.346.3`, BOM `io.jenkins.tools.bom:bom-2.346.x:1763.v092b_8980a_f5e`, and dependencies on `workflow-cps` and `workflow-job` without explicit versions. Add `workflow-aggregator:2.7` and `git` with `test` scope. Verify with `mvn -B -ntp -DskipTests package`; expected BUILD SUCCESS.

- [x] **Step 2: Write failing resolver tests**

In `AgentNodeResolverTest`, use `JenkinsRule` and `DumbSlave` and assert:

```java
assertNull(AgentNodeResolver.effective("  "));
assertEquals("project", AgentNodeResolver.effective(" project "));
assertEquals("global", AgentNodeResolver.effective(null));
assertTrue(AgentNodeResolver.isBuiltin(" (BuIlT-iN) "));
assertSame(agent, AgentNodeResolver.resolveOnline("agent1"));
assertSame(on, AgentNodeResolver.resolveOnline("labelB")); // offline node skipped
assertNull(AgentNodeResolver.resolveOnline("missing"));
assertThrows(IOException.class, () -> AgentNodeResolver.requireOnline("missing"));
```

Set the global singleton with `PipelineScmAgentGlobalConfiguration.get().setAgentNode("global")` for the inheritance assertion.

- [x] **Step 3: Run resolver tests and verify failure**

Run:

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@11/libexec/openjdk.jdk/Contents/Home
mvn -B -ntp -Dtest=AgentNodeResolverTest test
```

Expected: compilation failure because `AgentNodeResolver` and the global configuration do not exist.

- [x] **Step 4: Implement global configuration and resolver**

Copy the proven resolution behavior from the list plugin, but use the new class names and no list-plugin references. `PipelineScmAgentGlobalConfiguration` extends `GlobalConfiguration`, is annotated `@Extension`, calls `load()` in its constructor, overrides `configure(StaplerRequest, JSONObject)` to bind/save, and protects fill/check methods with `Jenkins.ADMINISTER`.

The global `config.jelly` uses:

```xml
<f:entry title="${%Agent Node}" field="agentNode">
  <f:combobox checkMethod="post"/>
</f:entry>
```

The help text must state: blank means built-in; exact node/label only; first online matching agent; this setting is independent of the list-git-branches-parameter global setting.

- [x] **Step 5: Write and pass global configuration round-trip test**

In `PipelineScmAgentGlobalConfigurationTest`, set `agentNode` to `"git-label"`, call `save()`, reload via `GlobalConfiguration.all().get(...)`, and assert the value survives. Also assert non-admin form validation rejects/denies access rather than disclosing node names.

Run:

```bash
mvn -B -ntp -Dtest=AgentNodeResolverTest,PipelineScmAgentGlobalConfigurationTest test
```

Expected: all tests PASS.

---

### Task 2: Pipeline job property and low-priority action injection

**Files:**
- Create: `src/main/java/io/jenkins/plugins/pipelinescmagent/PipelineScmAgentNodeProperty.java`
- Create: `src/main/java/io/jenkins/plugins/pipelinescmagent/PipelineScmAgentNodeAction.java`
- Create: `src/main/java/io/jenkins/plugins/pipelinescmagent/PipelineScmAgentNodeActionFactory.java`
- Create: `src/main/resources/io/jenkins/plugins/pipelinescmagent/PipelineScmAgentNodeProperty/config.jelly`
- Create: `src/main/resources/io/jenkins/plugins/pipelinescmagent/PipelineScmAgentNodeProperty/help-agentNode.html`
- Test: `src/test/java/io/jenkins/plugins/pipelinescmagent/PipelineScmAgentNodePropertyTest.java`
- Test: `src/test/java/io/jenkins/plugins/pipelinescmagent/PipelineScmAgentNodeActionFactoryTest.java`

**Interfaces:**
- Consumes: `AgentNodeResolver.effective(String)`, `isBuiltin(String)`, `nodeItems(boolean)`, `validate(String)`.
- Produces:
  - `PipelineScmAgentNodeProperty(String agentNode)` and `getAgentNode()`.
  - `PipelineScmAgentNodeAction(String nodeSpec)` and `getNodeSpec()`.
  - `PipelineScmAgentNodeActionFactory.createFor(Run<?,?>)`.
  - `PipelineScmAgentNodeAction.create(FlowDefinition, FlowExecutionOwner, List<? extends Action>)` is completed in Task 3; Task 2 may throw `IOException("Jenkinsfile checkout not initialized")`.

- [x] **Step 1: Write failing property and factory tests**

In `PipelineScmAgentNodePropertyTest`, create a `WorkflowJob`, add the property, and assert config round-trip preserves `"git-agent"`; serialize a job without the property and assert `job.getProperty(PipelineScmAgentNodeProperty.class) == null`.

In `PipelineScmAgentNodeActionFactoryTest`, use a `WorkflowJob` and `WorkflowRun` where feasible, or call `createFor` with a run created by `j.buildAndAssertSuccess` on a trivial Pipeline. Assert:

```java
assertTrue(factory.createFor(freestyleRun).isEmpty()); // non-WorkflowJob
assertTrue(actionsFor(jobWithEffective(null)).isEmpty());
assertEquals("git-label", singleActionFor(jobWithProperty("git-label")).getNodeSpec());
assertTrue(actionsFor(jobWithProperty("(built-in)")).isEmpty());
```

For the global-inheritance case, set the global value and assert the action receives the trimmed global spec.

- [x] **Step 2: Run tests and verify failure**

Run:

```bash
mvn -B -ntp -Dtest=PipelineScmAgentNodePropertyTest,PipelineScmAgentNodeActionFactoryTest test
```

Expected: compilation failure for the missing classes.

- [x] **Step 3: Implement the JobProperty and descriptor**

`PipelineScmAgentNodeProperty extends JobProperty<Job<?, ?>>` with a `@DataBoundConstructor` taking `agentNode`. Its descriptor is annotated `@Extension`, returns display name `"Jenkinsfile Checkout Agent Node"`, and `isApplicable(Class<? extends Job>)` returns `WorkflowJob.class.isAssignableFrom(jobType)`.

The descriptor's `doFillAgentNodeItems` returns `AgentNodeResolver.nodeItems(true)` only when the ancestor context has `Item.EXTENDED_READ`; otherwise an empty `ComboBoxModel`. `doCheckAgentNode` applies the same permission rule and delegates to `validate`.

- [x] **Step 4: Implement the action and low-priority factory**

Annotate the factory with `@Extension(ordinal = -1000)`. For a `WorkflowJob`, read the job property, compute `effective(property == null ? null : property.getAgentNode())`, and return no action for blank/built-in. Otherwise return one `PipelineScmAgentNodeAction(spec)`. Give the action null icon/display/URL values so it is invisible in the build UI.

- [x] **Step 5: Run tests and verify success**

Run the same test command. Expected: PASS. Then run `mvn -B -ntp -DskipTests package`; expected BUILD SUCCESS.

---

### Task 3: Agent-side Jenkinsfile checkout and execution

**Files:**
- Create: `src/main/java/io/jenkins/plugins/pipelinescmagent/JenkinsfileCheckout.java`
- Modify: `src/main/java/io/jenkins/plugins/pipelinescmagent/PipelineScmAgentNodeAction.java`
- Test: `src/test/java/io/jenkins/plugins/pipelinescmagent/JenkinsfileCheckoutTest.java`
- Test: `src/test/java/io/jenkins/plugins/pipelinescmagent/PipelineScmAgentNodeIntegrationTest.java`

**Interfaces:**
- Consumes: `AgentNodeResolver.requireOnline(spec)`, `CpsScmFlowDefinition.getScm()/getScriptPath()/isLightweight()`.
- Produces:
  - `static String JenkinsfileCheckout.read(CpsScmFlowDefinition definition, Run<?,?> build, Node node, TaskListener listener) throws IOException, InterruptedException`.
  - `static void JenkinsfileCheckout.assertInsideWorkspace(FilePath workspace, FilePath scriptFile) throws IOException, InterruptedException`.
  - `PipelineScmAgentNodeAction.create(...)` returns the configured `CpsFlowExecution`.

- [x] **Step 1: Write failing path-safety unit tests**

Use a temporary directory and local `FilePath` to assert:

```java
JenkinsfileCheckout.assertInsideWorkspace(workspace, workspace.child("Jenkinsfile"));
assertThrows(IOException.class,
    () -> JenkinsfileCheckout.assertInsideWorkspace(workspace, workspace.child("../outside")));
```

Also assert a missing `Jenkinsfile` produces `AbortException("Jenkinsfile not found: " + scriptFile)`.

- [x] **Step 2: Write failing end-to-end routing tests**

In `PipelineScmAgentNodeIntegrationTest`, create a JGit repository with a `Jenkinsfile` containing:

```groovy
echo 'JENKINSFILE_LOADED_FROM_AGENT'
```

Create an online `DumbSlave("git-agent", "git", ...)`, a WorkflowJob with `CpsScmFlowDefinition(GitSCM, "Jenkinsfile")`, enable lightweight checkout, and set the job property to `"git-agent"`. Assert:

- build SUCCESS and log contains `JENKINSFILE_LOADED_FROM_AGENT`;
- log contains `Using agent git-agent (configured value: git-agent)`;
- the logged checkout path starts with `agent.getRootPath().getRemote()` and contains `@script`;
- no controller fallback message is present.

Add tests for:

- global default used when the job property is blank;
- job `"other-agent"` overrides global `"git-agent"`;
- job `(built-in)` overrides an invalid global value and succeeds through the native path;
- missing node fails with `No online agent matches node/label: missing-agent` and no controller checkout;
- offline selected agent fails rather than falling back;
- missing Jenkinsfile and `../outside` fail with the specified errors;
- a pre-existing persistent `CpsFlowFactoryAction2` appears before the transient agent action in `run.getAllActions()`.

- [x] **Step 3: Run tests and verify failure**

Run:

```bash
mvn -B -ntp -Dtest=JenkinsfileCheckoutTest,PipelineScmAgentNodeIntegrationTest test
```

Expected: FAIL because `JenkinsfileCheckout` is missing or the action still throws the Task 2 placeholder.

- [x] **Step 4: Implement remote checkout and path validation**

Mirror the upstream full-checkout sequence from the spec:

- expand `scriptPath` with `build.getEnvironment(listener)`;
- derive `baseWorkspace = node.getWorkspaceFor((TopLevelItem) build.getParent())`;
- use `baseWorkspace.withSuffix(System.getProperty(WorkspaceList.class.getName(), "@") + "script")` and a SHA-256 child directory of `scm.getKey()`;
- acquire the target `Computer.getWorkspaceList()` lease and write the `-scm-key.txt` marker;
- configure `GenericSCMStep` with `poll(true)` and `changelog(true)`, checkout with `node.createLauncher(listener)`, and use `Jenkins.get().getScmCheckoutRetryCount()` with the upstream 10-second retry delay;
- canonicalize paths through an agent-side `MasterToSlaveCallable` and ensure the script path equals the workspace or starts with `workspaceCanonical + File.separator`;
- check existence and read with `FilePath.readToString()`.

Restore the interrupt flag and translate checkout exceptions to `IOException`; do not swallow `InterruptedException`.

- [x] **Step 5: Complete `CpsFlowExecution` creation**

In `PipelineScmAgentNodeAction.create`, verify the definition type, obtain `owner.getListener()`, resolve the node, log the selected node and lightweight bypass, call `JenkinsfileCheckout.read`, compute the upstream durability hint, and return:

```java
new CpsFlowExecution(script, true, owner, hint)
```

Do not add `WorkspaceActionImpl` by reflection.

- [x] **Step 6: Run all legacy tests and package**

Run:

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@11/libexec/openjdk.jdk/Contents/Home
mvn -B -ntp clean verify
```

Expected: all tests PASS and `target/pipeline-scm-agent-node.hpi` exists.

---

### Task 4: Modern Jenkins compatibility, documentation, delivery verification

**Files:**
- Create: `compat/modern/pom.xml`
- Create: `compat/modern/src/test/java/io/jenkins/plugins/pipelinescmagent/ModernJenkinsfileRoutingSmokeTest.java`
- Create: `scripts/verify.sh`
- Create: `README.md`
- Modify: `pom.xml` only if packaging metadata or test-jar setup is required

**Interfaces:**
- Consumes: the installed `1.0.0-SNAPSHOT` main HPI from the local Maven repository.
- Produces: a repeatable legacy + modern verification command and install/configuration documentation.

- [x] **Step 1: Create the modern smoke-test module**

Use plugin parent `6.2211.v27f680c93c53`, packaging `hpi`, Jenkins `2.554`, Java release `21`, Jenkins test harness `2573.vd91b_8a_43e019`, and pin `workflow-cps` to `4275.vb_0565eb_a_3d36` and `workflow-job` to `1571.vb_423c255d6d9`. Depend on the main plugin `1.0.0-SNAPSHOT`. Use a test-only SCM that writes a fixed Jenkinsfile into the supplied remote workspace, avoiding a Git-plugin version matrix in this smoke module.

The single smoke test starts JenkinsRule with an online DumbSlave, configures the global/job node, runs a WorkflowJob whose Jenkinsfile is `println 'MODERN_JENKINSFILE_ROUTING_OK'`, and asserts build SUCCESS plus the agent-routing log.

- [x] **Step 2: Run modern smoke test under JDK 21+**

If JDK 21 is not installed, install it with `brew install openjdk@21`; do not use JDK 17 because Jenkins 2.554 class files require Java 21.

Run:

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home
mvn -B -ntp -f compat/modern/pom.xml test
```

Expected: BUILD SUCCESS and the smoke assertion passes. If dependency resolution selects an incompatible plugin, pin the transitive workflow plugin to the version required by workflow-cps 4275 rather than changing the main plugin API.

- [x] **Step 3: Write the README**

Document:

- installation of the single HPI;
- separate global settings for this plugin and list-git-branches-parameter;
- job override/global/built-in precedence and exact node/label rules;
- lightweight checkout is bypassed for remote routing;
- only standalone Pipeline SCM is supported, not Multibranch;
- actual Pipeline execution remains controlled by `agent`/`node`;
- legacy and modern verified versions;
- real-Git manual checks for HTTPS/PAT, SSH, `known_hosts`, Git executable, replay, polling, and changelog.

- [x] **Step 4: Add the verification script and run it end to end**

`scripts/verify.sh` must:

1. build/install the main plugin with JDK 11 using `mvn -B -ntp clean install`;
2. run `compat/modern` with JDK 21;
3. print the main HPI path.

Run `bash scripts/verify.sh`. Expected: both Maven builds succeed and `target/pipeline-scm-agent-node.hpi` is present.

- [x] **Step 5: Inspect the final artifact and changes**

Run:

```bash
unzip -p target/pipeline-scm-agent-node.hpi META-INF/MANIFEST.MF | grep -E 'Plugin-Version|Jenkins-Version|Dependencies'
find src/main -type f | sort
```

Expected: version `1.0.0-SNAPSHOT`, Jenkins baseline `2.346.3`, workflow dependencies recorded, and no references to `listgitbranchesparameter` or `flowStartNodeActions`. Report any tests skipped or manual Git checks not actually performed instead of claiming them verified.
