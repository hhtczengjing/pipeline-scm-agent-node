package io.jenkins.plugins.pipelinescmagent;

import hudson.FilePath;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;

import static org.junit.Assert.assertThrows;

public class JenkinsfileCheckoutTest {

    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void acceptsFileInsideWorkspace() throws Exception {
        FilePath workspace = new FilePath(temporaryFolder.newFolder("workspace"));
        JenkinsfileCheckout.assertInsideWorkspace(workspace, workspace.child("Jenkinsfile"));
    }

    @Test
    public void rejectsParentDirectoryEscape() throws Exception {
        FilePath workspace = new FilePath(temporaryFolder.newFolder("workspace"));
        IOException error = assertThrows(IOException.class, () ->
                JenkinsfileCheckout.assertInsideWorkspace(workspace, workspace.child("../outside")));
        assertThrows(IOException.class, () ->
                JenkinsfileCheckout.assertInsideWorkspace(workspace, workspace.child("../workspace-evil/Jenkinsfile")));
        org.junit.Assert.assertTrue(error.getMessage().contains("references a file that is not inside"));
    }
}
