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
package step.automation.packages;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Provides the parameters to reuse or deploy the dependencies of an automation package.
 * <p>
 * The default implementation uses the access parameters of the automation package declaring the dependency and
 * ignores the project given for the dependencies: the open source edition has no projects, and isolated executions
 * deploy everything in memory. The enterprise edition replaces it on the main manager to deploy dependencies in global projects.
 */
public interface AutomationPackageDependencyParametersProvider {

    /**
     * @param projectName        the project given for the dependencies of the automation package (deployment parameter
     *                           {@code dependenciesProjectName}), {@code null} for the project of the automation package
     * @param consumerParameters the access parameters of the deployment of the automation package declaring it
     * @return the parameters to reuse or deploy the dependency
     * @throws AutomationPackageManagerException if the project cannot be used
     */
    AutomationPackageDependencyParameters getParameters(String projectName, AutomationPackageAccessParameters consumerParameters);

    AutomationPackageDependencyParametersProvider DEFAULT = new AutomationPackageDependencyParametersProvider() {

        private static final Logger logger = LoggerFactory.getLogger(AutomationPackageDependencyParametersProvider.class);

        @Override
        public AutomationPackageDependencyParameters getParameters(String projectName, AutomationPackageAccessParameters consumerParameters) {
            if (projectName != null) {
                logger.warn("The project '{}' given for the automation package dependencies is ignored: the dependency is deployed with the automation package declaring it.", projectName);
            }
            return new AutomationPackageDependencyParameters(consumerParameters.enricher, consumerParameters.objectPredicate,
                consumerParameters.writeAccessValidator, consumerParameters.actorUser, consumerParameters.objectPredicate, () -> {
            });
        }
    };
}
