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

import step.core.maven.MavenArtifactIdentifier;

import java.util.Objects;

/**
 * The origin of the package or the library of an automation package dependency, parsed from the CLI short form:
 * {@code mvn:groupId:artifactId:version[:classifier[:type]]} for Maven coordinates, any other value for a local path.
 */
public sealed interface AutomationPackageDependencySource
    permits AutomationPackageDependencySource.Maven, AutomationPackageDependencySource.LocalFile {

    /**
     * Prefix of the managed libraries in the CLI short form. Managed libraries are not supported for dependencies.
     */
    String MANAGED_LIBRARY_PREFIX = "managed:";

    /**
     * @param value the source in the CLI short form
     * @return the parsed source
     * @throws IllegalArgumentException if the value is blank, a managed library or invalid Maven coordinates
     */
    static AutomationPackageDependencySource parse(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("The source of an automation package dependency must not be empty");
        }
        String trimmed = value.trim();
        if (trimmed.startsWith(MANAGED_LIBRARY_PREFIX)) {
            throw new IllegalArgumentException("Managed libraries are not supported for automation package dependencies: " + trimmed);
        }
        if (MavenArtifactIdentifier.isMvnIdentifierShortString(trimmed)) {
            return new Maven(parseMavenCoordinates(trimmed));
        }
        return new LocalFile(trimmed);
    }

    private static MavenArtifactIdentifier parseMavenCoordinates(String shortString) {
        // The limit -1 keeps the trailing empty parts, so that 'mvn:g:a:v:' is reported as invalid
        String[] parts = shortString.split(":", -1);
        if (parts.length < 4 || parts.length > 6) {
            throw new IllegalArgumentException("Invalid Maven coordinates '" + shortString
                + "'. Expected format: mvn:groupId:artifactId:version[:classifier[:type]]");
        }
        String groupId = parts[1].trim();
        String artifactId = parts[2].trim();
        String version = parts[3].trim();
        if (groupId.isEmpty() || artifactId.isEmpty() || version.isEmpty()) {
            throw new IllegalArgumentException("Invalid Maven coordinates '" + shortString
                + "'. The groupId, the artifactId and the version are required");
        }
        String classifier = parts.length >= 5 ? emptyToNull(parts[4]) : null;
        String type = parts.length == 6 ? emptyToNull(parts[5]) : null;
        if (parts.length == 6 && type == null) {
            throw new IllegalArgumentException("Invalid Maven coordinates '" + shortString + "'. The type must not be empty");
        }
        return new MavenArtifactIdentifier(groupId, artifactId, version, classifier, type);
    }

    private static String emptyToNull(String value) {
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * Maven coordinates.
     */
    record Maven(MavenArtifactIdentifier artifact) implements AutomationPackageDependencySource {
        public Maven {
            Objects.requireNonNull(artifact, "artifact must not be null");
        }
    }

    /**
     * A local file or directory. Relative paths are relative to the root directory of the declaring automation package.
     */
    record LocalFile(String path) implements AutomationPackageDependencySource {
        public LocalFile {
            Objects.requireNonNull(path, "path must not be null");
            if (path.isBlank()) {
                throw new IllegalArgumentException("path must not be blank");
            }
        }
    }
}
