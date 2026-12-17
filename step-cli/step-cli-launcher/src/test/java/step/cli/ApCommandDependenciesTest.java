/*******************************************************************************
 * Copyright (C) 2026, exense GmbH
 *
 * This file is part of STEP
 *
 * STEP is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * STEP is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with STEP.  If not, see <http://www.gnu.org/licenses/>.
 ******************************************************************************/
package step.cli;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import step.automation.packages.AutomationPackageDirectoryArchiver;
import step.cli.ApCommand.AbstractApCommand;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class ApCommandDependenciesTest {

    private static final String DESCRIPTOR = """
        version: 1.4.0
        name: consumer
        dependencies:
          - package: %s
        """;

    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void baseDirectory() throws IOException {
        File directory = temporaryFolder.newFolder("ap");
        File archive = temporaryFolder.newFile("ap.zip");

        assertEquals(new File("").getAbsoluteFile(), AbstractApCommand.getBaseDirectory(null));
        assertEquals(directory, AbstractApCommand.getBaseDirectory(directory.getPath()));
        assertEquals(temporaryFolder.getRoot(), AbstractApCommand.getBaseDirectory(archive.getPath()));
    }

    @Test
    public void localDependenciesAreRejectedForRemoteUse() throws IOException {
        File localArchive = archive("local", DESCRIPTOR.formatted("../shared"));
        StepCliExecutionException exception = assertThrows(StepCliExecutionException.class,
            () -> AbstractApCommand.rejectLocalFileDependencies(localArchive));
        assertTrue(exception.getMessage(), exception.getMessage().contains("is a local path"));
        assertTrue(exception.getMessage(), exception.getMessage().endsWith("Local paths require a local execution (--local)"));

        // A descriptor file given directly is checked too
        File descriptor = new File(temporaryFolder.newFolder("descriptor"), "automation-package.yaml");
        Files.writeString(descriptor.toPath(), DESCRIPTOR.formatted("../shared"));
        assertThrows(StepCliExecutionException.class, () -> AbstractApCommand.rejectLocalFileDependencies(descriptor));
    }

    @Test
    public void otherPackagesAreAccepted() throws IOException {
        AbstractApCommand.rejectLocalFileDependencies(archive("maven", DESCRIPTOR.formatted("mvn:ch.exense.test:shared:1.0.0")));
        AbstractApCommand.rejectLocalFileDependencies(archive("none", "version: 1.4.0\nname: none\n"));

        // The controller reads the files that are not zip archives, and rejects local paths itself
        File notAnArchive = temporaryFolder.newFile("package.dll");
        Files.writeString(notAnArchive.toPath(), "not an archive");
        AbstractApCommand.rejectLocalFileDependencies(notAnArchive);
    }

    private File archive(String name, String descriptor) throws IOException {
        File directory = temporaryFolder.newFolder(name);
        Files.writeString(new File(directory, "automation-package.yaml").toPath(), descriptor);
        return AutomationPackageDirectoryArchiver.pack(directory);
    }
}
