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
package step.automation.packages.accessor;

import org.bson.types.ObjectId;
import org.junit.Before;
import org.junit.Test;
import step.automation.packages.AutomationPackage;
import step.automation.packages.AutomationPackageDependencyInfo;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

/**
 * The layered accessor exists for the {@code apResource:} resolver: during an isolated execution a
 * globally deployed keyword may be executed, and its {@code apResource:} reference names a package
 * that lives in the global layer, not the isolated one. So resolution has to see both layers, while
 * writes must stay in the isolated one.
 */
public class LayeredAutomationPackageAccessorTest {

    private InMemoryAutomationPackageAccessorImpl isolated;
    private InMemoryAutomationPackageAccessorImpl global;

    private AutomationPackage isolatedPackage;
    private AutomationPackage globalPackage;

    private LayeredAutomationPackageAccessor accessor;

    @Before
    public void setUp() {
        isolated = new InMemoryAutomationPackageAccessorImpl();
        global = new InMemoryAutomationPackageAccessorImpl();

        isolatedPackage = save(isolated, "resource:isolatedArchive", "resource:isolatedLibrary");
        globalPackage = save(global, "resource:globalArchive", "resource:globalLibrary");

        accessor = new LayeredAutomationPackageAccessor(List.of(isolated, global));
    }

    private static AutomationPackage save(AutomationPackageAccessor accessor, String archiveResource,
                                          String libraryResource) {
        AutomationPackage automationPackage = new AutomationPackage();
        automationPackage.setAutomationPackageResource(archiveResource);
        automationPackage.setAutomationPackageLibraryResource(libraryResource);
        return accessor.save(automationPackage);
    }

    /**
     * The reason the class exists: an {@code apResource:<apId>:} reference must resolve whichever
     * layer its package was deployed to.
     */
    @Test
    public void resolvesAPackageOfEitherLayerById() {
        assertNotNull(accessor.get(isolatedPackage.getId()));
        assertNotNull(accessor.get(globalPackage.getId()));
        assertNull(accessor.get(new ObjectId()));
    }

    @Test
    public void findsByAutomationPackageResourceInEitherLayer() {
        assertEquals(List.of(isolatedPackage.getId()), ids(accessor.findByAutomationPackageResource("resource:isolatedArchive")));
        assertEquals(List.of(globalPackage.getId()), ids(accessor.findByAutomationPackageResource("resource:globalArchive")));
        assertEquals(List.of(), ids(accessor.findByAutomationPackageResource("resource:unknown")));
    }

    @Test
    public void findsByLibraryResourceInEitherLayer() {
        assertEquals(List.of(isolatedPackage.getId()), ids(accessor.findByLibraryResource("resource:isolatedLibrary")));
        assertEquals(List.of(globalPackage.getId()), ids(accessor.findByLibraryResource("resource:globalLibrary")));
        assertEquals(List.of(), ids(accessor.findByLibraryResource("resource:unknown")));
    }

    /**
     * Both finders merge the layers rather than stopping at the first hit, isolated layer first. No
     * deduplication: two packages sharing a resource are two distinct results.
     */
    @Test
    public void mergesTheLayersIsolatedFirst() {
        AutomationPackage isolatedShared = save(isolated, "resource:sharedArchive", "resource:sharedLibrary");
        AutomationPackage globalShared = save(global, "resource:sharedArchive", "resource:sharedLibrary");

        assertEquals(List.of(isolatedShared.getId(), globalShared.getId()),
            ids(accessor.findByAutomationPackageResource("resource:sharedArchive")));
        assertEquals(List.of(isolatedShared.getId(), globalShared.getId()),
            ids(accessor.findByLibraryResource("resource:sharedLibrary")));
    }

    /**
     * A write during an isolated execution must not reach the global accessor.
     */
    @Test
    public void savesIntoTheFirstLayerOnly() {
        AutomationPackage saved = save(accessor, "resource:newArchive", null);

        assertNotNull(isolated.get(saved.getId()));
        assertNull(global.get(saved.getId()));
    }

