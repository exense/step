/*
 * ******************************************************************************
 *  * Copyright (C) 2020, exense GmbH
 *  *
 *  * This file is part of STEP
 *  *
 *  * STEP is free software: you can redistribute it and/or modify
 *  * it under the terms of the GNU Affero General Public License as published by
 *  * the Free Software Foundation, either version 3 of the License, or
 *  * (at your option) any later version.
 *  *
 *  * STEP is distributed in the hope that it will be useful,
 *  * but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  * GNU Affero General Public License for more details.
 *  *
 *  * You should have received a copy of the GNU Affero General Public License
 *  * along with STEP.  If not, see <http://www.gnu.org/licenses/>.
 *  *****************************************************************************
 */

package step.core.maven;

import org.junit.Assert;
import org.junit.Test;

import java.util.List;

public class MavenArtifactIdentifierTest {

    @Test
    public void testFromShortString() {
        // test without classifier and type
        MavenArtifactIdentifier parsed = MavenArtifactIdentifier.fromShortString("mvn:myGroupId:myArtifactId:1.0.0-SNAPSHOT");
        Assert.assertEquals("myGroupId", parsed.getGroupId());
        Assert.assertEquals("myArtifactId", parsed.getArtifactId());
        Assert.assertEquals("1.0.0-SNAPSHOT", parsed.getVersion());
        Assert.assertNull(parsed.getType());
        Assert.assertNull(parsed.getClassifier());

        // test with classifier and type
        parsed = MavenArtifactIdentifier.fromShortString("mvn:myGroupId:myArtifactId:1.0.0-SNAPSHOT:tests:jar");
        Assert.assertEquals("myGroupId", parsed.getGroupId());
        Assert.assertEquals("myArtifactId", parsed.getArtifactId());
        Assert.assertEquals("1.0.0-SNAPSHOT", parsed.getVersion());
        Assert.assertEquals("jar", parsed.getType());
        Assert.assertEquals("tests", parsed.getClassifier());
    }

    @Test
    public void testFromShortStringWithEmptyOrSpacedParts() {
        Assert.assertEquals(new MavenArtifactIdentifier("g", "a", "1.0", "tests", null), MavenArtifactIdentifier.fromShortString("mvn:g:a:1.0:tests"));
        Assert.assertEquals(new MavenArtifactIdentifier("g", "a", "1.0", null, "dll"), MavenArtifactIdentifier.fromShortString("mvn:g:a:1.0::dll"));
        Assert.assertEquals(new MavenArtifactIdentifier("g", "a", "1.0", null, null), MavenArtifactIdentifier.fromShortString("mvn:g:a:1.0:"));
        Assert.assertEquals(new MavenArtifactIdentifier("g", "a", "1.0", "tests", null), MavenArtifactIdentifier.fromShortString("mvn:g:a:1.0:tests:"));
        Assert.assertEquals(new MavenArtifactIdentifier("g", "a", "1.0", "tests", "zip"), MavenArtifactIdentifier.fromShortString("mvn: g : a : 1.0 : tests : zip "));
    }

    @Test
    public void testFromShortStringRejectsInvalidCoordinates() {
        assertInvalid("g:a:1.0", "Invalid maven identifier");
        assertInvalid(null, "Invalid maven identifier");
        assertInvalid("mvn:g:a", "Expected format");
        assertInvalid("mvn:g:a:1.0:c:t:extra", "Expected format");
        assertInvalid("mvn:g::1.0", "are required");
        assertInvalid("mvn::a:1.0", "are required");
        assertInvalid("mvn:g:a:", "are required");
        assertInvalid("mvn:g:a: ", "are required");
    }

    /**
     * Resource names hold the short form written by {@link MavenArtifactIdentifier#toShortString()} and are parsed back
     */
    @Test
    public void testShortStringRoundTrip() {
        for (MavenArtifactIdentifier identifier : List.of(
            new MavenArtifactIdentifier("g", "a", "1.0", null, null),
            new MavenArtifactIdentifier("g", "a", "1.0", "tests", null),
            new MavenArtifactIdentifier("g", "a", "1.0", null, "dll"),
            new MavenArtifactIdentifier("g", "a", "1.0", "tests", "zip"))) {
            String shortString = identifier.toShortString();
            Assert.assertEquals(shortString, MavenArtifactIdentifier.fromShortString(shortString).toShortString());
        }
        // Empty classifier and type are written as 'mvn:g:a:1.0::' and read as absent
        String withEmptyParts = new MavenArtifactIdentifier("g", "a", "1.0", "", "").toShortString();
        Assert.assertEquals("mvn:g:a:1.0::", withEmptyParts);
        Assert.assertEquals(new MavenArtifactIdentifier("g", "a", "1.0", null, null), MavenArtifactIdentifier.fromShortString(withEmptyParts));
    }

    private static void assertInvalid(String shortString, String expectedMessagePart) {
        IllegalArgumentException e = Assert.assertThrows(IllegalArgumentException.class, () -> MavenArtifactIdentifier.fromShortString(shortString));
        Assert.assertTrue(e.getMessage(), e.getMessage().contains(expectedMessagePart));
    }

    @Test
    public void testToStringRepresentation() {
        // test without classifier and type
        MavenArtifactIdentifier mai = new MavenArtifactIdentifier("myGroupId", "myArtifactId", "1.0.0-SNAPSHOT", null, null);
        String stringRepresentation = mai.toStringRepresentation();
        Assert.assertEquals("mvn:myGroupId:myArtifactId:1.0.0-SNAPSHOT", stringRepresentation);

        // test with classifier and type
        mai = new MavenArtifactIdentifier("myGroupId", "myArtifactId", "1.0.0-SNAPSHOT", "tests", "jar");
        stringRepresentation = mai.toStringRepresentation();

        Assert.assertEquals("mvn:myGroupId:myArtifactId:1.0.0-SNAPSHOT:tests:jar", stringRepresentation);
    }
}
