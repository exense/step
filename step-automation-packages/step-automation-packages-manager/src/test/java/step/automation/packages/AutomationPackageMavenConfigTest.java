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

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class AutomationPackageMavenConfigTest {

    @Rule
    public final TemporaryFolder userHome = new TemporaryFolder();

    @Test
    public void userMavenSetup() throws IOException {
        File repository = new File(userHome.getRoot(), ".m2/repository");

        // Without settings file: empty settings
        AutomationPackageMavenConfig withoutSettings = AutomationPackageMavenConfig.ofUserMavenSetup(userHome.getRoot());
        assertEquals("<settings/>", withoutSettings.getMavenSettingsXml());
        assertEquals(repository, withoutSettings.getLocalFileRepository());
        assertTrue(withoutSettings.isCommandLineDefaults());
        // The local repository of the user is never cleaned up
        assertNull(withoutSettings.getMaxAge());
        assertNull(withoutSettings.getCleanupFrequency());

        String settings = "<settings><offline>true</offline></settings>";
        Files.createDirectories(repository.toPath());
        Files.writeString(new File(userHome.getRoot(), ".m2/settings.xml").toPath(), settings);
        AutomationPackageMavenConfig withSettings = AutomationPackageMavenConfig.ofUserMavenSetup(userHome.getRoot());
        assertEquals(settings, withSettings.getMavenSettingsXml());
        assertEquals(repository, withSettings.getLocalFileRepository());
    }
}
