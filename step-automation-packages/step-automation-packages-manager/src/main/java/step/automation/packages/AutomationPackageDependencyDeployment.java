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

import org.bson.types.ObjectId;

import java.util.Objects;

/**
 * The result of the deployment of one automation package dependency, see
 * {@link AutomationPackageManager#deployDependencies}.
 *
 * @param declaration         the declaration of the dependency
 * @param automationPackageId the id of the deployed automation package dependency, {@code null} if the deployment failed
 * @param error               why the deployment failed, {@code null} if it succeeded
 */
public record AutomationPackageDependencyDeployment(AutomationPackageDependencyDeclaration declaration, ObjectId automationPackageId,
                                                    String error) {

    public AutomationPackageDependencyDeployment {
        Objects.requireNonNull(declaration, "declaration must not be null");
        if ((automationPackageId == null) == (error == null)) {
            throw new IllegalArgumentException("Exactly one of automationPackageId and error must be set");
        }
    }

    public boolean isDeployed() {
        return automationPackageId != null;
    }
}
