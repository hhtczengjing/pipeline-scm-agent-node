package io.jenkins.plugins.pipelinescmagent;

import hudson.Util;
import hudson.model.Computer;
import hudson.model.Label;
import hudson.model.Node;
import hudson.util.ComboBoxModel;
import hudson.util.FormValidation;
import jenkins.model.Jenkins;

import java.io.IOException;
import java.util.TreeSet;

final class AgentNodeResolver {

    static final String BUILTIN = "(built-in)";

    private AgentNodeResolver() {
    }

    static String effective(String projectValue) {
        String effective = trimToNull(projectValue);
        if (effective == null) {
            PipelineScmAgentGlobalConfiguration global = PipelineScmAgentGlobalConfiguration.get();
            effective = global == null ? null : trimToNull(global.getAgentNode());
        }
        return effective;
    }

    static boolean isBuiltin(String value) {
        return BUILTIN.equalsIgnoreCase(trimToNull(value));
    }

    static Node resolveOnline(String spec) {
        String expression = trimToNull(spec);
        if (expression == null || isBuiltin(expression)) {
            return null;
        }

        Jenkins jenkins = Jenkins.get();
        Node byName = jenkins.getNode(expression);
        if (byName != null) {
            return isOnlineAgent(byName) ? byName : null;
        }

        Label label = jenkins.getLabelAtom(expression);
        if (label != null) {
            for (Node node : label.getNodes()) {
                if (node != jenkins && isOnlineAgent(node)) {
                    return node;
                }
            }
        }
        return null;
    }

    static Node requireOnline(String spec) throws IOException {
        String expression = trimToNull(spec);
        if (expression == null || isBuiltin(expression)) {
            return null;
        }
        Node node = resolveOnline(expression);
        if (node == null) {
            throw new IOException("No online agent matches node/label: " + expression);
        }
        return node;
    }

    static ComboBoxModel nodeItems(boolean includeBuiltin) {
        TreeSet<String> names = new TreeSet<>();
        Jenkins jenkins = Jenkins.get();
        for (Node node : jenkins.getNodes()) {
            names.add(node.getNodeName());
        }
        for (Label label : jenkins.getLabels()) {
            for (Node node : label.getNodes()) {
                if (node != jenkins) {
                    names.add(label.getName());
                    break;
                }
            }
        }

        ComboBoxModel items = new ComboBoxModel();
        if (includeBuiltin) {
            items.add(BUILTIN);
        }
        items.addAll(names);
        return items;
    }

    static FormValidation validate(String value) {
        String expression = trimToNull(value);
        if (expression == null || isBuiltin(expression)) {
            return FormValidation.ok();
        }
        if (resolveOnline(expression) == null) {
            return FormValidation.warning("No online agent matches node/label: " + expression);
        }
        return FormValidation.ok();
    }

    private static boolean isOnlineAgent(Node node) {
        Computer computer = node.toComputer();
        return computer != null
                && computer.isOnline()
                && computer.getChannel() != null
                && node.getRootPath() != null;
    }

    private static String trimToNull(String value) {
        return Util.fixEmptyAndTrim(value);
    }
}
