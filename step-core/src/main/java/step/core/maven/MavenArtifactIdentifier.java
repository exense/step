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
package step.core.maven;

import step.resources.ResourceOrigin;
import step.resources.ResourceOriginType;

import java.util.Objects;
import java.util.Optional;

public class MavenArtifactIdentifier implements ResourceOrigin {

    public static final String MVN_PREFIX = "mvn";
    private String groupId;
    private String artifactId;
    private String version;
    private String classifier;
    private String type;

    public MavenArtifactIdentifier() {
    }

    public MavenArtifactIdentifier(String groupId, String artifactId, String version, String classifier, String type) {
        this.groupId = groupId;
        this.artifactId = artifactId;
        this.version = version;
        this.classifier = classifier;
        this.type = type;
    }

    public String getGroupId() {
        return groupId;
    }

    public void setGroupId(String groupId) {
        this.groupId = groupId;
    }

    public String getArtifactId() {
        return artifactId;
    }

    public void setArtifactId(String artifactId) {
        this.artifactId = artifactId;
    }

    public String getVersion() {
        return version;
    }

    public void setVersion(String version) {
        this.version = version;
    }

    public String getClassifier() {
        return classifier;
    }

    public void setClassifier(String classifier) {
        this.classifier = classifier;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    @Override
    public String toString() {
        StringBuilder buffer = new StringBuilder(128);
        buffer.append(getGroupId());
        buffer.append(':').append(getArtifactId());
        buffer.append(':').append(getVersion());
        if ((getClassifier() != null && !getClassifier().isEmpty()) || (getType() != null && !getType().isEmpty())) {
            buffer.append(':');
            if (getClassifier() != null && !getClassifier().isEmpty()) {
                buffer.append(getClassifier());
            }
            if (getType() != null && !getType().isEmpty()) {
                buffer.append(':').append(getType());
            }
        }

        return buffer.toString();
    }

    public boolean isSnapshot() {
        return getVersion() != null && getVersion().endsWith("-SNAPSHOT");
    }

    public boolean isModifiable() {
        return isSnapshot();
    }

    @Override
    public boolean isIdentifiable() {
        return true;
    }

    @Override
    public boolean equals(Object object) {
        if (this == object) return true;
        if (object == null || getClass() != object.getClass()) return false;
        MavenArtifactIdentifier that = (MavenArtifactIdentifier) object;
        return Objects.equals(groupId, that.groupId) && Objects.equals(artifactId, that.artifactId) && Objects.equals(version, that.version) && Objects.equals(classifier, that.classifier) && Objects.equals(type, that.type);
    }

    @Override
    public int hashCode() {
        return Objects.hash(groupId, artifactId, version, classifier, type);
    }

    /**
     * Parses the short form {@code mvn:groupId:artifactId:version[:classifier[:type]]}.
     * <p>
     * An empty classifier or type is read as absent, so that every string written by {@link #toShortString()} can be
     * parsed back, for instance {@code mvn:g:a:v::jar}.
     *
     * @param shortString the Maven coordinates in the short form
     * @return the parsed coordinates
     * @throws IllegalArgumentException if the string does not start with {@code mvn:}, has fewer than 3 or more than
     *                                  5 parts after the prefix, or misses the groupId, the artifactId or the version
     */
    public static MavenArtifactIdentifier fromShortString(String shortString) {
        if (!isMvnIdentifierShortString(shortString)) {
            throw new IllegalArgumentException("Invalid maven identifier: " + shortString);
        }
        // The limit -1 keeps the trailing empty parts, so that 'mvn:g:a:' is reported as a missing version
        String[] parts = shortString.split(":", -1);
        if (parts.length < 4 || parts.length > 6) {
            throw new IllegalArgumentException("Invalid Maven coordinates '" + shortString
                + "'. Expected format: mvn:groupId:artifactId:version[:classifier[:type]]");
        }
        String groupId = emptyToNull(parts[1]);
        String artifactId = emptyToNull(parts[2]);
        String version = emptyToNull(parts[3]);
        if (groupId == null || artifactId == null || version == null) {
            throw new IllegalArgumentException("Invalid Maven coordinates '" + shortString
                + "'. The groupId, the artifactId and the version are required");
        }
        String classifier = parts.length >= 5 ? emptyToNull(parts[4]) : null;
        String type = parts.length == 6 ? emptyToNull(parts[5]) : null;
        return new MavenArtifactIdentifier(groupId, artifactId, version, classifier, type);
    }

    private static String emptyToNull(String value) {
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    public static boolean isMvnIdentifierShortString(String shortString) {
        return shortString != null && shortString.startsWith(MVN_PREFIX + ":");
    }

    public String toShortString() {
        String res = String.format(MVN_PREFIX + ":%s:%s:%s",
            Optional.ofNullable(getGroupId()).orElse(""),
            Optional.ofNullable(getArtifactId()).orElse(""),
            Optional.ofNullable(getVersion()).orElse(""));
        if (this.getClassifier() != null || this.getType() != null) {
            res += ":";
            if (this.getClassifier() != null) {
                res += this.getClassifier();
            }
            if (this.getType() != null) {
                res += ":" + this.getType();
            }
        }
        return res;
    }

    @Override
    public ResourceOriginType getOriginType() {
        return ResourceOriginType.mvn;
    }

    @Override
    public String toStringRepresentation() {
        return toShortString();
    }
}
