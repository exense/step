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
import org.junit.Before;
import org.junit.Test;
import org.mockito.Mockito;
import step.automation.packages.AutomationPackage;
import step.automation.packages.AutomationPackageConfiguration;
import step.automation.packages.AutomationPackageDependencyInfo;
import step.automation.packages.AutomationPackageEntity;
import step.automation.packages.accessor.AutomationPackageAccessor;
import step.core.GlobalContext;
import step.core.GlobalContextBuilder;
import step.core.accessors.AbstractOrganizableObject;
import step.core.collections.Filter;
import step.core.collections.inmemory.InMemoryCollection;
import step.core.plans.Plan;
import step.framework.server.tables.service.TableParameters;

import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;

public class AutomationPackageDependencyTableFilterTest {

    private static final String AP1 = new ObjectId().toHexString();
    private static final String DEPENDENCY_A = new ObjectId().toHexString();
    private static final String DEPENDENCY_B = new ObjectId().toHexString();

    private final InMemoryCollection<Plan> plans = new InMemoryCollection<>();
    private AutomationPackageDependencyTableFilter filter;

    @Before
    public void before() {
        AutomationPackageAccessor accessor = Mockito.mock(AutomationPackageAccessor.class);
        Mockito.when(accessor.get(AP1)).thenReturn(automationPackage(AP1, null, DEPENDENCY_A));
        Mockito.when(accessor.get(DEPENDENCY_A)).thenReturn(automationPackage(DEPENDENCY_A, new AutomationPackageDependencyInfo("mvn:g:a:1", null)));
        filter = new AutomationPackageDependencyTableFilter(() -> accessor);

        savePlan("manual", null, false);
        savePlan("ofAp1", AP1, false);
        savePlan("ofDependencyA", DEPENDENCY_A, true);
        savePlan("ofDependencyB", DEPENDENCY_B, true);
    }

    @Test
    public void dependencyEntitiesAreHiddenByDefault() {
        assertEquals(Set.of("manual", "ofAp1"), find(null));
        assertEquals(Set.of("manual", "ofAp1"), find(new ActivableEntitiesTableParameters()));
        assertEquals(Set.of("manual", "ofAp1"), find(scoped(null)));
    }

    @Test
    public void thePackageOfTheEditedPlanSeesItsDependencies() {
        assertEquals(Set.of("manual", "ofAp1", "ofDependencyA"), find(scoped(AP1)));
    }

    @Test
    public void aDependencySeesItsOwnEntities() {
        assertEquals(Set.of("manual", "ofAp1", "ofDependencyA"), find(scoped(DEPENDENCY_A)));
    }

    @Test
    public void unknownOrInvalidPackagesSeeNoDependency() {
        assertEquals(Set.of("manual", "ofAp1"), find(scoped(new ObjectId().toHexString())));
        assertEquals(Set.of("manual", "ofAp1"), find(scoped("not an id")));
    }

    @Test
    public void withoutAccessorNoDependencyIsVisible() {
        AutomationPackageDependencyTableFilter withoutAccessor = new AutomationPackageDependencyTableFilter(() -> null);
        assertEquals(Set.of("manual", "ofAp1"), plans.find(withoutAccessor.apply(scoped(AP1)), null, null, null, 0)
            .map(p -> p.getAttribute(AbstractOrganizableObject.NAME)).collect(Collectors.toSet()));
    }

    @Test
    public void localFeaturesShowTheDependencyEntities() throws Exception {
        GlobalContext context = GlobalContextBuilder.createGlobalContext();
        assertEquals(Set.of("manual", "ofAp1"), find(AutomationPackageDependencyTableFilter.create(context), null));

        context.getConfiguration().putProperty(AutomationPackageConfiguration.CONFIGURATION_KEY_ENABLE_LOCAL_FEATURES, "true");
        assertEquals(Set.of("manual", "ofAp1", "ofDependencyA", "ofDependencyB"), find(AutomationPackageDependencyTableFilter.create(context), null));
    }

    private Set<String> find(Function<TableParameters, Filter> tableFilter, TableParameters tableParameters) {
        return plans.find(tableFilter.apply(tableParameters), null, null, null, 0)
            .map(p -> p.getAttribute(AbstractOrganizableObject.NAME)).collect(Collectors.toSet());
    }

    private Set<String> find(TableParameters tableParameters) {
        return plans.find(filter.apply(tableParameters), null, null, null, 0)
            .map(p -> p.getAttribute(AbstractOrganizableObject.NAME)).collect(Collectors.toSet());
    }

    private static AutomationPackageScopedTableParameters scoped(String automationPackageId) {
        AutomationPackageScopedTableParameters parameters = new AutomationPackageScopedTableParameters();
        parameters.setAutomationPackageId(automationPackageId);
        return parameters;
    }

    private void savePlan(String name, String automationPackageId, boolean dependency) {
        Plan plan = new Plan();
        plan.addAttribute(AbstractOrganizableObject.NAME, name);
        if (automationPackageId != null) {
            plan.addCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_ID, automationPackageId);
        }
        if (dependency) {
            plan.addCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_DEPENDENCY, true);
        }
        plans.save(plan);
    }

    private static AutomationPackage automationPackage(String id, AutomationPackageDependencyInfo dependencyInfo, String... dependencyIds) {
        AutomationPackage automationPackage = new AutomationPackage();
        automationPackage.setId(new ObjectId(id));
        automationPackage.setDependencyInfo(dependencyInfo);
        automationPackage.setAutomationPackageDependencyIds(List.of(dependencyIds));
        return automationPackage;
    }
}
