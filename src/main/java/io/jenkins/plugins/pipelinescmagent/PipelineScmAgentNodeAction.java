package io.jenkins.plugins.pipelinescmagent;

import hudson.model.Action;
import hudson.model.Node;
import hudson.model.Queue;
import hudson.model.Run;
import hudson.model.TaskListener;
import org.jenkinsci.plugins.workflow.cps.CpsFlowExecution;
import org.jenkinsci.plugins.workflow.cps.CpsFlowFactoryAction2;
import org.jenkinsci.plugins.workflow.cps.CpsScmFlowDefinition;
import org.jenkinsci.plugins.workflow.flow.DurabilityHintProvider;
import org.jenkinsci.plugins.workflow.flow.FlowDefinition;
import org.jenkinsci.plugins.workflow.flow.FlowDurabilityHint;
import org.jenkinsci.plugins.workflow.flow.FlowExecutionOwner;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.List;

public class PipelineScmAgentNodeAction implements CpsFlowFactoryAction2 {

    private final String nodeSpec;

    public PipelineScmAgentNodeAction(String nodeSpec) {
        this.nodeSpec = nodeSpec;
    }

    public String getNodeSpec() {
        return nodeSpec;
    }

    @Override
    public CpsFlowExecution create(FlowDefinition definition,
                                   FlowExecutionOwner owner,
                                   List<? extends Action> actions) throws IOException {
        if (!(definition instanceof CpsScmFlowDefinition)) {
            throw new IOException("Pipeline SCM agent action requires CpsScmFlowDefinition");
        }
        CpsScmFlowDefinition scmDefinition = (CpsScmFlowDefinition) definition;

        Queue.Executable executable = owner.getExecutable();
        if (!(executable instanceof Run)) {
            throw new IOException("Can only check out SCM into a Run");
        }
        Run<?, ?> build = (Run<?, ?>) executable;
        TaskListener listener = owner.getListener();

        Node node = AgentNodeResolver.requireOnline(nodeSpec);
        if (node == null) {
            throw new IOException("No online agent matches node/label: " + nodeSpec);
        }

        listener.getLogger().println("[pipeline-scm-agent] Using agent " + node.getNodeName()
                + " (configured value: " + nodeSpec + ")");
        if (scmDefinition.isLightweight()) {
            listener.getLogger().println("[pipeline-scm-agent] Lightweight checkout is bypassed for agent-routed "
                    + "Jenkinsfile retrieval; performing a full checkout.");
        }

        String script;
        try {
            script = JenkinsfileCheckout.read(scmDefinition, build, node, listener);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Interrupted while checking out Jenkinsfile on " + node.getNodeName());
        }

        FlowDurabilityHint hint = DurabilityHintProvider.suggestedFor(build.getParent());
        return new CpsFlowExecution(script, true, owner, hint);
    }

    @Override
    public String getIconFileName() {
        return null;
    }

    @Override
    public String getDisplayName() {
        return null;
    }

    @Override
    public String getUrlName() {
        return null;
    }
}
