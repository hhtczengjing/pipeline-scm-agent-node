package io.jenkins.plugins.pipelinescmagent;

import hudson.model.Node;
import hudson.slaves.DumbSlave;
import hudson.util.ComboBoxModel;
import hudson.util.FormValidation;
import org.junit.Rule;
import org.junit.Test;
import org.jvnet.hudson.test.JenkinsRule;

import java.io.IOException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class AgentNodeResolverTest {

    @Rule
    public JenkinsRule j = new JenkinsRule();

    @Test
    public void blankProjectValueInheritsGlobalAndTrimsValues() {
        PipelineScmAgentGlobalConfiguration.get().setAgentNode(" global ");
        assertEquals("global", AgentNodeResolver.effective("  "));
        assertEquals("project", AgentNodeResolver.effective(" project "));

        PipelineScmAgentGlobalConfiguration.get().setAgentNode(null);
        assertNull(AgentNodeResolver.effective(null));
    }

    @Test
    public void recognizesBuiltinReservedValue() {
        assertTrue(AgentNodeResolver.isBuiltin(" (BuIlT-iN) "));
        assertNull(AgentNodeResolver.resolveOnline("(built-in)"));
    }

    @Test
    public void resolvesExactNodeNameAndSkipsOfflineLabelNodes() throws Exception {
        DumbSlave agent = j.createSlave("agent1", "labelA", null);
        j.waitOnline(agent);
        assertSame(agent, AgentNodeResolver.resolveOnline("agent1"));

        DumbSlave offline = j.createSlave("offline1", "labelB", null);
        DumbSlave online = j.createSlave("online1", "labelB", null);
        j.waitOnline(offline);
        j.waitOnline(online);
        offline.toComputer().disconnect(null).get();

        assertSame(online, AgentNodeResolver.resolveOnline("labelB"));
    }

    @Test
    public void missingNodeReturnsNullForValidationAndThrowsForBuild() {
        assertNull(AgentNodeResolver.resolveOnline("missing"));
        IOException error = assertThrows(IOException.class,
                () -> AgentNodeResolver.requireOnline("missing"));
        assertEquals("No online agent matches node/label: missing", error.getMessage());
    }

    @Test
    public void offlineExactNodeDoesNotFallThroughToSameNamedLabel() throws Exception {
        DumbSlave exact = j.createSlave("shared-spec", null, null);
        j.waitOnline(exact);
        DumbSlave labelNode = j.createSlave("label-node", "shared-spec", null);
        j.waitOnline(labelNode);
        exact.toComputer().disconnect(null).get();

        assertNull(AgentNodeResolver.resolveOnline("shared-spec"));
        assertThrows(IOException.class, () -> AgentNodeResolver.requireOnline("shared-spec"));
    }

    @Test
    public void labelExpressionsAreNotTreatedAsExactLabels() throws Exception {
        DumbSlave agent = j.createSlave("expr-agent", "exact-label", null);
        j.waitOnline(agent);

        assertNull(AgentNodeResolver.resolveOnline("missing || exact-label"));
    }

    @Test
    public void nodeItemsAndValidationExposeAgents() throws Exception {
        DumbSlave agent = j.createSlave("agent2", "labelC", null);
        j.waitOnline(agent);

        ComboBoxModel items = AgentNodeResolver.nodeItems(true);
        assertTrue(items.contains("(built-in)"));
        assertTrue(items.contains("agent2"));
        assertTrue(items.contains("labelC"));

        assertEquals(FormValidation.Kind.OK, AgentNodeResolver.validate("agent2").kind);
        assertEquals(FormValidation.Kind.OK, AgentNodeResolver.validate("").kind);
        assertEquals(FormValidation.Kind.WARNING, AgentNodeResolver.validate("missing").kind);
    }
}
