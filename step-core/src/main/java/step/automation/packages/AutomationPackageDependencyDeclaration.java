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

import java.util.Optional;

/**
 * A dependency as declared in the descriptor of an automation package.
 * <p>
 * The sources are kept in the CLI short form, as written by the user. The constructor checks their syntax, so that
 * {@link #packageSource()} and {@link #librarySource()} cannot fail on a declaration that was created.
 *
 * @param packageReference the package, in the CLI short form (Maven coordinates or local path) or as a Maven
 *                         dependency snippet
 * @param libraryReference the library, in the same forms as the package, or {@code null} if the dependency has no
 *                         library
 * @param project          the name of the project to deploy the dependency in, or {@code null} for the project of
 *                         the declaring automation package
 */
public record AutomationPackageDependencyDeclaration(String packageReference, String libraryReference, String project) {

    public AutomationPackageDependencyDeclaration {
        AutomationPackageDependencySource.parse(packageReference);
        if (libraryReference != null) {
            AutomationPackageDependencySource.parse(libraryReference);
        }
        if (project != null && project.isBlank()) {
            throw new IllegalArgumentException("The project of an automation package dependency must not be blank");
        }
    }

    /**
     * @return the package as shown to the user: Maven coordinates in the short form, also when they are declared as
     * a Maven dependency snippet, or the local path
     */
    public String displayReference() {
        return packageSource().reference();
    }

    public AutomationPackageDependencySource packageSource() {
        return AutomationPackageDependencySource.parse(packageReference);
    }

    public Optional<AutomationPackageDependencySource> librarySource() {
        return Optional.ofNullable(libraryReference).map(AutomationPackageDependencySource::parse);
    }

    /**
     * Checks the rules that depend on where the dependency is deployed: Maven snapshots are never allowed, local
     * paths only for local use (CLI local execution and Studio).
     *
     * @param localFileAllowed true if local paths are allowed
     * @throws IllegalArgumentException if a rule is violated
     */
    public void validateForDeployment(boolean localFileAllowed) {
        validateSource(packageSource(), "package", localFileAllowed);
        librarySource().ifPresent(source -> validateSource(source, "library", localFileAllowed));
    }

    private void validateSource(AutomationPackageDependencySource source, String role, boolean localFileAllowed) {
        switch (source) {
            case AutomationPackageDependencySource.Maven maven -> {
                if (maven.artifact().isSnapshot()) {
                    throw new IllegalArgumentException("The " + role + " of the automation package dependency '" + displayReference()
                        + "' is a SNAPSHOT version. Only release versions are supported for dependencies");
                }
            }
            case AutomationPackageDependencySource.LocalFile localFile -> {
                if (!localFileAllowed) {
                    throw new IllegalArgumentException("The " + role + " of the automation package dependency '" + displayReference()
                        + "' is a local path (" + localFile.path() + "). Local paths are only supported for local executions "
                        + "and in Step Studio. Use Maven coordinates instead");
                }
            }
        }
    }
}
