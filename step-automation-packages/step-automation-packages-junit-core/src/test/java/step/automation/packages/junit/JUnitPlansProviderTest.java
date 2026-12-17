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
package step.automation.packages.junit;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class JUnitPlansProviderTest {

    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void descriptorDirectoryIsTheFirstClassPathEntryWithADescriptor() throws IOException {
        File classes = temporaryFolder.newFolder("classes");
        File testClasses = temporaryFolder.newFolder("test-classes");
        Files.writeString(new File(testClasses, "automation-package.yml").toPath(), "name: test");
        File otherTestClasses = temporaryFolder.newFolder("other-test-classes");
        Files.writeString(new File(otherTestClasses, "automation-package.yaml").toPath(), "name: other");
        File jarWithDescriptor = jar("with-descriptor.jar", "automation-package.yaml");
        File jarWithoutDescriptor = jar("without-descriptor.jar", "some/Class.class");

        assertEquals(testClasses, JUnitPlansProvider.getDescriptorDirectory(classPath(classes, jarWithoutDescriptor, testClasses, otherTestClasses)));
        // A descriptor in a jar has no directory, and hides the next ones as in the archive built from the class path
        assertNull(JUnitPlansProvider.getDescriptorDirectory(classPath(classes, jarWithDescriptor, testClasses)));
        assertNull(JUnitPlansProvider.getDescriptorDirectory(classPath(classes, jarWithoutDescriptor)));
        assertNull(JUnitPlansProvider.getDescriptorDirectory(""));
    }

    private File jar(String name, String entryName) throws IOException {
        File jar = new File(temporaryFolder.getRoot(), name);
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jar.toPath()))) {
            zip.putNextEntry(new ZipEntry(entryName));
            zip.write("content".getBytes());
            zip.closeEntry();
        }
        return jar;
    }

    private static String classPath(File... entries) {
        StringBuilder classPath = new StringBuilder();
        for (File entry : entries) {
            if (classPath.length() > 0) {
                classPath.append(File.pathSeparator);
            }
            classPath.append(entry.getAbsolutePath());
        }
        return classPath.toString();
    }
}
