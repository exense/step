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
import step.automation.packages.accessor.AutomationPackageAccessor;
import step.automation.packages.accessor.AutomationPackageAccessorImpl;
import step.core.collections.inmemory.InMemoryCollection;
import step.core.execution.ExecutionContext;
import step.core.execution.ExecutionEngine;
import step.core.plugins.exceptions.PluginCriticalException;

import java.util.List;

import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class AutomationPackageExecutionPluginTest {

    @Test
    public void theLocksTakenBeforeALockTimeoutAreReleased() throws Exception {
        AutomationPackageLocks locks = new AutomationPackageLocks(0);
        AutomationPackageAccessor accessor = new AutomationPackageAccessorImpl(new InMemoryCollection<>());
        AutomationPackage consumer = new AutomationPackage();
        consumer.setAutomationPackageDependencyIds(List.of("available", "updated"));
        accessor.save(consumer);
        String consumerId = consumer.getId().toHexString();
        // Another thread updates the second dependency
        Thread update = new Thread(() -> locks.writeLock("updated"));
        update.start();
        update.join();
        AutomationPackageExecutionPlugin plugin = new AutomationPackageExecutionPlugin(locks, accessor, null, null, null);

        try (ExecutionContext executionContext = ExecutionEngine.builder().build().newExecutionContext()) {
            executionContext.getExecutionParameters().addCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_ID, consumerId);

            assertThrows(PluginCriticalException.class, () -> plugin.initializeExecutionContext(null, executionContext));
            // The engine does not finalize a context it could not initialize
        }

        // A write lock is only free once no read lock is held
        assertTrue(locks.tryWriteLock(consumerId));
        assertTrue(locks.tryWriteLock("available"));
    }
}
