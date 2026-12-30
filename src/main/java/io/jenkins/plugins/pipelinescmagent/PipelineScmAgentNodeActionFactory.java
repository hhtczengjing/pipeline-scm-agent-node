package io.jenkins.plugins.pipelinescmagent;

import hudson.Extension;
import hudson.model.Action;
import hudson.model.Run;
import jenkins.model.TransientActionFactory;
import org.jenkinsci.plugins.workflow.cps.CpsScmFlowDefinition;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;

import java.util.Collection;
import java.util.Collections;

@Extension(ordinal = -1000)
@SuppressWarnings("rawtypes")
public class PipelineScmAgentNodeActionFactory extends TransientActionFactory<Run> {

    @Override
    public Class<Run> type() {
        return Run.class;
    }

    @Override
    public Collection<? extends Action> createFor(Run target) {
        if (!(target.getParent() instanceof WorkflowJob)) {
            return Collections.emptyList();
        }

        WorkflowJob job = (WorkflowJob) target.getParent();
        if (!(job.getDefinition() instanceof CpsScmFlowDefinition)) {
            return Collections.emptyList();
        }

        PipelineScmAgentNodeProperty property = job.getProperty(PipelineScmAgentNodeProperty.class);
        String configured = property == null ? null : property.getAgentNode();
        String nodeSpec = AgentNodeResolver.effective(configured);

        if (nodeSpec == null || AgentNodeResolver.isBuiltin(nodeSpec)) {
            return Collections.emptyList();
        }
        return Collections.singletonList(new PipelineScmAgentNodeAction(nodeSpec));
    }
}
