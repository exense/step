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
import step.core.maven.MavenArtifactIdentifier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class AutomationPackageDependencyDeclarationTest {

    @Test
    public void parseMavenCoordinates() {
        assertEquals(new MavenArtifactIdentifier("ch.exense", "shared", "1.2.0", null, null), maven("mvn:ch.exense:shared:1.2.0"));
        assertEquals(new MavenArtifactIdentifier("ch.exense", "shared", "1.2.0", "jar-with-dependencies", null),
            maven("mvn:ch.exense:shared:1.2.0:jar-with-dependencies"));
        assertEquals(new MavenArtifactIdentifier("ch.exense", "shared", "1.2.0", "tests", "zip"), maven("mvn:ch.exense:shared:1.2.0:tests:zip"));
        // An empty classifier with a type, as in the CLI
        assertEquals(new MavenArtifactIdentifier("ch.exense", "shared", "1.2.0", null, "dll"), maven("mvn:ch.exense:shared:1.2.0::dll"));
        // Surrounding spaces are ignored
        assertEquals(new MavenArtifactIdentifier("ch.exense", "shared", "1.2.0", null, null), maven("  mvn:ch.exense:shared:1.2.0 "));
    }

    @Test
    public void parseInvalidMavenCoordinates() {
        assertInvalid("mvn:ch.exense:shared", "Expected format");
        assertInvalid("mvn:ch.exense:shared:1.0:a:b:c", "Expected format");
        assertInvalid("mvn:ch.exense::1.0", "are required");
        assertInvalid("mvn::shared:1.0", "are required");
        assertInvalid("mvn:ch.exense:shared:", "are required");
        assertInvalid("mvn:ch.exense:shared:1.0:tests:", "type must not be empty");
    }

    @Test
    public void parseLocalPath() {
        assertEquals(new AutomationPackageDependencySource.LocalFile("../shared-keywords"),
            AutomationPackageDependencySource.parse("../shared-keywords"));
        assertEquals(new AutomationPackageDependencySource.LocalFile("C:\\aps\\shared.jar"),
            AutomationPackageDependencySource.parse("C:\\aps\\shared.jar"));
    }

    @Test
    public void parseRejectsEmptyAndManagedLibraries() {
        assertInvalid(null, "must not be empty");
        assertInvalid("  ", "must not be empty");
        assertInvalid("managed:MY_LIBRARY", "Managed libraries are not supported");
    }

    @Test
    public void declarationChecksItsSources() {
        AutomationPackageDependencyDeclaration declaration = new AutomationPackageDependencyDeclaration(
            "mvn:ch.exense:shared:1.2.0", "mvn:ch.exense:shared-lib:1.0.0", "Common");
        assertTrue(declaration.packageSource() instanceof AutomationPackageDependencySource.Maven);
        assertTrue(declaration.librarySource().orElseThrow() instanceof AutomationPackageDependencySource.Maven);

        AutomationPackageDependencyDeclaration withoutLibrary = new AutomationPackageDependencyDeclaration("../shared", null, null);
        assertFalse(withoutLibrary.librarySource().isPresent());

        assertThrows(IllegalArgumentException.class, () -> new AutomationPackageDependencyDeclaration(null, null, null));
        assertThrows(IllegalArgumentException.class, () -> new AutomationPackageDependencyDeclaration("mvn:ch.exense:shared", null, null));
        assertThrows(IllegalArgumentException.class, () -> new AutomationPackageDependencyDeclaration("../shared", "managed:LIB", null));
        assertThrows(IllegalArgumentException.class, () -> new AutomationPackageDependencyDeclaration("../shared", null, " "));
    }

    @Test
    public void validateForDeploymentRejectsSnapshots() {
        new AutomationPackageDependencyDeclaration("mvn:ch.exense:shared:1.2.0", "mvn:ch.exense:lib:1.0.0", null)
            .validateForDeployment(false);

        IllegalArgumentException packageError = assertThrows(IllegalArgumentException.class, () ->
            new AutomationPackageDependencyDeclaration("mvn:ch.exense:shared:1.2.0-SNAPSHOT", null, null).validateForDeployment(true));
        assertTrue(packageError.getMessage(), packageError.getMessage().contains("The package of the automation package dependency"));
        assertTrue(packageError.getMessage(), packageError.getMessage().contains("SNAPSHOT"));

        IllegalArgumentException libraryError = assertThrows(IllegalArgumentException.class, () ->
            new AutomationPackageDependencyDeclaration("mvn:ch.exense:shared:1.2.0", "mvn:ch.exense:lib:1.0.0-SNAPSHOT", null)
                .validateForDeployment(true));
        assertTrue(libraryError.getMessage(), libraryError.getMessage().contains("The library of the automation package dependency"));
    }

    @Test
    public void validateForDeploymentRejectsLocalPathsWhenNotAllowed() {
        new AutomationPackageDependencyDeclaration("../shared", "../lib.jar", null).validateForDeployment(true);

        IllegalArgumentException packageError = assertThrows(IllegalArgumentException.class, () ->
            new AutomationPackageDependencyDeclaration("../shared", null, null).validateForDeployment(false));
        assertTrue(packageError.getMessage(), packageError.getMessage().contains("Local paths are only supported"));

        IllegalArgumentException libraryError = assertThrows(IllegalArgumentException.class, () ->
            new AutomationPackageDependencyDeclaration("mvn:ch.exense:shared:1.2.0", "../lib.jar", null).validateForDeployment(false));
        assertTrue(libraryError.getMessage(), libraryError.getMessage().contains("The library of the automation package dependency"));
    }

    private static MavenArtifactIdentifier maven(String value) {
        return ((AutomationPackageDependencySource.Maven) AutomationPackageDependencySource.parse(value)).artifact();
    }

    private static void assertInvalid(String value, String expectedMessagePart) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> AutomationPackageDependencySource.parse(value));
        assertTrue(e.getMessage(), e.getMessage().contains(expectedMessagePart));
    }
}
