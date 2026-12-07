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
package step.automation.packages.yaml.model;

import com.fasterxml.jackson.annotation.JacksonInject;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.OptBoolean;
import step.automation.packages.AutomationPackageDependencyDeclaration;
import step.core.yaml.PatchableYamlModelBase;
import step.core.yaml.PatchingContext;

/**
 * An entry of the {@code dependencies} section of the automation package descriptor.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class YamlAutomationPackageDependency extends PatchableYamlModelBase {

    public static final String DEPENDENCIES_FIELD_NAME = "dependencies";
    public static final String PACKAGE_FIELD_NAME = "package";
    public static final String LIBRARY_FIELD_NAME = "library";
    public static final String PROJECT_FIELD_NAME = "project";

    // 'package' is a Java keyword, hence the explicit property name
    @JsonProperty(PACKAGE_FIELD_NAME)
    private String packageReference;

    @JsonProperty(LIBRARY_FIELD_NAME)
    private String libraryReference;

    private String project;

    @JsonCreator
    public YamlAutomationPackageDependency(@JacksonInject(useInput = OptBoolean.FALSE, optional = OptBoolean.TRUE) PatchingContext context) {
        super(context);
    }

    @JsonProperty(PACKAGE_FIELD_NAME)
    public String getPackageReference() {
        return packageReference;
    }

    @JsonProperty(PACKAGE_FIELD_NAME)
    public void setPackageReference(String packageReference) {
        this.packageReference = packageReference;
    }

    @JsonProperty(LIBRARY_FIELD_NAME)
    public String getLibraryReference() {
        return libraryReference;
    }

    @JsonProperty(LIBRARY_FIELD_NAME)
    public void setLibraryReference(String libraryReference) {
        this.libraryReference = libraryReference;
    }

    public String getProject() {
        return project;
    }

    public void setProject(String project) {
        this.project = project;
    }

    /**
     * @return the declaration of this dependency
     * @throws IllegalArgumentException if a source is invalid (see {@link AutomationPackageDependencyDeclaration})
     */
    public AutomationPackageDependencyDeclaration toDeclaration() {
        return new AutomationPackageDependencyDeclaration(packageReference, libraryReference, project);
    }
}
