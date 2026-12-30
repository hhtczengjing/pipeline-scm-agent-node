package io.jenkins.plugins.pipelinescmagent;

import hudson.FilePath;
import hudson.Functions;
import hudson.Launcher;
import hudson.model.Result;
import hudson.model.Run;
import hudson.model.TaskListener;
import hudson.model.listeners.SCMListener;
import hudson.plugins.git.BranchSpec;
import hudson.plugins.git.GitSCM;
import hudson.remoting.VirtualChannel;
import hudson.scm.NullSCM;
import hudson.scm.SCM;
import hudson.scm.SCMRevisionState;
import hudson.slaves.DumbSlave;
import jenkins.MasterToSlaveFileCallable;
import org.eclipse.jgit.api.Git;
import org.jenkinsci.plugins.workflow.cps.CpsScmFlowDefinition;
import org.jenkinsci.plugins.workflow.cps.replay.ReplayAction;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;
import org.jvnet.hudson.test.JenkinsRule;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class PipelineScmAgentNodeIntegrationTest {

    @Rule
    public JenkinsRule j = new JenkinsRule();

    @Test
    public void loadsJenkinsfileOnConfiguredAgentEvenWhenLightweightEnabled() throws Exception {
        DumbSlave agent = onlineAgent("git-agent", "git-label");
        String repo = gitRepoWithJenkinsfile("echo 'JENKINSFILE_LOADED_FROM_AGENT'");
        WorkflowJob job = pipelineJob("agent-success", repo);
        job.addProperty(new PipelineScmAgentNodeProperty("git-agent"));

        WorkflowRun run = j.buildAndAssertSuccess(job);
        String log = j.getLog(run);

        assertTrue(log, log.contains("JENKINSFILE_LOADED_FROM_AGENT"));
        assertAgentSelected(log, agent, "git-agent");
        assertTrue(log, log.contains(agent.getRootPath().getRemote()));
        assertTrue(log, log.contains("@script"));
    }

    @Test
    public void globalDefaultAndJobOverrideSelectDifferentAgents() throws Exception {
        DumbSlave globalAgent = onlineAgent("global-agent", "global-label");
        DumbSlave jobAgent = onlineAgent("job-agent", "job-label");
        String repo = gitRepoWithJenkinsfile("echo 'GLOBAL_AND_OVERRIDE'");
        PipelineScmAgentGlobalConfiguration.get().setAgentNode("global-label");

        WorkflowJob inherited = pipelineJob("uses-global", repo);
        WorkflowRun inheritedRun = j.buildAndAssertSuccess(inherited);
        assertAgentSelected(j.getLog(inheritedRun), globalAgent, "global-label");

        WorkflowJob overridden = pipelineJob("uses-override", repo);
        overridden.addProperty(new PipelineScmAgentNodeProperty("job-agent"));
        WorkflowRun overriddenRun = j.buildAndAssertSuccess(overridden);
        assertAgentSelected(j.getLog(overriddenRun), jobAgent, "job-agent");
    }

    @Test
    public void builtinOverrideSuppressesInvalidGlobalAndUsesNativePath() throws Exception {
        PipelineScmAgentGlobalConfiguration.get().setAgentNode("missing-global");
        String repo = gitRepoWithJenkinsfile("echo 'BUILTIN_OVERRIDE_OK'");
        WorkflowJob job = pipelineJob("builtin-override", repo);
        job.addProperty(new PipelineScmAgentNodeProperty("(built-in)"));

        WorkflowRun run = j.buildAndAssertSuccess(job);
        String log = j.getLog(run);
        assertTrue(log, log.contains("BUILTIN_OVERRIDE_OK"));
        assertTrue(log, !log.contains("[pipeline-scm-agent] Using agent"));
    }

    @Test
    public void missingNodeFailsWithExplicitMessage() throws Exception {
        String repo = gitRepoWithJenkinsfile("echo 'SHOULD_NOT_RUN'");
        WorkflowJob job = pipelineJob("missing-node", repo);
        job.addProperty(new PipelineScmAgentNodeProperty("missing-agent"));

        WorkflowRun run = j.assertBuildStatus(Result.FAILURE, job.scheduleBuild2(0).get());
        String log = j.getLog(run);
        assertTrue(log, log.contains("No online agent matches node/label: missing-agent"));
    }

    @Test
    public void offlineNodeFailsInsteadOfFallingBack() throws Exception {
        DumbSlave agent = onlineAgent("offline-agent", "offline-label");
        agent.toComputer().disconnect(null).get();
        String repo = gitRepoWithJenkinsfile("echo 'SHOULD_NOT_RUN'");
        WorkflowJob job = pipelineJob("offline-node", repo);
        job.addProperty(new PipelineScmAgentNodeProperty("offline-agent"));

        WorkflowRun run = j.assertBuildStatus(Result.FAILURE, job.scheduleBuild2(0).get());
        assertTrue(j.getLog(run), j.getLog(run).contains("No online agent matches node/label: offline-agent"));
    }

    @Test
    public void missingJenkinsfileFailsAfterAgentCheckout() throws Exception {
        File repoDir = j.createTmpDir();
        try (Git git = Git.init().setDirectory(repoDir).call()) {
            Files.write(repoDir.toPath().resolve("README.md"), "no pipeline here".getBytes(StandardCharsets.UTF_8));
            git.add().addFilepattern("README.md").call();
            git.commit().setMessage("readme").setAuthor("t", "t").setSign(false).call();
        }
        WorkflowJob job = pipelineJob("missing-jenkinsfile", "file://" + repoDir.getAbsolutePath());
        job.addProperty(new PipelineScmAgentNodeProperty("missing-file-agent"));
        onlineAgent("missing-file-agent", "missing-file-label");

        WorkflowRun run = j.assertBuildStatus(Result.FAILURE, job.scheduleBuild2(0).get());
        assertTrue(j.getLog(run), j.getLog(run).contains("Jenkinsfile not found"));
    }

    @Test
    public void rejectsParentEscapeAfterAgentCheckout() throws Exception {
        onlineAgent("escape-agent", "escape-label");
        WorkflowJob job = scmJob("parent-escape", new ParentEscapeSCM(), "../outside.groovy");
        job.addProperty(new PipelineScmAgentNodeProperty("escape-agent"));

        WorkflowRun run = j.assertBuildStatus(Result.FAILURE, job.scheduleBuild2(0).get());
        assertTrue(j.getLog(run), j.getLog(run).contains("references a file that is not inside"));
    }

    @Test
    public void rejectsSymlinkEscapeAfterAgentCheckout() throws Exception {
        Assume.assumeFalse("Symlink creation requires platform support", Functions.isWindows());
        onlineAgent("symlink-agent", "symlink-label");
        WorkflowJob job = scmJob("symlink-escape", new SymlinkEscapeSCM(), "link/Jenkinsfile");
        job.addProperty(new PipelineScmAgentNodeProperty("symlink-agent"));

        WorkflowRun run = j.assertBuildStatus(Result.FAILURE, job.scheduleBuild2(0).get());
        assertTrue(j.getLog(run), j.getLog(run).contains("references a file that is not inside"));
    }

    @Test
    public void failingScmRetriesThenFailsWithoutControllerFallback() throws Exception {
        onlineAgent("failing-agent", "failing-label");
        FailingSCM.ATTEMPTS.set(0);
        j.jenkins.setScmCheckoutRetryCount(1);
        FailingSCM scm = new FailingSCM();
        WorkflowJob job = scmJob("failing-scm", scm, "Jenkinsfile");
        job.addProperty(new PipelineScmAgentNodeProperty("failing-agent"));

        WorkflowRun run = j.assertBuildStatus(Result.FAILURE, job.scheduleBuild2(0).get());
        String log = j.getLog(run);
        assertEquals(2, FailingSCM.ATTEMPTS.get());
        assertTrue(log, log.contains("intentional checkout failure"));
        assertTrue(log, log.contains("Maximum checkout retry attempts reached, aborting"));
    }

    @Test
    public void scmListenerRecordsRemoteCheckoutAndChangelogFile() throws Exception {
        DumbSlave agent = onlineAgent("listener-agent", "listener-label");
        String repo = gitRepoWithJenkinsfile("echo 'LISTENER_OK'");
        WorkflowJob job = pipelineJob("listener-checkout", repo);
        job.addProperty(new PipelineScmAgentNodeProperty("listener-agent"));
        RecordingSCMListener listener = new RecordingSCMListener();
        listener.register();
        try {
            WorkflowRun run = j.buildAndAssertSuccess(job);
            assertSame(run, listener.build);
            assertNotNull(listener.workspace);
            assertNotNull(listener.changelogFile);
            assertTrue(listener.workspace.getRemote(),
                    listener.workspace.getRemote().startsWith(agent.getRootPath().getRemote()));
        } finally {
            listener.unregister();
        }
    }

    @Test
    public void realReplayFactorySuppliesScriptBeforeAgentAction() throws Exception {
        String repo = gitRepoWithJenkinsfile("echo 'ORIGINAL_SCRIPT'");
        WorkflowJob job = pipelineJob("real-replay", repo);
        WorkflowRun original = j.buildAndAssertSuccess(job);
        ReplayAction replay = original.getAction(ReplayAction.class);
        assertNotNull("ReplayAction should be available after a successful build", replay);

        job.addProperty(new PipelineScmAgentNodeProperty("missing-replay-agent"));
        WorkflowRun replayed = (WorkflowRun) j.assertBuildStatusSuccess(
                replay.run("echo 'REPLAY_SCRIPT_OK'", Collections.emptyMap()));
        String log = j.getLog(replayed);
        assertTrue(log, log.contains("REPLAY_SCRIPT_OK"));
        assertTrue(log, !log.contains("[pipeline-scm-agent] Using agent"));
    }

    private WorkflowJob pipelineJob(String name, String repoUrl) throws Exception {
        GitSCM scm = new GitSCM(
                GitSCM.createRepoList(repoUrl, null),
                Collections.singletonList(new BranchSpec("*/master")),
                null,
                null,
                Collections.emptyList());
        return scmJob(name, scm, "Jenkinsfile");
    }

    private WorkflowJob scmJob(String name, SCM scm, String scriptPath) throws Exception {
        WorkflowJob job = j.jenkins.createProject(WorkflowJob.class, name);
        CpsScmFlowDefinition definition = new CpsScmFlowDefinition(scm, scriptPath);
        definition.setLightweight(true);
        job.setDefinition(definition);
        return job;
    }

    private DumbSlave onlineAgent(String name, String label) throws Exception {
        DumbSlave agent = j.createSlave(name, label, null);
        j.waitOnline(agent);
        return agent;
    }

    private String gitRepoWithJenkinsfile(String pipeline) throws Exception {
        File repoDir = j.createTmpDir();
        Files.write(repoDir.toPath().resolve("Jenkinsfile"), pipeline.getBytes(StandardCharsets.UTF_8));
        try (Git git = Git.init().setDirectory(repoDir).call()) {
            git.add().addFilepattern("Jenkinsfile").call();
            git.commit().setMessage("Jenkinsfile").setAuthor("t", "t").setSign(false).call();
        }
        return "file://" + repoDir.getAbsolutePath();
    }

    private void assertAgentSelected(String log, DumbSlave agent, String configuredSpec) {
        assertTrue(log, log.contains("[pipeline-scm-agent] Using agent " + agent.getNodeName()
                + " (configured value: " + configuredSpec + ")"));
    }

    public static class ParentEscapeSCM extends NullSCM {
        @Override
        public void checkout(Run<?, ?> build, Launcher launcher, FilePath workspace,
                             TaskListener listener, File changelogFile, SCMRevisionState baseline)
                throws IOException, InterruptedException {
            workspace.child("../outside.groovy").write("echo 'ESCAPED'", "UTF-8");
        }
    }

    public static class SymlinkEscapeSCM extends NullSCM {
        @Override
        public void checkout(Run<?, ?> build, Launcher launcher, FilePath workspace,
                             TaskListener listener, File changelogFile, SCMRevisionState baseline)
                throws IOException, InterruptedException {
            workspace.mkdirs();
            FilePath outside = workspace.getParent().child("symlink-target");
            outside.mkdirs();
            outside.child("Jenkinsfile").write("echo 'ESCAPED'", "UTF-8");
            workspace.child("link").act(new CreateSymlink(outside.getRemote()));
        }
    }

    public static class FailingSCM extends NullSCM {
        private static final AtomicInteger ATTEMPTS = new AtomicInteger();

        @Override
        public void checkout(Run<?, ?> build, Launcher launcher, FilePath workspace,
                             TaskListener listener, File changelogFile, SCMRevisionState baseline)
                throws IOException {
            ATTEMPTS.incrementAndGet();
            throw new IOException("intentional checkout failure");
        }
    }

    private static class CreateSymlink extends MasterToSlaveFileCallable<Void> {
        private static final long serialVersionUID = 1L;
        private final String target;

        CreateSymlink(String target) {
            this.target = target;
        }

        @Override
        public Void invoke(File file, VirtualChannel channel) throws IOException {
            Files.createSymbolicLink(file.toPath(), Paths.get(target));
            if (!Files.isSymbolicLink(file.toPath())) {
                throw new IOException("Test fixture did not create a symlink at " + file);
            }
            return null;
        }
    }

    private static class RecordingSCMListener extends SCMListener {
        private volatile Run<?, ?> build;
        private volatile FilePath workspace;
        private volatile File changelogFile;

        @Override
        public void onCheckout(Run<?, ?> build, SCM scm, FilePath workspace, TaskListener listener,
                               File changelogFile, SCMRevisionState pollingBaseline) throws Exception {
            this.build = build;
            this.workspace = workspace;
            this.changelogFile = changelogFile;
        }
    }
}
