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
package step.studio;

/**
 * A dependency declared by the automation package open in the Studio, with the result of its deployment.
 *
 * @param index               the position of the declaration in the descriptor
 * @param packageReference    the package, as written in the descriptor
 * @param libraryReference    the library, as written in the descriptor. {@code null} if there is none
 * @param project             the target project, {@code null} for the project of the declaring automation package
 * @param displayReference    the package as shown to the user: Maven coordinates in the short form, or the local path.
 *                            The package as written if it is invalid
 * @param automationPackageId the id of the deployed dependency, {@code null} if it cannot be deployed
 * @param name                the name of the deployed dependency, {@code null} if it cannot be deployed
 * @param error               why the dependency cannot be deployed, {@code null} if it is deployed
 */
public record StudioDependency(int index, String packageReference, String libraryReference, String project,
                               String displayReference, String automationPackageId, String name, String error) {
}
