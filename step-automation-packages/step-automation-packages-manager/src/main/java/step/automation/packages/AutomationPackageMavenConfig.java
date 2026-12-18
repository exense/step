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
package step.automation.packages;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.time.Duration;
import java.util.Objects;

public class AutomationPackageMavenConfig {

    private static final String EMPTY_SETTINGS = "<settings/>";

    private String mavenSettingsXml;
    private File localFileRepository;
    private Duration maxAge;
    private Duration cleanupFrequency;
    private boolean commandLineDefaults;

    public AutomationPackageMavenConfig(String mavenSettingsXml, File localFileRepository, Duration maxAge, Duration cleanupFrequency) {
        this.mavenSettingsXml = mavenSettingsXml;
        this.localFileRepository = localFileRepository;
        this.maxAge = maxAge;
        this.cleanupFrequency = cleanupFrequency;
    }

    public String getMavenSettingsXml() {
        return mavenSettingsXml;
    }

    public void setMavenSettingsXml(String mavenSettingsXml) {
        this.mavenSettingsXml = mavenSettingsXml;
    }

    public File getLocalFileRepository() {
        return localFileRepository;
    }

    public void setLocalFileRepository(File localFileRepository) {
        this.localFileRepository = localFileRepository;
    }

    public Duration getMaxAge() {
        return maxAge;
    }

    public void setMaxAge(Duration maxAge) {
        this.maxAge = maxAge;
    }

    public Duration getCleanupFrequency() {
        return cleanupFrequency;
    }

    public void setCleanupFrequency(Duration cleanupFrequency) {
        this.cleanupFrequency = cleanupFrequency;
    }

    /**
     * @return true if the settings are read like the Maven command line does (see {@link #ofUserMavenSetup(File)})
     */
    public boolean isCommandLineDefaults() {
        return commandLineDefaults;
    }

    public void setCommandLineDefaults(boolean commandLineDefaults) {
        this.commandLineDefaults = commandLineDefaults;
    }

    /**
     * Returns the Maven configuration of a user who runs automation packages locally (CLI, JUnit runners). It uses
     * {@code .m2/settings.xml} of the user's home directory, or empty settings if the file does not exist, and
     * {@code .m2/repository}. The settings are read like the Maven command line does: Maven Central is the default
     * repository, and the {@code localRepository} of the settings replaces {@code .m2/repository}. The local
     * repository of the user is never cleaned up.
     *
     * @param userHome the home directory of the user
     * @return the configuration
     * @throws UncheckedIOException if the settings file exists but cannot be read
     */
    public static AutomationPackageMavenConfig ofUserMavenSetup(File userHome) {
        Objects.requireNonNull(userHome, "userHome must not be null");
        File m2Directory = new File(userHome, ".m2");
        File settingsFile = new File(m2Directory, "settings.xml");
        String settingsXml;
        if (settingsFile.isFile()) {
            try {
                settingsXml = Files.readString(settingsFile.toPath());
            } catch (IOException e) {
                throw new UncheckedIOException("Unable to read the Maven settings " + settingsFile.getAbsolutePath(), e);
            }
        } else {
            settingsXml = EMPTY_SETTINGS;
        }
        AutomationPackageMavenConfig config = new AutomationPackageMavenConfig(settingsXml, new File(m2Directory, "repository"), null, null);
        config.setCommandLineDefaults(true);
        return config;
    }

    /**
     * @return a provider of the configuration of the user running this JVM (see {@link #ofUserMavenSetup(File)}). It
     * reads the settings again at each call, so that changes apply without restart
     */
    public static ConfigProvider userMavenSetupProvider() {
        return () -> ofUserMavenSetup(new File(System.getProperty("user.home")));
    }

    public interface ConfigProvider {
        AutomationPackageMavenConfig getConfig();
    }
}
