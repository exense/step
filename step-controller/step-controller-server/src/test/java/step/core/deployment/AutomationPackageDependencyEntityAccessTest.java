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
package step.core.deployment;

import org.junit.Test;
import step.automation.packages.AutomationPackageEntity;
import step.core.plans.Plan;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

public class AutomationPackageDependencyEntityAccessTest {

    @Test
    public void theEntitiesOfADependencyAreReadOnly() {
        Plan dependencyPlan = new Plan();
        dependencyPlan.addCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_DEPENDENCY, true);

        ControllerServiceException e = assertThrows(ControllerServiceException.class,
            () -> AbstractStepServices.assertIsNotAutomationPackageDependencyEntity(dependencyPlan));
        assertEquals(403, e.getHttpErrorCode());
        assertEquals(ObjectHookInterceptor.ENTITY_ACCESS_DENIED, e.getErrorName());
    }

    @Test
    public void otherEntitiesAreNotConcerned() {
        Plan automationPackagePlan = new Plan();
        automationPackagePlan.addCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_ID, "6b1c06fa17ca6c27c6f73c48");
        AbstractStepServices.assertIsNotAutomationPackageDependencyEntity(automationPackagePlan);
        AbstractStepServices.assertIsNotAutomationPackageDependencyEntity(new Plan());
        AbstractStepServices.assertIsNotAutomationPackageDependencyEntity(null);
    }
}
