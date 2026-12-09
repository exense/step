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
package step.core.execution;

import org.bson.types.ObjectId;
import org.junit.Test;
import step.automation.packages.AutomationPackage;
import step.automation.packages.accessor.AutomationPackageAccessor;
import step.core.AbstractContext;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public class ExecutionContextBindingsTest {

    @Test
    public void withAutomationPackage() {
        String ap1 = new ObjectId().toHexString();
        String dependency = new ObjectId().toHexString();
        AutomationPackage automationPackage = new AutomationPackage();
        automationPackage.setAutomationPackageDependencyIds(List.of(dependency));
        // Only get(String) is used
        AutomationPackageAccessor accessor = (AutomationPackageAccessor) Proxy.newProxyInstance(getClass().getClassLoader(),
            new Class<?>[]{AutomationPackageAccessor.class},
            (proxy, method, args) -> method.getName().equals("get") && ap1.equals(args[0]) ? automationPackage : null);

        Map<String, Object> bindings = Map.of("user", "tester");
        Map<String, Object> result = ExecutionContextBindings.withAutomationPackage(bindings, ap1, accessor);
        assertEquals(ap1, result.get(ExecutionContextBindings.BINDING_AP));
        assertEquals(List.of(dependency), result.get(ExecutionContextBindings.BINDING_AP_DEPENDENCIES));
        assertEquals("tester", result.get("user"));
        assertEquals(Map.of("user", "tester"), bindings);
        assertEquals(ap1, ExecutionContextBindings.withAutomationPackage(null, ap1, accessor).get(ExecutionContextBindings.BINDING_AP));

        // No automation package to add: the given bindings are returned
        assertSame(bindings, ExecutionContextBindings.withAutomationPackage(bindings, null, accessor));
        assertSame(bindings, ExecutionContextBindings.withAutomationPackage(bindings, ap1, null));
        assertSame(bindings, ExecutionContextBindings.withAutomationPackage(bindings, new ObjectId().toHexString(), accessor));
        assertSame(bindings, ExecutionContextBindings.withAutomationPackage(bindings, "not an id", accessor));
        assertNull(ExecutionContextBindings.withAutomationPackage(null, null, accessor));

        // Default dependencies apply to bindings that name no automation package
        String defaultDependency = new ObjectId().toHexString();
        DefaultAutomationPackageDependenciesProvider defaults = () -> List.of(defaultDependency);
        assertEquals(List.of(defaultDependency), ExecutionContextBindings.withDefaultDependencies(bindings, defaults)
            .get(ExecutionContextBindings.BINDING_AP_DEPENDENCIES));
        assertEquals("tester", ExecutionContextBindings.withDefaultDependencies(bindings, defaults).get("user"));
        assertSame(result, ExecutionContextBindings.withDefaultDependencies(result, defaults));
        assertSame(bindings, ExecutionContextBindings.withDefaultDependencies(bindings, null));

        // The context gives the accessor and the default dependencies
        AbstractContext context = new AbstractContext() {
        };
        context.put(AutomationPackageAccessor.class, accessor);
        context.put(DefaultAutomationPackageDependenciesProvider.class, defaults);
        assertEquals(List.of(dependency), ExecutionContextBindings.forLookup(bindings, ap1, context)
            .get(ExecutionContextBindings.BINDING_AP_DEPENDENCIES));
        assertEquals(List.of(defaultDependency), ExecutionContextBindings.forLookup(bindings, null, context)
            .get(ExecutionContextBindings.BINDING_AP_DEPENDENCIES));
        assertEquals(List.of(defaultDependency), ExecutionContextBindings.forCallsOf(new AutomationPackage(), context)
            .get(ExecutionContextBindings.BINDING_AP_DEPENDENCIES));
    }
}
