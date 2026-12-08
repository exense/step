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

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Objects;

/**
 * Marks an automation package as deployed for the dependencies of other automation packages, and identifies it:
 * within a project, two dependencies with the same package and library share one automation package dependency.
 */
public class AutomationPackageDependencyInfo {

    public static final String PACKAGE_REFERENCE = "packageReference";
    public static final String LIBRARY_REFERENCE = "libraryReference";

    private final String packageReference;
    private final String libraryReference;

    /**
     * @param packageReference the normalized package: Maven coordinates in the short form, or an absolute local path
     * @param libraryReference the normalized library, or {@code null} if the dependency has no library
     */
    @JsonCreator
    public AutomationPackageDependencyInfo(@JsonProperty(PACKAGE_REFERENCE) String packageReference,
                                           @JsonProperty(LIBRARY_REFERENCE) String libraryReference) {
        Objects.requireNonNull(packageReference, "packageReference must not be null");
        if (packageReference.isBlank()) {
            throw new IllegalArgumentException("packageReference must not be blank");
        }
        this.packageReference = packageReference;
        this.libraryReference = libraryReference;
    }

    public String getPackageReference() {
        return packageReference;
    }

    /**
     * @return the library, or {@code null} if the dependency has no library
     */
    public String getLibraryReference() {
        return libraryReference;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        AutomationPackageDependencyInfo that = (AutomationPackageDependencyInfo) o;
        return packageReference.equals(that.packageReference) && Objects.equals(libraryReference, that.libraryReference);
    }

    @Override
    public int hashCode() {
        return Objects.hash(packageReference, libraryReference);
    }

    @Override
    public String toString() {
        return libraryReference == null ? packageReference : packageReference + " (library " + libraryReference + ")";
    }
}
