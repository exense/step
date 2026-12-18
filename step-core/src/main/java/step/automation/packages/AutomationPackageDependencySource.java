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

import com.fasterxml.jackson.core.JsonProcessingException;
import step.core.maven.MavenArtifactIdentifier;
import step.core.maven.MavenArtifactIdentifierFromXmlParser;

import java.nio.file.Files;
import java.nio.file.Path;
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
     * @return the source as shown to the user: Maven coordinates in the short form, or the local path
     */
    String reference();

    /**
     * @param value the source in the CLI short form, or a Maven dependency snippet as in a pom.xml
     *              ({@code <dependency><groupId>...</dependency>})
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
            return new Maven(MavenArtifactIdentifier.fromShortString(trimmed));
        }
        if (trimmed.startsWith("<")) {
            return new Maven(parseMavenSnippet(trimmed));
        }
        return new LocalFile(trimmed);
    }

    private static MavenArtifactIdentifier parseMavenSnippet(String snippet) {
        MavenArtifactIdentifier artifact;
        try {
            artifact = new MavenArtifactIdentifierFromXmlParser().parse(snippet);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("The Maven dependency snippet of an automation package dependency is invalid: "
                + e.getOriginalMessage(), e);
        }
        if (isBlank(artifact.getGroupId()) || isBlank(artifact.getArtifactId()) || isBlank(artifact.getVersion())) {
            throw new IllegalArgumentException("The Maven dependency snippet of an automation package dependency must"
                + " contain a groupId, an artifactId and a version: " + snippet);
        }
        return artifact;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /**
     * Maven coordinates.
     */
    record Maven(MavenArtifactIdentifier artifact) implements AutomationPackageDependencySource {
        public Maven {
            Objects.requireNonNull(artifact, "artifact must not be null");
        }

        @Override
        public String reference() {
            return artifact.toShortString();
        }
    }

    /**
     * A local file or directory, given by its absolute path.
     */
    record LocalFile(String path) implements AutomationPackageDependencySource {
        public LocalFile {
            Objects.requireNonNull(path, "path must not be null");
            if (path.isBlank()) {
                throw new IllegalArgumentException("path must not be blank");
            }
        }

        @Override
        public String reference() {
            return path;
        }

        /**
         * Checks that the path is absolute and exists, and returns it normalized. Relative paths are not supported,
         * because the directory of the automation package that declares the dependency is not (always) known.
         *
         * @return the normalized path
         * @throws IllegalArgumentException if the path is relative or does not exist
         */
        public Path validateAndNormalize() {
            Path localPath = Path.of(path);
            if (!localPath.isAbsolute()) {
                throw new IllegalArgumentException("The local path '" + path
                    + "' of an automation package dependency is relative. Local paths must be absolute.");
            }
            localPath = localPath.normalize();
            if (!Files.exists(localPath)) {
                throw new IllegalArgumentException("The local path " + localPath + " does not exist.");
            }
            return localPath;
        }
    }
}
