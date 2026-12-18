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
import step.agents.provisioning.local.LocalAgentProvisioningConfiguration;
import step.automation.packages.AutomationPackageDirectoryArchiver;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Map;

public class DependencyLocalExecutionTest {

    private static final String SHARED_DESCRIPTOR = """
        version: 1.4.0
        name: shared
        keywords:
          - Composite:
              name: SharedKeyword
              plan:
                root:
                  testCase:
                    children:
                      - echo:
                          text: "shared keyword"
        plans:
          - name: SharedPlan
            root:
              testCase:
                children:
                  - echo:
                      text: "shared plan"
        """;

    private static final String CONSUMER_DESCRIPTOR = """
        version: 1.4.0
        name: consumer
        plans:
          - name: ConsumerPlan
            root:
              testCase:
                children:
                  - callKeyword:
                      keyword: "SharedKeyword"
                  - callPlan:
                      plan: "SharedPlan"
        dependencies:
          - package: %s
        """;

    @Rule
    public final TemporaryFolder workDirectory = new TemporaryFolder();

    @Test
    public void executesAPlanCallingALocalDependency() throws Exception {
        File workspace = workDirectory.newFolder("workspace");
        File sharedDirectory = writePackage(workspace, "shared", SHARED_DESCRIPTOR);
        File consumerDirectory = writePackage(workspace, "consumer", CONSUMER_DESCRIPTOR.formatted(sharedDirectory.getAbsolutePath()));
        // As the CLI does for a directory
        File archive = AutomationPackageDirectoryArchiver.pack(consumerDirectory);

        LocalAgentProvisioningConfiguration configuration = new LocalAgentProvisioningConfiguration()
            .setWorkDirectory(workDirectory.getRoot().toPath());
        try {
            // Fails the test if the plan fails: the handler reports plan failures by throwing
            new ApLocalExecuteCommandHandler()
                .execute(archive, null, null, null, null, null, Map.of(), configuration, LocalReports.DEFAULT_REPORTS,
                    new File(workDirectory.getRoot(), "reports"), false);
        } finally {
            Files.deleteIfExists(archive.toPath());
            Files.deleteIfExists(archive.getParentFile().toPath());
        }
    }

    private static File writePackage(File workspace, String name, String descriptor) throws IOException {
        File directory = new File(workspace, name);
        Files.createDirectories(directory.toPath());
        Files.writeString(new File(directory, "automation-package.yaml").toPath(), descriptor);
        return directory;
    }
}
