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
package step.artefacts.handlers;

import org.junit.Test;
import step.automation.packages.AutomationPackageEntity;
import step.core.accessors.AbstractOrganizableObject;
import step.core.execution.ExecutionContextBindings;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;

public class LocatorHelperTest {

    @Test
    public void onlyTheDependenciesOfTheCurrentAutomationPackageAreSelected() {
        AbstractOrganizableObject declared = dependencyEntity("declared");
        AbstractOrganizableObject undeclared = dependencyEntity("undeclared");
        AbstractOrganizableObject withoutAutomationPackage = dependencyEntity(null);
        Map<String, Object> bindings = Map.of(ExecutionContextBindings.BINDING_AP, "current",
            ExecutionContextBindings.BINDING_AP_DEPENDENCIES, List.of("declared"));

        List<AbstractOrganizableObject> selected = LocatorHelper.prioritizeAndFilterApEntities(
            List.of(withoutAutomationPackage, undeclared, declared), bindings, false);

        assertEquals(List.of(declared), selected);
    }

    private static AbstractOrganizableObject dependencyEntity(String automationPackageId) {
        AbstractOrganizableObject entity = new AbstractOrganizableObject();
        if (automationPackageId != null) {
            entity.addCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_ID, automationPackageId);
        }
        entity.addCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_DEPENDENCY, true);
        return entity;
    }
}
