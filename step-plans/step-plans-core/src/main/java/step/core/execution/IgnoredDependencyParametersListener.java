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
 * Informs the user that the parameters of some dependencies are not available in an execution.
 * <p>
 * The parameters are selected once, at execution start: only the dependencies of the automation package of the
 * executed plan provide parameters. When the execution enters a plan or composite keyword of another automation
 * package, the parameters of its dependencies are therefore ignored, while their keywords and plans can be called.
 * Put in the execution context by the controller, which shows it as an execution notice. Without it, a warning is
 * logged.
 */
@FunctionalInterface
public interface IgnoredDependencyParametersListener {

    /**
     * Called at most once per automation package and execution.
     *
     * @param context               the execution context
     * @param automationPackageName the automation package entered by the execution
     * @param dependencyNames       its dependencies having parameters that are ignored
     */
    void onIgnoredDependencyParameters(ExecutionContext context, String automationPackageName, List<String> dependencyNames);
}
