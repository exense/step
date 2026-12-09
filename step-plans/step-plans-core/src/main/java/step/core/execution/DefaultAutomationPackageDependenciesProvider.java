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

import java.util.List;

/**
 * Gives the automation package dependencies used by the lookups that name no automation package. Step Studio
 * registers one in the context: there, the opened automation package has no id, but its dependencies are deployed.
 */
@FunctionalInterface
public interface DefaultAutomationPackageDependenciesProvider {

    /**
     * @return the ids (hex strings) of the automation package dependencies, in declaration order
     */
    List<String> getDependencyIds();
}
