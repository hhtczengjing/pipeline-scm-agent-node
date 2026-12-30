package io.jenkins.plugins.pipelinescmagent;

import hudson.AbortException;
import hudson.FilePath;
import hudson.Functions;
import hudson.model.Computer;
import hudson.model.Node;
import hudson.model.Run;
import hudson.model.TaskListener;
import hudson.model.TopLevelItem;
import hudson.remoting.VirtualChannel;
import hudson.scm.SCM;
import hudson.slaves.WorkspaceList;
import org.jenkinsci.plugins.workflow.cps.CpsScmFlowDefinition;
import jenkins.model.Jenkins;
import jenkins.security.HMACConfidentialKey;
import jenkins.security.Roles;
import org.jenkinsci.remoting.RoleChecker;
import org.jenkinsci.plugins.workflow.steps.scm.GenericSCMStep;
import org.jenkinsci.plugins.workflow.steps.scm.SCMStep;

import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;

final class JenkinsfileCheckout {

    private static final HMACConfidentialKey CHECKOUT_DIR_KEY =
            new HMACConfidentialKey(JenkinsfileCheckout.class, "filePathWithSuffix", 32);

    private JenkinsfileCheckout() {
    }

    static String read(CpsScmFlowDefinition definition,
                       Run<?, ?> build,
                       Node node,
                       TaskListener listener) throws IOException, InterruptedException {
        return read0(definition.getScm(), definition.getScriptPath(), definition.isLightweight(),
                build, node, listener);
    }

    private static String read0(SCM scm,
                                String scriptPath,
                                boolean lightweight,
                                Run<?, ?> build,
                                Node node,
                                TaskListener listener) throws IOException, InterruptedException {
        String expandedScriptPath = build.getEnvironment(listener).expand(scriptPath);
        FilePath baseWorkspace;
        if (build.getParent() instanceof TopLevelItem) {
            baseWorkspace = node.getWorkspaceFor((TopLevelItem) build.getParent());
            if (baseWorkspace == null) {
                throw new IOException(node.getDisplayName() + " may be offline");
            }
        } else {
            throw new IOException("Agent-routed Jenkinsfile checkout requires a top-level job");
        }

        FilePath directory = baseWorkspace
                .withSuffix(System.getProperty(WorkspaceList.class.getName(), "@") + "script")
                .child(CHECKOUT_DIR_KEY.mac(scm.getKey()));

        listener.getLogger().println("Checking out " + scm.getKey() + " into " + directory
                + " to read " + expandedScriptPath);

        Computer computer = node.toComputer();
        if (computer == null) {
            throw new IOException(node.getDisplayName() + " may be offline");
        }

        SCMStep delegate = new GenericSCMStep(scm);
        delegate.setPoll(true);
        delegate.setChangelog(true);

        try (WorkspaceList.Lease lease = computer.getWorkspaceList().acquire(directory)) {
            directory.withSuffix("-scm-key.txt").write(scm.getKey(), "UTF-8");

            for (int retryCount = Jenkins.get().getScmCheckoutRetryCount(); retryCount >= 0; retryCount--) {
                try {
                    delegate.checkout(build, directory, listener, node.createLauncher(listener));
                    break;
                } catch (AbortException e) {
                    if (e.getMessage() != null) {
                        listener.error(e.getMessage());
                    }
                } catch (InterruptedIOException e) {
                    throw e;
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw e;
                } catch (Exception e) {
                    Functions.printStackTrace(e, listener.error("Checkout failed"));
                }

                if (retryCount == 0) {
                    throw new AbortException("Maximum checkout retry attempts reached, aborting");
                }
                listener.getLogger().println("Retrying after 10 seconds");
                Thread.sleep(10000);
            }

            FilePath scriptFile = directory.child(expandedScriptPath);
            assertInsideWorkspace(directory, scriptFile);
            if (!scriptFile.exists()) {
                throw new AbortException("Jenkinsfile not found: " + scriptFile);
            }
            return scriptFile.readToString();
        }
    }

    static void assertInsideWorkspace(FilePath workspace, FilePath scriptFile)
            throws IOException, InterruptedException {
        scriptFile.act(new WorkspaceContainment(workspace.getRemote()));
    }

    private static final class WorkspaceContainment implements FilePath.FileCallable<Void> {
        private static final long serialVersionUID = 1L;

        private final String workspaceRemote;

        WorkspaceContainment(String workspaceRemote) {
            this.workspaceRemote = workspaceRemote;
        }

        @Override
        public Void invoke(File file, VirtualChannel channel) throws IOException {
            File workspaceFile = new File(workspaceRemote).getCanonicalFile();
            File canonicalScript = file.getCanonicalFile();
            if (!canonicalScript.toPath().startsWith(workspaceFile.toPath())) {
                throw new IOException(file + " references a file that is not inside " + workspaceFile);
            }
            return null;
        }

        @Override
        public void checkRoles(RoleChecker checker) throws SecurityException {
            checker.check(this, Roles.SLAVE);
        }
    }
}
