/*
 * ******************************************************************************
 *  * Copyright (C) 2020, exense GmbH
 *  *
 *  * This file is part of STEP
 *  *
 *  * STEP is free software: you can redistribute it and/or modify
 *  * it under the terms of the GNU Affero General Public License as published by
 *  * the Free Software Foundation, either version 3 of the License, or
 *  * (at your option) any later version.
 *  *
 *  * STEP is distributed in the hope that it will be useful,
 *  * but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  * GNU Affero General Public License for more details.
 *  *
 *  * You should have received a copy of the GNU Affero General Public License
 *  * along with STEP.  If not, see <http://www.gnu.org/licenses/>.
 *  *****************************************************************************
 */
package step.automation.packages.accessor;

import org.bson.types.ObjectId;
import step.automation.packages.AutomationPackage;
import step.automation.packages.AutomationPackageDependencyInfo;
import step.core.accessors.AbstractAccessor;
import step.core.collections.Collection;
import step.core.collections.Filter;
import step.core.collections.Filters;

import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

public class AbstractAutomationPackageAccessor extends AbstractAccessor<AutomationPackage> implements AutomationPackageAccessor {
    public AbstractAutomationPackageAccessor(Collection<AutomationPackage> collectionDriver) {
        super(collectionDriver);
    }

    @Override
    public List<AutomationPackage> findByAutomationPackageResource(String resourceString) {
        return collectionDriver.find(Filters.equals("automationPackageResource", resourceString), null, null, null, 0).collect(Collectors.toList());

    }

    @Override
    public List<AutomationPackage> findByLibraryResource(String resourceString) {
        return collectionDriver.find(Filters.equals("automationPackageLibraryResource", resourceString), null, null, null, 0).collect(Collectors.toList());
    }

    @Override
    public List<AutomationPackage> findDependencies(AutomationPackageDependencyInfo dependencyInfo) {
        Objects.requireNonNull(dependencyInfo, "dependencyInfo must not be null");
        String prefix = AutomationPackage.DEPENDENCY_INFO + ".";
        // A dependency without library only matches the automation package dependencies without library
        Filter filter = Filters.and(List.of(
            Filters.equals(prefix + AutomationPackageDependencyInfo.PACKAGE_REFERENCE, dependencyInfo.getPackageReference()),
            Filters.equals(prefix + AutomationPackageDependencyInfo.LIBRARY_REFERENCE, dependencyInfo.getLibraryReference())));
        return collectionDriver.find(filter, null, null, null, 0).collect(Collectors.toList());
    }

    @Override
    public List<AutomationPackage> findConsumersOfDependency(ObjectId automationPackageDependencyId) {
        Objects.requireNonNull(automationPackageDependencyId, "automationPackageDependencyId must not be null");
        return collectionDriver.find(Filters.includes(AutomationPackage.AUTOMATION_PACKAGE_DEPENDENCY_IDS, automationPackageDependencyId.toHexString()),
            null, null, null, 0).collect(Collectors.toList());
    }
}
