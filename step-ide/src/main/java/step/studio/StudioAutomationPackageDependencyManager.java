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

import org.bson.types.ObjectId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import step.automation.packages.AutomationPackage;
import step.automation.packages.AutomationPackageDependencyDeclaration;
import step.automation.packages.AutomationPackageDependencyDeployment;
import step.automation.packages.AutomationPackageManager;
import step.automation.packages.AutomationPackageUpdateParameterBuilder;
import step.automation.packages.yaml.AutomationPackageYamlFragmentManager;
import step.automation.packages.yaml.model.YamlAutomationPackageDependency;
import step.core.accessors.AbstractOrganizableObject;
import step.core.collections.AutomationPackageCollectionFactory;
import step.core.entities.EntityConstants;
import step.core.plans.Plan;
import step.functions.Function;
import step.parameter.Parameter;
import step.parameter.automation.AutomationPackageParameterJsonSchema;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Deploys the automation package dependencies of the package open in the Studio. There is one instance for the
 * Studio. It deploys the dependencies when a package is opened, and deletes them when the package is closed or
 * reopened, and when the Studio stops.
 * <p>
 * The dependencies are deployed by the main automation package manager of the Studio, like on a controller: the
 * services and tables of the controller find them, and the resources are resolved by the provider of the controller.
 * That manager keeps their plans, keywords and parameters apart from the ones of the open package (see
 * {@link AutomationPackageManager#createStudioAutomationPackageManager}). They are added read-only to the collections
 * of the open package.
 */
public class StudioAutomationPackageDependencyManager {

    private static final Logger logger = LoggerFactory.getLogger(StudioAutomationPackageDependencyManager.class);

    private final Supplier<AutomationPackageManager> mainManager;
    private List<StudioDependency> dependencies = List.of();

    /**
     * @param mainManager gives the main automation package manager of the Studio, which is created after this class
     */
    public StudioAutomationPackageDependencyManager(Supplier<AutomationPackageManager> mainManager) {
        this.mainManager = Objects.requireNonNull(mainManager, "mainManager must not be null");
    }

    /**
     * Deploys the dependencies declared by the open package, and adds their plans, keywords and parameters to its
     * collections, read-only. The dependencies of the package open before are deleted first.
     *
     * @param fragmentManager   the fragment manager of the open package, giving its declared dependencies
     * @param collectionFactory the collections of the open package
     * @return one warning per dependency that cannot be deployed. Empty if all are deployed
     */
    public synchronized List<String> deployDependencies(AutomationPackageYamlFragmentManager fragmentManager,
                                                        AutomationPackageCollectionFactory collectionFactory) {
        Objects.requireNonNull(fragmentManager, "fragmentManager must not be null");
        Objects.requireNonNull(collectionFactory, "collectionFactory must not be null");
        undeployDependencies();
        List<YamlAutomationPackageDependency> declared = fragmentManager.getDependencies();
        List<StudioDependency> results = new ArrayList<>();
        for (int index = 0; index < declared.size(); index++) {
            results.add(deployDependency(index, declared.get(index), collectionFactory));
        }
        dependencies = List.copyOf(results);
        return dependencies.stream()
            .filter(dependency -> dependency.error() != null)
            .map(dependency -> warning(dependency.displayReference(), dependency.error()))
            .toList();
    }

    /**
     * @return the dependencies declared by the open package, in declaration order, with the result of their deployment
     */
    public synchronized List<StudioDependency> getDependencies() {
        return dependencies;
    }

    /**
     * @return the ids (hex strings) of the deployed dependencies, in declaration order
     */
    public synchronized List<String> getDependencyIds() {
        return dependencies.stream().map(StudioDependency::automationPackageId).filter(Objects::nonNull).toList();
    }

    /**
     * Deletes the dependencies of the open package. Nothing happens if none are deployed
     */
    public synchronized void undeployDependencies() {
        List<String> deployedIds = getDependencyIds();
        dependencies = List.of();
        if (!deployedIds.isEmpty()) {
            // No automation package declares them: the main manager deletes them as unused
            mainManager.get().deleteUnusedDependencies(deployedIds);
        }
    }

    /**
     * Deploys one dependency, on its own: a failing dependency does not stop the others
     *
     * @return the declaration with the result of its deployment
     */
    private StudioDependency deployDependency(int index, YamlAutomationPackageDependency yamlDependency,
                                              AutomationPackageCollectionFactory collectionFactory) {
        AutomationPackageDependencyDeclaration declaration;
        try {
            declaration = yamlDependency.toDeclaration();
        } catch (IllegalArgumentException e) {
            return status(index, yamlDependency, yamlDependency.getPackageReference(), null, e.getMessage());
        }
        AutomationPackageManager manager = mainManager.get();
        AutomationPackageDependencyDeployment deployment = manager.deployDependencies(List.of(declaration),
            new AutomationPackageUpdateParameterBuilder().forLocalExecution().build()).getFirst();
        String displayReference = declaration.displayReference();
        if (deployment.isDeployed()) {
            ObjectId id = deployment.automationPackageId();
            addEntities(manager, collectionFactory, id, "From dependency " + displayReference);
            return status(index, yamlDependency, displayReference, manager.getAutomationPackageAccessor().get(id), null);
        } else {
            return status(index, yamlDependency, displayReference, null, deployment.error());
        }
    }

    private static StudioDependency status(int index, YamlAutomationPackageDependency yamlDependency, String displayReference,
                                           AutomationPackage deployed, String error) {
        return new StudioDependency(index, yamlDependency.getPackageReference(), yamlDependency.getLibraryReference(),
            yamlDependency.getProject(), displayReference, deployed == null ? null : deployed.getId().toHexString(),
            deployed == null ? null : deployed.getAttribute(AbstractOrganizableObject.NAME), error);
    }

    private static void addEntities(AutomationPackageManager manager, AutomationPackageCollectionFactory collectionFactory,
                                    ObjectId dependencyId, String reason) {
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
