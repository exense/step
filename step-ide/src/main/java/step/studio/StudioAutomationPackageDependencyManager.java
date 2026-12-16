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

import org.apache.commons.io.FileUtils;
import org.bson.types.ObjectId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import step.attachments.FileResolver;
import step.automation.packages.AutomationPackageDependencyDeclaration;
import step.automation.packages.AutomationPackageDependencyDeployment;
import step.automation.packages.AutomationPackageManager;
import step.automation.packages.AutomationPackageResourceProvider;
import step.automation.packages.AutomationPackageUpdateParameterBuilder;
import step.automation.packages.yaml.AutomationPackageYamlFragmentManager;
import step.automation.packages.yaml.model.AutomationPackageDescriptorYaml;
import step.automation.packages.yaml.model.YamlAutomationPackageDependency;
import step.core.collections.AutomationPackageCollectionFactory;
import step.core.entities.EntityConstants;
import step.core.plans.Plan;
import step.functions.Function;
import step.parameter.Parameter;
import step.parameter.automation.AutomationPackageParameterJsonSchema;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Deploys the automation package dependencies of the package open in the Studio. There is one instance for the
 * Studio. It deploys the dependencies when a package is opened, and undeploys them when the package is closed or
 * reopened, and when the Studio stops.
 * <p>
 * The plans, keywords and parameters of the Studio are stored in the open package itself. So the dependencies are
 * deployed in an in-memory automation package manager of their own, created for each open package. Their entities
 * are then added read-only to the collections of the open package.
 */
public class StudioAutomationPackageDependencyManager {

    private static final Logger logger = LoggerFactory.getLogger(StudioAutomationPackageDependencyManager.class);

    private final Supplier<AutomationPackageManager> managerFactory;
    private AutomationPackageManager manager;
    private List<String> dependencyIds = List.of();
    private File resourceCacheRoot;
    private AutomationPackageResourceProvider resourceProvider;

    /**
     * @param managerFactory creates the in-memory manager in which the dependencies of an open package are deployed
     */
    public StudioAutomationPackageDependencyManager(Supplier<AutomationPackageManager> managerFactory) {
        this.managerFactory = Objects.requireNonNull(managerFactory, "managerFactory must not be null");
    }

    /**
     * Deploys the dependencies declared by the open package, and adds their plans, keywords and parameters to its
     * collections, read-only. The dependencies of the package open before are undeployed first.
     *
     * @param fragmentManager   the fragment manager of the open package, giving its declared dependencies
     * @param collectionFactory the collections of the open package
     * @return one warning per dependency that cannot be deployed. Empty if all are deployed
     */
    public synchronized List<String> deployDependencies(AutomationPackageYamlFragmentManager fragmentManager,
                                                        AutomationPackageCollectionFactory collectionFactory) throws IOException {
        Objects.requireNonNull(fragmentManager, "fragmentManager must not be null");
        Objects.requireNonNull(collectionFactory, "collectionFactory must not be null");
        undeployDependencies();
        List<String> warnings = new ArrayList<>();
        List<AutomationPackageDependencyDeclaration> declarations = readDeclarations(fragmentManager, warnings);
        if (declarations.isEmpty()) {
            return warnings;
        }

        manager = managerFactory.get();
        resourceCacheRoot = Files.createTempDirectory("step-studio-dependencies-").toFile();
        resourceProvider = createResourceProvider(manager, resourceCacheRoot);

        List<String> deployedIds = new ArrayList<>();
        List<AutomationPackageDependencyDeployment> deployments = manager.deployDependencies(declarations,
            new AutomationPackageUpdateParameterBuilder().forLocalExecution().build());
        for (AutomationPackageDependencyDeployment deployment : deployments) {
            String packageReference = deployment.declaration().displayReference();
            if (deployment.isDeployed()) {
                ObjectId id = deployment.automationPackageId();
                deployedIds.add(id.toHexString());
                addEntities(collectionFactory, id, "From dependency " + packageReference);
            } else {
                warnings.add(warning(packageReference, deployment.error()));
            }
        }
        dependencyIds = List.copyOf(deployedIds);
        return warnings;
    }

