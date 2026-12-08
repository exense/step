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
package step.automation.packages;

import org.bson.types.ObjectId;
import step.automation.packages.accessor.AutomationPackageAccessor;
import step.core.accessors.AbstractIdentifiableObject;
import step.core.collections.Filter;
import step.core.collections.Filters;
import step.core.collections.IndexField;
import step.core.collections.Order;
import step.core.entities.Entity;

import java.util.Map;
import java.util.Objects;

public class AutomationPackageEntity extends Entity<AutomationPackage, AutomationPackageAccessor> {

    public static final String AUTOMATION_PACKAGE_ID = "automationPackageId";
    public static final String AUTOMATION_PACKAGE_FILE_NAME = "automationPackageFileName";
    /**
     * Custom field set to {@code true} on the entities of an automation package dependency (plans, keywords,
     * parameters and resources), which hides them from the lists
     */
    public static final String AUTOMATION_PACKAGE_DEPENDENCY = "automationPackageDependency";

    public static final String entityName = "automationPackages";

    public AutomationPackageEntity(AutomationPackageAccessor accessor) {
        super(entityName, accessor, AutomationPackage.class);
    }

    public static Map<String, String> getAutomationPackageIdCriteria(ObjectId automationPackageId) {
        return getAutomationPackageIdCriteria(automationPackageId.toString());
    }

    /**
     * @param automationPackageId the id (hex string) of an automation package
     * @return the criteria selecting the entities of this automation package
     */
    public static Map<String, String> getAutomationPackageIdCriteria(String automationPackageId) {
        return Map.of(getAutomationPackageTrackingField(), Objects.requireNonNull(automationPackageId, "automationPackageId must not be null"));
    }

    public static String getAutomationPackageTrackingField() {
        return "customFields." + AutomationPackageEntity.AUTOMATION_PACKAGE_ID;
    }

    public static IndexField getIndexField() {
        return new IndexField(getAutomationPackageTrackingField(), Order.ASC, String.class);
    }

    /**
     * @return the field marking the entities of an automation package dependency
     */
    public static String getAutomationPackageDependencyTrackingField() {
        return "customFields." + AUTOMATION_PACKAGE_DEPENDENCY;
    }

    /**
     * @return a filter excluding the entities of automation package dependencies. It also matches the entities without
     * the marker, so that existing data needs no migration
     */
    public static Filter excludeDependencyEntitiesFilter() {
        return Filters.not(Filters.equals(getAutomationPackageDependencyTrackingField(), true));
    }

    /**
     * @param entity an entity, possibly {@code null}
     * @return true if the entity belongs to an automation package dependency
     */
    public static boolean isDependencyEntity(AbstractIdentifiableObject entity) {
        return entity != null && Boolean.TRUE.equals(entity.getCustomField(AUTOMATION_PACKAGE_DEPENDENCY));
    }

    /**
     * Detaches a copy of an entity from its automation package by removing the link and the dependency marker.
     *
     * @param entity the copied entity
     */
    public static void removeAutomationPackageLink(AbstractIdentifiableObject entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        Map<String, Object> customFields = entity.getCustomFields();
        if (customFields != null) {
            customFields.remove(AUTOMATION_PACKAGE_ID);
            customFields.remove(AUTOMATION_PACKAGE_DEPENDENCY);
        }
    }
}
