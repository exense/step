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

import org.junit.Test;
import step.core.accessors.AbstractIdentifiableObject;
import step.core.plans.Plan;
import step.parameter.Parameter;
import step.resources.Resource;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class AutomationPackageLinkEnricherTest {

    @Test
    public void linksTheEntitiesOfARegularPackage() {
        Plan plan = new Plan();
        new AutomationPackageLinkEnricher("ap1").accept(plan);

        assertEquals("ap1", plan.getCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_ID));
        assertNull(plan.getCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_DEPENDENCY));
        assertFalse(AutomationPackageEntity.isDependencyEntity(plan));
    }

    @Test
    public void marksTheEntitiesOfADependency() {
        AutomationPackageLinkEnricher enricher = new AutomationPackageLinkEnricher("dep1", true);
        Plan plan = new Plan();
        Parameter parameter = new Parameter();
        Resource resource = new Resource();
        enricher.accept(plan);
        enricher.accept(parameter);
        enricher.accept(resource);

        for (AbstractIdentifiableObject entity : List.of(plan, parameter, resource)) {
            assertEquals("dep1", entity.getCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_ID));
            assertTrue(AutomationPackageEntity.isDependencyEntity(entity));
        }
    }

    @Test
    public void requiresThePackageId() {
        assertThrows(NullPointerException.class, () -> new AutomationPackageLinkEnricher(null, true));
    }
}