    /**
     * @return the ids (hex strings) of the deployed dependencies, in declaration order
     */
    public synchronized List<String> getDependencyIds() {
        return dependencyIds;
    }

    /**
     * @return true if the id is the one of a deployed dependency
     */
    public synchronized boolean isDependency(String automationPackageId) {
        return dependencyIds.contains(automationPackageId);
    }

    /**
     * Resolves the {@code apResource:} reference of an entity of a dependency.
     *
     * @param automationPackageId the id of the dependency, see {@link #isDependency(String)}
     * @param relativePath        the path in the dependency
     */
    public synchronized File resolveResource(String automationPackageId, String relativePath) {
        if (!isDependency(automationPackageId)) {
            throw new IllegalArgumentException("The automation package " + automationPackageId + " is not a dependency of the open package");
        }
        return resourceProvider.resolve(automationPackageId, relativePath);
    }

    /**
     * Undeploys the dependencies of the open package and deletes their temporary files. Nothing happens if none are
     * deployed
     */
    public synchronized void undeployDependencies() {
        dependencyIds = List.of();
        resourceProvider = null;
        if (manager != null) {
            manager.cleanup();
            manager = null;
        }
        if (resourceCacheRoot != null) {
            FileUtils.deleteQuietly(resourceCacheRoot);
            resourceCacheRoot = null;
        }
    }

    /**
     * The dependencies are not deployed in the main manager of the controller: their archives are in the resource
     * manager of the dependency manager, and their ids in its accessor. The provider of the controller finds neither.
     */
    private static AutomationPackageResourceProvider createResourceProvider(AutomationPackageManager dependencyManager, File cacheRoot) {
        return new AutomationPackageResourceProvider(cacheRoot, dependencyManager::getAutomationPackageAccessor,
            archiveReference -> new FileResolver(dependencyManager.getResourceManager()).resolve(archiveReference),
            file -> dependencyManager.getAutomationPackageReaderRegistry().getReaderForFile(file).createAutomationPackageArchive(file, null, null));
    }

    private List<AutomationPackageDependencyDeclaration> readDeclarations(AutomationPackageYamlFragmentManager fragmentManager, List<String> warnings) {
        List<AutomationPackageDependencyDeclaration> declarations = new ArrayList<>();
        if (fragmentManager.descriptorYaml instanceof AutomationPackageDescriptorYaml descriptor) {
            for (YamlAutomationPackageDependency yamlDependency : descriptor.getDependencies()) {
                try {
                    declarations.add(yamlDependency.toDeclaration());
                } catch (IllegalArgumentException e) {
                    warnings.add(warning(yamlDependency.getPackageReference(), e.getMessage()));
                }
            }
        }
        return declarations;
    }

    private void addEntities(AutomationPackageCollectionFactory collectionFactory, ObjectId dependencyId, String reason) {
        collectionFactory.addReadOnlyEntities(EntityConstants.plans, Plan.class, manager.getPackagePlans(dependencyId), reason);
        collectionFactory.addReadOnlyEntities(EntityConstants.functions, Function.class, manager.getPackageFunctions(dependencyId), reason);
        List<Parameter> parameters = manager.getPackageHookEntities(dependencyId, AutomationPackageParameterJsonSchema.FIELD_NAME_IN_AP)
            .stream().map(Parameter.class::cast).toList();
        collectionFactory.addReadOnlyEntities(Parameter.ENTITY_NAME, Parameter.class, parameters, reason);
    }

    private static String warning(String packageReference, String error) {
        String warning = "The automation package dependency '" + packageReference + "' cannot be deployed: " + error;
        logger.warn(warning);
        return warning;
    }
}
