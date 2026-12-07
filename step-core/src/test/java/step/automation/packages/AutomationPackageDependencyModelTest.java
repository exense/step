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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.bson.types.ObjectId;
import org.junit.Test;
import step.core.accessors.DefaultJacksonMapperProvider;
import step.core.collections.inmemory.InMemoryCollection;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class AutomationPackageDependencyModelTest {

    @Test
    public void dependencyInfo() {
        AutomationPackageDependencyInfo withLibrary = new AutomationPackageDependencyInfo("mvn:ch.exense:shared:1.2.0", "mvn:ch.exense:lib:1.0.0");
        assertEquals("mvn:ch.exense:shared:1.2.0", withLibrary.getPackageReference());
        assertEquals("mvn:ch.exense:lib:1.0.0", withLibrary.getLibraryReference());
        assertEquals(withLibrary, new AutomationPackageDependencyInfo("mvn:ch.exense:shared:1.2.0", "mvn:ch.exense:lib:1.0.0"));
        assertNotEquals(withLibrary, new AutomationPackageDependencyInfo("mvn:ch.exense:shared:1.2.0", null));

        assertThrows(NullPointerException.class, () -> new AutomationPackageDependencyInfo(null, null));
        assertThrows(IllegalArgumentException.class, () -> new AutomationPackageDependencyInfo(" ", null));
    }

    @Test
    public void dependencyIdsAreNeverNull() {
        AutomationPackage automationPackage = new AutomationPackage();
        assertEquals(List.of(), automationPackage.getDependencyAutomationPackageIds());
        automationPackage.setDependencyAutomationPackageIds(null);
        assertEquals(List.of(), automationPackage.getDependencyAutomationPackageIds());
        assertFalse(automationPackage.isDependency());
    }

    /**
     * The stored form is the one written to MongoDB and PostgreSQL
     */
    @Test
    public void storedForm() throws Exception {
        ObjectMapper mapper = DefaultJacksonMapperProvider.getObjectMapper();
        String dependencyId1 = new ObjectId().toHexString();
        String dependencyId2 = new ObjectId().toHexString();

        AutomationPackage consumer = new AutomationPackage();
        consumer.setDependencyAutomationPackageIds(List.of(dependencyId1, dependencyId2));
        JsonNode consumerJson = mapper.readTree(mapper.writeValueAsString(consumer));
        assertEquals(dependencyId2, consumerJson.get(AutomationPackage.DEPENDENCY_AUTOMATION_PACKAGE_IDS).get(1).asText());
        assertFalse(consumerJson.has("dependency"));
        AutomationPackage readConsumer = mapper.treeToValue(consumerJson, AutomationPackage.class);
        assertEquals(List.of(dependencyId1, dependencyId2), readConsumer.getDependencyAutomationPackageIds());
        assertFalse(readConsumer.isDependency());

        AutomationPackage dependency = new AutomationPackage();
        dependency.setDependencyInfo(new AutomationPackageDependencyInfo("mvn:ch.exense:shared:1.2.0", "mvn:ch.exense:lib:1.0.0"));
        JsonNode dependencyJson = mapper.readTree(mapper.writeValueAsString(dependency));
        assertEquals("mvn:ch.exense:shared:1.2.0", dependencyJson.at("/dependencyInfo/packageReference").asText());
        assertEquals("mvn:ch.exense:lib:1.0.0", dependencyJson.at("/dependencyInfo/libraryReference").asText());
        AutomationPackage readDependency = mapper.treeToValue(dependencyJson, AutomationPackage.class);
        assertTrue(readDependency.isDependency());
        assertEquals(dependency.getDependencyInfo(), readDependency.getDependencyInfo());
    }

    /**
     * Documents written before the dependencies existed have none of the new fields
     */
    @Test
    public void legacyStoredForm() throws Exception {
        AutomationPackage legacy = DefaultJacksonMapperProvider.getObjectMapper().readValue("{\"versionName\":\"1.0\"}", AutomationPackage.class);
        assertEquals(List.of(), legacy.getDependencyAutomationPackageIds());
        assertNull(legacy.getDependencyInfo());
        assertFalse(legacy.isDependency());
    }

    @Test
    public void dependencyMarker() {
        AutomationPackage marked = new AutomationPackage();
        marked.addCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_ID, "ap1");
        marked.addCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_DEPENDENCY, true);
        AutomationPackage notMarked = new AutomationPackage();
        notMarked.addCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_DEPENDENCY, false);
        AutomationPackage withoutCustomFields = new AutomationPackage();

        assertTrue(AutomationPackageEntity.isDependencyEntity(marked));
        assertFalse(AutomationPackageEntity.isDependencyEntity(notMarked));
        assertFalse(AutomationPackageEntity.isDependencyEntity(withoutCustomFields));
        assertFalse(AutomationPackageEntity.isDependencyEntity(null));

        InMemoryCollection<AutomationPackage> collection = new InMemoryCollection<>();
        List.of(marked, notMarked, withoutCustomFields).forEach(collection::save);
        Set<ObjectId> notDependencies = collection.find(AutomationPackageEntity.excludeDependencyEntitiesFilter(), null, null, null, 0)
            .map(AutomationPackage::getId).collect(Collectors.toSet());
        assertEquals(Set.of(notMarked.getId(), withoutCustomFields.getId()), notDependencies);

        AutomationPackageEntity.removeAutomationPackageLink(marked);
        assertNull(marked.getCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_ID));
        assertFalse(AutomationPackageEntity.isDependencyEntity(marked));
        AutomationPackageEntity.removeAutomationPackageLink(withoutCustomFields);
    }
}
