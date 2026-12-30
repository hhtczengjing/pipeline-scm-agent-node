package io.jenkins.plugins.pipelinescmagent;

import hudson.Extension;
import hudson.model.Descriptor;
import hudson.util.ComboBoxModel;
import hudson.util.FormValidation;
import jenkins.model.GlobalConfiguration;
import jenkins.model.Jenkins;
import net.sf.json.JSONObject;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.StaplerRequest;
import org.kohsuke.stapler.verb.POST;

@Extension
public class PipelineScmAgentGlobalConfiguration extends GlobalConfiguration {

    private String agentNode;

    public PipelineScmAgentGlobalConfiguration() {
        load();
    }

    public static PipelineScmAgentGlobalConfiguration get() {
        return GlobalConfiguration.all().get(PipelineScmAgentGlobalConfiguration.class);
    }

    public String getAgentNode() {
        return agentNode;
    }

    public void setAgentNode(String agentNode) {
        this.agentNode = agentNode;
    }

    @Override
    public boolean configure(StaplerRequest req, JSONObject json) throws Descriptor.FormException {
        req.bindJSON(this, json);
        save();
        return true;
    }

    public ComboBoxModel doFillAgentNodeItems() {
        Jenkins.get().checkPermission(Jenkins.ADMINISTER);
        return AgentNodeResolver.nodeItems(false);
    }

    @POST
    public FormValidation doCheckAgentNode(@QueryParameter String value) {
        Jenkins.get().checkPermission(Jenkins.ADMINISTER);
        return AgentNodeResolver.validate(value);
    }
}
