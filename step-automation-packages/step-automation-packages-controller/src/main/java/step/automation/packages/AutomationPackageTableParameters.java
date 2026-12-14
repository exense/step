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

import org.bson.types.ObjectId;
import step.automation.packages.accessor.AutomationPackageAccessor;
import step.core.accessors.AbstractIdentifiableObject;
import step.core.collections.Filter;
import step.core.collections.Filters;
import step.framework.server.tables.service.TableParameters;

import java.util.ArrayList;
import java.util.List;

/**
 * Table parameters of the automation package table. Without them, the table hides the automation package
 * dependencies. With {@link #isIncludeDependencies()}, it shows all of them. With {@link #getAutomationPackageId()},
 * it shows the ones declared by this automation package.
 */
public class AutomationPackageTableParameters extends TableParameters {

    private boolean includeDependencies;
    private String automationPackageId;

    public boolean isIncludeDependencies() {
        return includeDependencies;
    }

    public void setIncludeDependencies(boolean includeDependencies) {
        this.includeDependencies = includeDependencies;
    }

    /**
     * @return the automation package whose dependencies are shown, e.g. the one of the plan being edited. Ignored with
     * {@link #isIncludeDependencies()}
     */
    public String getAutomationPackageId() {
        return automationPackageId;
    }

    public void setAutomationPackageId(String automationPackageId) {
        this.automationPackageId = automationPackageId;
    }

    /**
     * @param tableParameters           the parameters of a request on the automation package table, possibly
     *                                  {@code null}
     * @param automationPackageAccessor to find the dependencies of {@link #getAutomationPackageId()}
     * @return the filter hiding the automation package dependencies the parameters do not include
     */
    public static Filter getTableFilter(TableParameters tableParameters, AutomationPackageAccessor automationPackageAccessor) {
        Filter withoutDependencies = Filters.equals(AutomationPackage.DEPENDENCY_INFO, (String) null);
        if (!(tableParameters instanceof AutomationPackageTableParameters parameters)) {
            return withoutDependencies;
        } else if (parameters.isIncludeDependencies()) {
            return Filters.empty();
        } else {
            List<String> dependencyIds = getDependencyIds(parameters.getAutomationPackageId(), automationPackageAccessor);
            if (dependencyIds.isEmpty()) {
                return withoutDependencies;
            } else {
                return Filters.or(List.of(withoutDependencies,
                    Filters.in(AbstractIdentifiableObject.ID, new ArrayList<>(dependencyIds))));
            }
        }
    }

    private static List<String> getDependencyIds(String automationPackageId, AutomationPackageAccessor automationPackageAccessor) {
        // The id comes from the client: an invalid one names no automation package
        if (automationPackageId == null || !ObjectId.isValid(automationPackageId)) {
            return List.of();
        }
        AutomationPackage automationPackage = automationPackageAccessor.get(automationPackageId);
        if (automationPackage == null) {
            return List.of();
        } else {
            return automationPackage.getAutomationPackageDependencyIds();
        }
    }
}
