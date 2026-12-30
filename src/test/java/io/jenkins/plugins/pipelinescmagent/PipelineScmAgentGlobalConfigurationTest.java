package io.jenkins.plugins.pipelinescmagent;

import hudson.security.ACL;
import hudson.security.ACLContext;
import hudson.model.User;
import org.springframework.security.access.AccessDeniedException;
import jenkins.model.Jenkins;
import org.junit.Rule;
import org.junit.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;

import static org.junit.Assert.assertEquals;

public class PipelineScmAgentGlobalConfigurationTest {

    @Rule
    public JenkinsRule j = new JenkinsRule();

    @Test
    public void agentNodeSurvivesSaveAndReload() {
        PipelineScmAgentGlobalConfiguration config = PipelineScmAgentGlobalConfiguration.get();
        config.setAgentNode("git-label");
        config.save();

        PipelineScmAgentGlobalConfiguration reloaded = new PipelineScmAgentGlobalConfiguration();
        assertEquals("git-label", reloaded.getAgentNode());
    }

    @Test
    public void nodeValidationRequiresAdminister() {
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.ADMINISTER).everywhere().to("admin")
                .grant(Jenkins.READ).everywhere().to("reader"));

        PipelineScmAgentGlobalConfiguration config = PipelineScmAgentGlobalConfiguration.get();
        try (ACLContext ignored = ACL.as2(User.get("reader").impersonate2())) {
            org.junit.Assert.assertThrows(AccessDeniedException.class,
                    () -> config.doCheckAgentNode("missing"));
            org.junit.Assert.assertThrows(AccessDeniedException.class,
                    config::doFillAgentNodeItems);
        }
        try (ACLContext ignored = ACL.as2(User.get("admin").impersonate2())) {
            assertEquals(hudson.util.FormValidation.Kind.WARNING,
                    config.doCheckAgentNode("missing").kind);
        }
    }
}