    @Test
    public void findsNothingWhenEmpty() {
        LayeredAutomationPackageAccessor empty =
            new LayeredAutomationPackageAccessor(List.of(new InMemoryAutomationPackageAccessorImpl()));

        assertEquals(List.of(), ids(empty.findByAutomationPackageResource("resource:isolatedArchive")));
        assertEquals(List.of(), ids(empty.findByLibraryResource("resource:sharedLibrary")));
        assertEquals(List.of(), ids(empty.findDependencies(new AutomationPackageDependencyInfo("mvn:ch.exense:shared:1.2.0", null))));
        assertEquals(List.of(), ids(empty.findConsumersOfDependency(new ObjectId())));
    }

    /**
     * During an isolated execution, the dependencies are deployed in the isolated layer and found there
     */
    @Test
    public void findsDependenciesAndTheirConsumersInEitherLayer() {
        AutomationPackageDependencyInfo shared = new AutomationPackageDependencyInfo("mvn:ch.exense:shared:1.2.0", null);
        AutomationPackageDependencyInfo sharedWithLibrary = new AutomationPackageDependencyInfo("mvn:ch.exense:shared:1.2.0", "mvn:ch.exense:lib:1.0.0");
        AutomationPackageDependencyInfo otherVersion = new AutomationPackageDependencyInfo("mvn:ch.exense:shared:2.0.0", null);

        AutomationPackage isolatedShared = saveDependency(isolated, shared);
        AutomationPackage globalShared = saveDependency(global, shared);
        AutomationPackage globalSharedWithLibrary = saveDependency(global, sharedWithLibrary);
        AutomationPackage globalOtherVersion = saveDependency(global, otherVersion);

        AutomationPackage isolatedConsumer = saveConsumer(isolated, isolatedShared, globalOtherVersion);
        AutomationPackage globalConsumer = saveConsumer(global, globalShared);

        // The library is part of the identity: a dependency without library only matches the packages without library
        assertEquals(List.of(isolatedShared.getId(), globalShared.getId()), ids(accessor.findDependencies(shared)));
        assertEquals(List.of(globalSharedWithLibrary.getId()), ids(accessor.findDependencies(sharedWithLibrary)));
        assertEquals(List.of(globalOtherVersion.getId()), ids(accessor.findDependencies(otherVersion)));
        assertEquals(List.of(), ids(accessor.findDependencies(new AutomationPackageDependencyInfo("mvn:ch.exense:shared:3.0.0", null))));

        assertEquals(List.of(isolatedConsumer.getId()), ids(accessor.findConsumersOfDependency(isolatedShared.getId())));
        assertEquals(List.of(globalConsumer.getId()), ids(accessor.findConsumersOfDependency(globalShared.getId())));
        assertEquals(List.of(isolatedConsumer.getId()), ids(accessor.findConsumersOfDependency(globalOtherVersion.getId())));
        assertEquals(List.of(), ids(accessor.findConsumersOfDependency(globalSharedWithLibrary.getId())));
    }

    private static AutomationPackage saveDependency(AutomationPackageAccessor accessor, AutomationPackageDependencyInfo dependencyInfo) {
        AutomationPackage dependency = new AutomationPackage();
        dependency.setDependencyInfo(dependencyInfo);
        return accessor.save(dependency);
    }

    private static AutomationPackage saveConsumer(AutomationPackageAccessor accessor, AutomationPackage... dependencies) {
        AutomationPackage consumer = new AutomationPackage();
        consumer.setAutomationPackageDependencyIds(Arrays.stream(dependencies).map(d -> d.getId().toHexString()).toList());
        return accessor.save(consumer);
    }

    private static List<ObjectId> ids(List<AutomationPackage> automationPackages) {
        return automationPackages.stream().map(AutomationPackage::getId).collect(Collectors.toList());
    }
}
