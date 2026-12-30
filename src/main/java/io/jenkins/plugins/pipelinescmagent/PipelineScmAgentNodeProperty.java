package io.jenkins.plugins.pipelinescmagent;

import hudson.Extension;
import hudson.model.Item;
import hudson.model.Job;
import hudson.model.JobProperty;
import hudson.model.JobPropertyDescriptor;
import hudson.util.ComboBoxModel;
import hudson.util.FormValidation;
import jenkins.model.Jenkins;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.kohsuke.stapler.AncestorInPath;
import org.kohsuke.stapler.DataBoundConstructor;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.verb.POST;

public class PipelineScmAgentNodeProperty extends JobProperty<Job<?, ?>> {

    private final String agentNode;

    @DataBoundConstructor
    public PipelineScmAgentNodeProperty(String agentNode) {
        this.agentNode = agentNode;
    }

    public String getAgentNode() {
        return agentNode;
    }

    @Extension
    public static class DescriptorImpl extends JobPropertyDescriptor {

        public DescriptorImpl() {
            super(PipelineScmAgentNodeProperty.class);
        }

        @Override
        public String getDisplayName() {
            return "Jenkinsfile Checkout Agent Node";
        }

        @Override
        public boolean isApplicable(Class<? extends Job> jobType) {
            return WorkflowJob.class.isAssignableFrom(jobType);
        }

        public ComboBoxModel doFillAgentNodeItems(@AncestorInPath Job<?, ?> context) {
            if (!canViewNodes(context)) {
                return new ComboBoxModel();
            }
            return AgentNodeResolver.nodeItems(true);
        }

        @POST
        public FormValidation doCheckAgentNode(@AncestorInPath Job<?, ?> context,
                                               @QueryParameter String value) {
            if (!canViewNodes(context)) {
                return FormValidation.ok();
            }
            return AgentNodeResolver.validate(value);
        }

        private boolean canViewNodes(Job<?, ?> context) {
            return context == null
                    ? Jenkins.get().hasPermission(Jenkins.ADMINISTER)
                    : context.hasPermission(Item.EXTENDED_READ);
        }
    }
}
