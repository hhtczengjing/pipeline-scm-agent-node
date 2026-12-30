package io.jenkins.plugins.pipelinescmagent;

import hudson.model.Action;
import hudson.model.FreeStyleProject;
import hudson.plugins.git.GitSCM;
import org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition;
import org.jenkinsci.plugins.workflow.cps.CpsScmFlowDefinition;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.junit.Rule;
import org.junit.Test;
import org.jvnet.hudson.test.JenkinsRule;

import java.util.Collection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class PipelineScmAgentNodeActionFactoryTest {

    @Rule
    public JenkinsRule j = new JenkinsRule();

    private final PipelineScmAgentNodeActionFactory factory = new PipelineScmAgentNodeActionFactory();

    @Test
    public void skipsFreestyleAndBlankPipelineConfiguration() throws Exception {
        FreeStyleProject freestyle = j.createFreeStyleProject("free");
        j.buildAndAssertSuccess(freestyle);
        assertTrue(factory.createFor(freestyle.getLastBuild()).isEmpty());

        WorkflowJob pipeline = pipeline("blank");
        WorkflowRun run = j.buildAndAssertSuccess(pipeline);
        assertTrue(factory.createFor(run).isEmpty());
    }

    @Test
    public void skipsNonScmPipelineEvenWhenNodeIsConfigured() throws Exception {
        PipelineScmAgentGlobalConfiguration.get().setAgentNode("global-label");
        WorkflowJob job = pipeline("plain-pipeline");
        WorkflowRun run = job.scheduleBuild2(0).get();

        assertTrue(factory.createFor(run).isEmpty());
    }

    @Test
    public void inheritsGlobalAndPrefersTrimmedJobOverride() throws Exception {
        PipelineScmAgentGlobalConfiguration.get().setAgentNode("global-label");

        WorkflowJob inherited = pipeline("inherit");
        WorkflowRun inheritedRun = j.buildAndAssertSuccess(inherited);
        inherited.setDefinition(scmDefinition());
        PipelineScmAgentNodeAction inheritedAction = onlyAction(factory.createFor(inheritedRun));
        assertEquals("global-label", inheritedAction.getNodeSpec());

        WorkflowJob overridden = pipeline("override");
        overridden.addProperty(new PipelineScmAgentNodeProperty(" job-node "));
        WorkflowRun overriddenRun = j.buildAndAssertSuccess(overridden);
        overridden.setDefinition(scmDefinition());
        PipelineScmAgentNodeAction overrideAction = onlyAction(factory.createFor(overriddenRun));
        assertEquals("job-node", overrideAction.getNodeSpec());
    }

    @Test
    public void builtinOverrideSuppressesActionEvenWhenGlobalIsSet() throws Exception {
        PipelineScmAgentGlobalConfiguration.get().setAgentNode("global-label");
        WorkflowJob job = pipeline("builtin");
        job.addProperty(new PipelineScmAgentNodeProperty("(built-in)"));

        assertTrue(factory.createFor(j.buildAndAssertSuccess(job)).isEmpty());
    }

    private WorkflowJob pipeline(String name) throws Exception {
        WorkflowJob job = j.jenkins.createProject(WorkflowJob.class, name);
        job.setDefinition(new CpsFlowDefinition("echo 'ok'", true));
        return job;
    }

    private CpsScmFlowDefinition scmDefinition() {
        return new CpsScmFlowDefinition(new GitSCM("https://example.invalid/repo.git"), "Jenkinsfile");
    }

    private PipelineScmAgentNodeAction onlyAction(Collection<? extends Action> actions) {
        assertEquals(1, actions.size());
        return (PipelineScmAgentNodeAction) actions.iterator().next();
    }
}
