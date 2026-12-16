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
package step.studio;

import ch.exense.commons.io.FileHelper;
import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import step.attachments.FileResolver;
import step.automation.packages.AbstractAutomationPackageManagerTest;
import step.automation.packages.AutomationPackageEntity;
import step.automation.packages.AutomationPackageHookRegistry;
import step.automation.packages.AutomationPackageManager;
import step.automation.packages.AutomationPackageReaderRegistry;
import step.automation.packages.AutomationPackageResourceProvider;
import step.automation.packages.JavaAutomationPackageArchive;
import step.automation.packages.JavaAutomationPackageReader;
import step.automation.packages.yaml.AutomationPackageReadOnlyEntityException;
import step.automation.packages.yaml.AutomationPackageYamlFragmentManager;
import step.core.accessors.AbstractOrganizableObject;
import step.core.collections.AutomationPackageCollectionFactory;
import step.core.collections.Collection;
import step.core.collections.Filters;
import step.core.entities.EntityConstants;
import step.core.objectenricher.ObjectHookRegistry;
import step.core.plans.Plan;
import step.functions.Function;
import step.parameter.Parameter;
import step.plugins.java.GeneralScriptFunction;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class StudioAutomationPackageDependencyManagerTest extends AbstractAutomationPackageManagerTest {

    private static final String DEPENDENCY_DESCRIPTOR = """
        version: 1.4.0
        name: %1$s
        keywords:
          - GeneralScript:
              name: %1$sScript
              scriptLanguage: javascript
              scriptFile: "scripts/sample.js"
        plans:
          - name: %1$sPlan
            root:
              testCase:
                children:
                  - echo:
                      text: "%1$s"
        parameters:
          - key: %1$sParam
            value: "%1$s"
        """;

    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    private StudioAutomationPackageDependencyManager dependencyManager;

    /**
     * The main manager of the Studio: the accessors of the base test stand for the collections of the open package
     */
    @Override
    protected AutomationPackageManager createManager(AutomationPackageHookRegistry automationPackageHookRegistry,
                                                     AutomationPackageReaderRegistry automationPackageReaderRegistry) {
        return AutomationPackageManager.createStudioAutomationPackageManager(automationPackageAccessor, functionTypeRegistry,
            resourceManager, automationPackageHookRegistry, automationPackageReaderRegistry, automationPackageLocks, null, -1,
            new ObjectHookRegistry());
    }

    @After
    public void undeployDependencies() {
        if (dependencyManager != null) {
            dependencyManager.undeployDependencies();
        }
    }

    @Test
    public void dependenciesAreDeployedAndShownReadOnly() throws Exception {
        manager.setLocalFileDependenciesAllowed(true);
        File directoryDependency = writeDependency("shared");
        File archiveDependency = new File(temporaryFolder.getRoot(), "other.zip");
        FileHelper.zip(writeDependency("other"), archiveDependency);
        File missing = new File(temporaryFolder.getRoot(), "missing");
        File opened = writePackage("opened", """
            version: 1.4.0
            name: opened
            plans:
              - name: OpenedPlan
                root:
                  testCase:
                    children:
                      - echo:
                          text: "opened"
            dependencies:
              - package: %s
              - package: %s
              - package: %s
            """.formatted(yamlPath(directoryDependency), yamlPath(archiveDependency), yamlPath(missing)));
        JavaAutomationPackageReader reader = (JavaAutomationPackageReader) manager.getAutomationPackageReaderRegistry()
            .<JavaAutomationPackageArchive>getReaderByType(JavaAutomationPackageArchive.TYPE);
        AutomationPackageYamlFragmentManager fragmentManager = reader.getAutomationPackageYamlFragmentManager(opened, resourceManager, false);
        AutomationPackageCollectionFactory collectionFactory = new AutomationPackageCollectionFactory(new Properties(), fragmentManager);
        dependencyManager = new StudioAutomationPackageDependencyManager(() -> manager);

        List<String> warnings = dependencyManager.deployDependencies(fragmentManager, collectionFactory);

        // The missing dependency is reported, the other ones are deployed in the automation packages of the controller
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0), warnings.get(0).startsWith("The automation package dependency '" + yamlPath(missing) + "' cannot be deployed:"));
        assertTrue(warnings.get(0), warnings.get(0).contains("does not exist"));
        assertEquals(2, dependencyManager.getDependencyIds().size());
        assertEquals(Set.copyOf(dependencyManager.getDependencyIds()),
            automationPackageAccessor.stream().map(automationPackage -> automationPackage.getId().toHexString()).collect(Collectors.toSet()));
        // The plans, keywords and parameters of the controller, i.e. of the open package, are not touched
        assertEquals(0, planAccessor.stream().count());
        assertEquals(0, functionAccessor.stream().count());
        assertEquals(0, parameterAccessor.stream().count());

        // The collections of the open package show the entities of the dependencies, read-only and marked
        Collection<Plan> plans = collectionFactory.getCollection(EntityConstants.plans, Plan.class);
        Collection<Function> functions = collectionFactory.getCollection(EntityConstants.functions, Function.class);
        Collection<Parameter> parameters = collectionFactory.getCollection(Parameter.ENTITY_NAME, Parameter.class);
        assertEquals(Set.of("OpenedPlan", "sharedPlan", "otherPlan"), names(plans));
        assertEquals(Set.of("sharedScript", "otherScript"), names(functions));
        assertEquals(Set.of("sharedParam", "otherParam"), parameters.find(Filters.empty(), null, null, null, 0)
            .map(Parameter::getKey).collect(Collectors.toSet()));

        Plan sharedPlan = find(plans, "sharedPlan");
        assertTrue(AutomationPackageEntity.isDependencyEntity(sharedPlan));
        assertTrue(AutomationPackageYamlFragmentManager.isReadOnly(sharedPlan));
        assertEquals("From dependency " + yamlPath(directoryDependency), sharedPlan.getCustomField(AutomationPackageYamlFragmentManager.CUSTOM_FIELD_READ_ONLY_REASON));
        assertThrows(AutomationPackageReadOnlyEntityException.class, () -> plans.save(sharedPlan));
        assertThrows(AutomationPackageReadOnlyEntityException.class, () -> plans.remove(Filters.id(sharedPlan.getId())));
        assertFalse(AutomationPackageYamlFragmentManager.isReadOnly(find(plans, "OpenedPlan")));

        // The resources of a dependency are resolved by the provider of the controller, in its own archive
        AutomationPackageResourceProvider controllerProvider = new AutomationPackageResourceProvider(temporaryFolder.newFolder("cache"),
            () -> automationPackageAccessor, archiveReference -> new FileResolver(resourceManager).resolve(archiveReference),
            file -> manager.getAutomationPackageReaderRegistry().getReaderForFile(file).createAutomationPackageArchive(file, null, null));
        for (String name : List.of("shared", "other")) {
            GeneralScriptFunction script = (GeneralScriptFunction) find(functions, name + "Script");
            String reference = script.getScriptFile().get();
            String dependencyId = FileResolver.extractApId(reference);
            assertTrue(dependencyManager.getDependencyIds().contains(dependencyId));
            File file = controllerProvider.resolve(dependencyId, FileResolver.extractApRelativePath(reference));
            assertEquals(name, Files.readString(file.toPath()));
        }

        // Undeploying deletes the dependencies
        dependencyManager.undeployDependencies();
        assertEquals(List.of(), dependencyManager.getDependencyIds());
        assertEquals(0, automationPackageAccessor.stream().count());
    }

    @Test
    public void packageWithoutDependencies() throws Exception {
        File opened = writePackage("opened", "version: 1.4.0\nname: opened\n");
        JavaAutomationPackageReader reader = (JavaAutomationPackageReader) manager.getAutomationPackageReaderRegistry()
            .<JavaAutomationPackageArchive>getReaderByType(JavaAutomationPackageArchive.TYPE);
        AutomationPackageYamlFragmentManager fragmentManager = reader.getAutomationPackageYamlFragmentManager(opened, resourceManager, false);
        dependencyManager = new StudioAutomationPackageDependencyManager(() -> {
            throw new AssertionError("No manager is created without dependencies");
        });

        assertEquals(List.of(), dependencyManager.deployDependencies(fragmentManager, new AutomationPackageCollectionFactory(new Properties(), fragmentManager)));
        assertEquals(List.of(), dependencyManager.getDependencyIds());
    }

    private File writeDependency(String name) throws IOException {
        File directory = writePackage(name, DEPENDENCY_DESCRIPTOR.formatted(name));
        File script = new File(directory, "scripts/sample.js");
        Files.createDirectories(script.getParentFile().toPath());
        Files.writeString(script.toPath(), name);
        return directory;
    }

    private File writePackage(String name, String descriptor) throws IOException {
        File directory = temporaryFolder.newFolder(name);
        Files.writeString(new File(directory, "automation-package.yaml").toPath(), descriptor);
        return directory;
    }

    private static String yamlPath(File file) {
        return file.getAbsolutePath().replace('\\', '/');
    }

    private static <T extends AbstractOrganizableObject> T find(Collection<T> collection, String name) {
        return collection.find(Filters.equals("attributes.name", name), null, null, null, 0).findFirst().orElseThrow();
    }

    private static Set<String> names(Collection<? extends AbstractOrganizableObject> collection) {
        return collection.find(Filters.empty(), null, null, null, 0)
            .map(o -> o.getAttribute(AbstractOrganizableObject.NAME)).collect(Collectors.toSet());
    }
}
