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
package step.automation.packages.yaml;

import org.junit.Test;
import step.automation.packages.AutomationPackageDependencyDeclaration;
import step.automation.packages.AutomationPackageReadingException;
import step.automation.packages.deserialization.AutomationPackageSerializationRegistry;
import step.automation.packages.yaml.model.AutomationPackageDescriptorYaml;
import step.automation.packages.yaml.model.YamlAutomationPackageDependency;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class AutomationPackageDescriptorDependenciesTest {

    private final AutomationPackageDescriptorReader reader = new AutomationPackageDescriptorReader(
        YamlAutomationPackageVersions.ACTUAL_JSON_SCHEMA_PATH, new AutomationPackageSerializationRegistry());

    @Test
    public void dependenciesAreRead() throws Exception {
        AutomationPackageDescriptorYaml descriptor = readDescriptor("""
            version: 1.4.0
            name: my-tests
            dependencies:
              - package: mvn:ch.exense.examples:shared-keywords:1.2.0
                library: mvn:ch.exense.examples:shared-libs:1.0.0
                project: Common
              - package: ../local-keywords
            """);

        List<YamlAutomationPackageDependency> dependencies = descriptor.getDependencies();
        assertEquals(2, dependencies.size());
        assertEquals(new AutomationPackageDependencyDeclaration("mvn:ch.exense.examples:shared-keywords:1.2.0",
            "mvn:ch.exense.examples:shared-libs:1.0.0", "Common"), dependencies.get(0).toDeclaration());
        YamlAutomationPackageDependency local = dependencies.get(1);
        assertEquals("../local-keywords", local.getPackageReference());
        assertNull(local.getLibraryReference());
        assertNull(local.getProject());
    }

    @Test
    public void aMavenSnippetIsRead() throws Exception {
        AutomationPackageDescriptorYaml descriptor = readDescriptor("""
            version: 1.4.0
            name: my-tests
            dependencies:
              - package: |
                  <dependency>
                      <groupId>ch.exense.examples</groupId>
                      <artifactId>shared-keywords</artifactId>
                      <version>1.2.0</version>
                  </dependency>
            """);

        AutomationPackageDependencyDeclaration declaration = descriptor.getDependencies().get(0).toDeclaration();
        assertEquals("mvn:ch.exense.examples:shared-keywords:1.2.0", declaration.displayReference());
    }

    @Test
    public void descriptorWithoutDependencies() throws Exception {
        AutomationPackageDescriptorYaml descriptor = readDescriptor("""
            version: 1.4.0
            name: my-tests
            """);
        assertTrue(descriptor.getDependencies().isEmpty());
    }

    @Test
    public void schemaRequiresThePackage() {
        assertReadingFails("""
            version: 1.4.0
            name: my-tests
            dependencies:
              - library: mvn:ch.exense.examples:shared-libs:1.0.0
            """, "package");
    }

    @Test
    public void schemaRejectsUnknownFields() {
        assertReadingFails("""
            version: 1.4.0
            name: my-tests
            dependencies:
              - package: mvn:ch.exense.examples:shared-keywords:1.2.0
                version: 1.2.0
            """, "version");
    }

    @Test
    public void fragmentCannotDeclareDependencies() {
        String fragment = """
            dependencies:
              - package: mvn:ch.exense.examples:shared-keywords:1.2.0
            """;
        AutomationPackageReadingException e = assertThrows(AutomationPackageReadingException.class, () -> {
            try (InputStream is = toStream(fragment)) {
                reader.readAutomationPackageFragment(is, "fragment.yml", "my-tests", null);
            }
        });
        assertTrue(e.getMessage(), e.getMessage().contains("Dependencies can only be declared in the main descriptor"));
    }

    @Test
    public void addedDependencyIsWrittenBack() throws Exception {
        AutomationPackageDescriptorYaml descriptor = readDescriptor("""
            version: 1.4.0
            name: my-tests
            """);

        YamlAutomationPackageDependency dependency = new YamlAutomationPackageDependency(descriptor.getPatchingContext());
        dependency.setPackageReference("mvn:ch.exense.examples:shared-keywords:1.2.0");
        dependency.setProject("Common");
        descriptor.getDependencies().add(dependency);

        String yaml = descriptor.getPatchingContext().getCurrentYaml();
        AutomationPackageDescriptorYaml reread = readDescriptor(yaml);
        assertEquals(1, reread.getDependencies().size());
        assertEquals(new AutomationPackageDependencyDeclaration("mvn:ch.exense.examples:shared-keywords:1.2.0", null, "Common"),
            reread.getDependencies().get(0).toDeclaration());
    }

    private AutomationPackageDescriptorYaml readDescriptor(String yaml) throws AutomationPackageReadingException, IOException {
        try (InputStream is = toStream(yaml)) {
            return reader.readAutomationPackageDescriptor(is, "automation-package.yaml", "my-tests");
        }
    }

    private void assertReadingFails(String yaml, String expectedMessagePart) {
        AutomationPackageReadingException e = assertThrows(AutomationPackageReadingException.class, () -> readDescriptor(yaml));
        assertTrue(e.getMessage(), e.getMessage().contains(expectedMessagePart));
    }

    private static InputStream toStream(String yaml) {
        return new ByteArrayInputStream(yaml.getBytes(StandardCharsets.UTF_8));
    }
}
