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

import ch.exense.commons.app.Configuration;

import java.util.Objects;

/**
 * Configuration keys of the automation packages shared by several modules.
 */
public class AutomationPackageConfiguration {

    /**
     * True to let a controller running locally, such as the one of Step Studio, use the user's Maven setup and local
     * dependency files. The dependency entities are then also shown in the lists.
     */
    public static final String CONFIGURATION_KEY_ENABLE_LOCAL_FEATURES = "automation.packages.local.features.enabled";

    private AutomationPackageConfiguration() {
    }

    public static boolean isLocalFeaturesEnabled(Configuration configuration) {
        Objects.requireNonNull(configuration, "configuration must not be null");
        return configuration.getPropertyAsBoolean(CONFIGURATION_KEY_ENABLE_LOCAL_FEATURES, false);
    }
}
