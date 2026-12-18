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

import step.core.accessors.AbstractIdentifiableObject;
import step.core.objectenricher.EnricheableObject;
import step.core.objectenricher.ObjectEnricher;

import java.util.Objects;

/**
 * Links the entities of an automation package to it, and marks them if the package is a dependency of other
 * automation packages.
 */
public class AutomationPackageLinkEnricher implements ObjectEnricher {

    private final String automationPackageId;
    private final boolean dependency;

    public AutomationPackageLinkEnricher(String automationPackageId) {
        this(automationPackageId, false);
    }

    /**
     * @param automationPackageId the id of the automation package
     * @param dependency          true if the automation package is a dependency: its entities then get the
     *                            {@link AutomationPackageEntity#AUTOMATION_PACKAGE_DEPENDENCY} marker
     */
    public AutomationPackageLinkEnricher(String automationPackageId, boolean dependency) {
        this.automationPackageId = Objects.requireNonNull(automationPackageId, "automationPackageId must not be null");
        this.dependency = dependency;
    }

    @Override
    public void accept(EnricheableObject enricheableObject) {
        if (enricheableObject instanceof AbstractIdentifiableObject entity) {
            entity.addCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_ID, automationPackageId);
            if (dependency) {
                entity.addCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_DEPENDENCY, true);
            }
        }
    }
}
