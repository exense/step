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
package step.core.table;

import org.bson.types.ObjectId;
import step.automation.packages.AutomationPackage;
import step.automation.packages.AutomationPackageConfiguration;
import step.automation.packages.AutomationPackageEntity;
import step.automation.packages.accessor.AutomationPackageAccessor;
import step.core.collections.Filter;
import step.core.GlobalContext;
import step.core.collections.Filters;
import step.framework.server.tables.service.TableParameters;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Table filter that hides the entities of automation package dependencies (plans, keywords, parameters, resources).
 * <p>
 * The table parameters can name an automation package with {@link AutomationPackageScopedTableParameters}. Then the
 * table also shows the entities of this automation package's dependencies. If the named automation package is itself
 * a dependency, the table shows its entities.
 */
public class AutomationPackageDependencyTableFilter implements Function<TableParameters, Filter> {

    private final Supplier<AutomationPackageAccessor> accessorSupplier;

    /**
     * @param accessorSupplier gives the automation package accessor at each request, {@code null} if there is none. The
     *                         automation package plugin may register it after the table
     */
    public AutomationPackageDependencyTableFilter(Supplier<AutomationPackageAccessor> accessorSupplier) {
        this.accessorSupplier = Objects.requireNonNull(accessorSupplier, "accessorSupplier must not be null");
    }

    /**
     * @return the table filter of the controller. When the local features are enabled (Step Studio), no filter: the
     * lists show the dependency entities
     * @see AutomationPackageConfiguration#CONFIGURATION_KEY_ENABLE_LOCAL_FEATURES
     */
    public static Function<TableParameters, Filter> create(GlobalContext context) {
        Objects.requireNonNull(context, "context must not be null");
        if (AutomationPackageConfiguration.isLocalFeaturesEnabled(context.getConfiguration())) {
            return tableParameters -> Filters.empty();
        } else {
            return new AutomationPackageDependencyTableFilter(() -> context.get(AutomationPackageAccessor.class));
        }
    }

    @Override
    public Filter apply(TableParameters tableParameters) {
        Filter withoutDependencyEntities = AutomationPackageEntity.excludeDependencyEntitiesFilter();
        List<String> allowedDependencyIds = getAllowedDependencyIds(tableParameters);
        if (allowedDependencyIds.isEmpty()) {
            return withoutDependencyEntities;
        } else {
            return Filters.or(List.of(withoutDependencyEntities,
                Filters.in(AutomationPackageEntity.getAutomationPackageTrackingField(), new ArrayList<>(allowedDependencyIds))));
        }
    }

    private List<String> getAllowedDependencyIds(TableParameters tableParameters) {
        if (!(tableParameters instanceof AutomationPackageScopedTableParameters scopedParameters)) {
            return List.of();
        }
        String automationPackageId = scopedParameters.getAutomationPackageId();
        AutomationPackageAccessor accessor = accessorSupplier.get();
        // The id comes from the client: an invalid one names no automation package
        if (automationPackageId == null || !ObjectId.isValid(automationPackageId) || accessor == null) {
            return List.of();
        }
        AutomationPackage automationPackage = accessor.get(automationPackageId);
        if (automationPackage == null) {
            return List.of();
        }
        if (automationPackage.isDependency()) {
            // Dependencies declare no dependencies of their own
            return List.of(automationPackageId);
        } else {
            return automationPackage.getAutomationPackageDependencyIds();
        }
    }
}
