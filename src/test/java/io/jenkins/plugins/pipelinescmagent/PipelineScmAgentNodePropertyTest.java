package io.jenkins.plugins.pipelinescmagent;

import hudson.model.FreeStyleProject;
import hudson.model.Job;
import hudson.security.ACL;
import hudson.security.ACLContext;
import hudson.util.ComboBoxModel;
import hudson.util.FormValidation;
import jenkins.model.Jenkins;
import org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.junit.Rule;
import org.junit.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class PipelineScmAgentNodePropertyTest {

    @Rule
    public JenkinsRule j = new JenkinsRule();

    @Test
    public void jobPropertyRoundTripsThroughConfigurationForm() throws Exception {
        WorkflowJob job = j.jenkins.createProject(WorkflowJob.class, "p");
        job.setDefinition(new CpsFlowDefinition("", true));
        job.addProperty(new PipelineScmAgentNodeProperty("git-agent"));

        j.configRoundtrip(job);

        PipelineScmAgentNodeProperty property = job.getProperty(PipelineScmAgentNodeProperty.class);
        assertEquals("git-agent", property.getAgentNode());
        assertTrue(property.getDescriptor().isApplicable(WorkflowJob.class));
        assertFalse(property.getDescriptor().isApplicable(FreeStyleProject.class));
    }

    @Test
    public void missingPropertyInOldJobXmlMeansUnset() throws Exception {
        WorkflowJob job = j.jenkins.createProject(WorkflowJob.class, "old-p");
        String xml = Jenkins.XSTREAM2.toXML(job);
        WorkflowJob deserialized = (WorkflowJob) Jenkins.XSTREAM2.fromXML(xml);
        assertNull(deserialized.getProperty(PipelineScmAgentNodeProperty.class));
    }

    @Test
    public void nodeCandidatesAndValidationDoNotLeakWithoutExtendedRead() throws Exception {
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.ADMINISTER).everywhere().to("admin")
                .grant(Jenkins.READ).everywhere().to("reader"));
        WorkflowJob job = j.jenkins.createProject(WorkflowJob.class, "secure-p");
        PipelineScmAgentNodeProperty.DescriptorImpl descriptor =
                (PipelineScmAgentNodeProperty.DescriptorImpl) new PipelineScmAgentNodeProperty(null).getDescriptor();

        try (ACLContext ignored = ACL.as2(hudson.model.User.get("reader").impersonate2())) {
            ComboBoxModel items = descriptor.doFillAgentNodeItems(job);
            assertTrue(items.isEmpty());
            assertEquals(FormValidation.Kind.OK, descriptor.doCheckAgentNode(job, "missing").kind);
        }
        try (ACLContext ignored = ACL.as2(hudson.model.User.get("admin").impersonate2())) {
            assertEquals(FormValidation.Kind.WARNING, descriptor.doCheckAgentNode(job, "missing").kind);
        }
    }
}
