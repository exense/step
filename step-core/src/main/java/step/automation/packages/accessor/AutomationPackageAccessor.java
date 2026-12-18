/*******************************************************************************
 * Copyright (C) 2020, exense GmbH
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
package step.automation.packages.accessor;

import org.bson.types.ObjectId;
import step.automation.packages.AutomationPackage;
import step.automation.packages.AutomationPackageDependencyInfo;
import step.core.accessors.Accessor;

import java.util.List;

public interface AutomationPackageAccessor extends Accessor<AutomationPackage> {
    List<AutomationPackage> findByAutomationPackageResource(String resourceString);

    List<AutomationPackage> findByLibraryResource(String resourceString);

    /**
     * Not scoped: the caller selects the one of the target project.
     *
     * @param dependencyInfo the identity of a dependency (package and library)
     * @return the automation package dependencies with this identity, in all projects
     */
    List<AutomationPackage> findDependencies(AutomationPackageDependencyInfo dependencyInfo);

    /**
     * Not scoped, since the consumers of a dependency of a global project live in several projects.
     *
     * @param automationPackageDependencyId the id of an automation package dependency
     * @return the automation packages whose {@link AutomationPackage#getAutomationPackageDependencyIds()} contain it,
     * in all projects
     */
    List<AutomationPackage> findConsumersOfDependency(ObjectId automationPackageDependencyId);
}
