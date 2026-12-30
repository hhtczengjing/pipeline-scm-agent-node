package io.jenkins.plugins.pipelinescmagent.compat;

import hudson.FilePath;
import hudson.Launcher;
import hudson.model.Run;
import hudson.model.TaskListener;
import hudson.scm.NullSCM;
import hudson.scm.SCMRevisionState;
import hudson.slaves.DumbSlave;
import io.jenkins.plugins.pipelinescmagent.PipelineScmAgentNodeProperty;
import org.jenkinsci.plugins.workflow.cps.CpsScmFlowDefinition;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.junit.Rule;
import org.junit.Test;
import org.jvnet.hudson.test.JenkinsRule;

import java.io.File;
import java.io.IOException;

import static org.junit.Assert.assertTrue;

public class ModernJenkinsfileRoutingSmokeTest {

    @Rule
    public JenkinsRule j = new JenkinsRule();

    @Test
    public void loadsJenkinsfileOnAgentWithJenkins2554AndWorkflowCps4275() throws Exception {
        DumbSlave agent = j.createSlave("modern-agent", "modern-label", null);
        j.waitOnline(agent);

        WorkflowJob job = j.jenkins.createProject(WorkflowJob.class, "modern-pipeline");
        CpsScmFlowDefinition definition = new CpsScmFlowDefinition(new WritingSCM(), "Jenkinsfile");
        definition.setLightweight(true);
        job.setDefinition(definition);
        job.addProperty(new PipelineScmAgentNodeProperty("modern-agent"));

        WorkflowRun run = j.buildAndAssertSuccess(job);
        String log = j.getLog(run);

        assertTrue(log, log.contains("MODERN_JENKINSFILE_ROUTING_OK"));
        assertTrue(log, log.contains("[pipeline-scm-agent] Using agent modern-agent"));
        assertTrue(log, log.contains(agent.getRootPath().getRemote()));
    }

    public static class WritingSCM extends NullSCM {
        @Override
        public void checkout(Run<?, ?> build,
                             Launcher launcher,
                             FilePath workspace,
                             TaskListener listener,
                             File changelogFile,
                             SCMRevisionState baseline) throws IOException, InterruptedException {
            workspace.child("Jenkinsfile").write(
                    "echo 'MODERN_JENKINSFILE_ROUTING_OK'", "UTF-8");
        }
    }
}
