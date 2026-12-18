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
package step.automation.packages;

import com.fasterxml.jackson.annotation.JsonIgnore;
import step.commons.activation.Expression;
import step.core.accessors.AbstractTrackedObject;
import step.core.entities.EntityConstants;
import step.core.entities.EntityReference;
import step.core.objectenricher.EnricheableObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class AutomationPackage extends AbstractTrackedObject implements EnricheableObject {

    private AutomationPackageStatus status;
    private String versionName;
    private Expression activationExpression;

    private String automationPackageResource;
    private String automationPackageLibraryResource;
    private String automationPackageResourceRevision;
    private String automationPackageLibraryResourceRevision;

    /**
     * function attributes to be applied to all functions (aka keywords)
     */
    private Map<String, String> functionsAttributes;
    /**
     * function attributes to be applied to all plans
     */
    private Map<String, String> plansAttributes;
    /**
     * token selection criteria to be applied to all functions (aka keywords) of this package
     */
    private Map<String, String> tokenSelectionCriteria;
    /**
     * whether the keywords from this package should all be executed locally (i.e. on controller)
     */
    private boolean executeFunctionsLocally;

    public static final String AUTOMATION_PACKAGE_DEPENDENCY_IDS = "automationPackageDependencyIds";
    public static final String DEPENDENCY_INFO = "dependencyInfo";

    /**
     * the ids (hex strings) of the automation package dependencies of this package, in declaration order
     */
    private List<String> automationPackageDependencyIds = new ArrayList<>();
    /**
     * the name of the project to deploy the dependencies of this package in, {@code null} for the project of this package
     */
    private String dependenciesProjectName;
    /**
     * set only if this package is deployed for the dependencies of other automation packages
     */
    private AutomationPackageDependencyInfo dependencyInfo;

    public AutomationPackage(AutomationPackageStatus status, String versionName, Expression activationExpression,
                             String automationPackageResource, String automationPackageLibraryResource,
                             Map<String, String> functionsAttributes, Map<String, String> plansAttributes,
                             Map<String, String> tokenSelectionCriteria, boolean executeFunctionsLocally) {
        this.status = status;
        this.versionName = versionName;
        this.activationExpression = activationExpression;
        this.automationPackageResource = automationPackageResource;
        this.automationPackageLibraryResource = automationPackageLibraryResource;
        this.functionsAttributes = functionsAttributes;
        this.plansAttributes = plansAttributes;
        this.tokenSelectionCriteria = tokenSelectionCriteria;
        this.executeFunctionsLocally = executeFunctionsLocally;
    }

    public AutomationPackage() {
    }

    public AutomationPackageStatus getStatus() {
        return status;
    }

    public void setStatus(AutomationPackageStatus status) {
        this.status = status;
    }

    public Expression getActivationExpression() {
        return activationExpression;
    }

    public void setActivationExpression(Expression activationExpression) {
        this.activationExpression = activationExpression;
    }

    public String getVersionName() {
        return versionName;
    }

    public void setVersionName(String versionName) {
        this.versionName = versionName;
    }

    public Map<String, String> getFunctionsAttributes() {
        return functionsAttributes;
    }

    public void setFunctionsAttributes(Map<String, String> functionsAttributes) {
        this.functionsAttributes = functionsAttributes;
    }

    public Map<String, String> getPlansAttributes() {
        return plansAttributes;
    }

    public void setPlansAttributes(Map<String, String> plansAttributes) {
        this.plansAttributes = plansAttributes;
    }

    public Map<String, String> getTokenSelectionCriteria() {
        return tokenSelectionCriteria;
    }

    public void setTokenSelectionCriteria(Map<String, String> tokenSelectionCriteria) {
        this.tokenSelectionCriteria = tokenSelectionCriteria;
    }

    public boolean getExecuteFunctionsLocally() {
        return executeFunctionsLocally;
    }

    public void setExecuteFunctionsLocally(boolean executeFunctionsLocally) {
        this.executeFunctionsLocally = executeFunctionsLocally;
    }

    /**
     * @return the resource path to the package libraries. Package libraries are either a folder of jar or DLLs
     */
    @EntityReference(type = EntityConstants.resources)
    public String getAutomationPackageLibraryResource() {
        return automationPackageLibraryResource;
    }

    public void setAutomationPackageLibraryResource(String automationPackageLibraryResource) {
        this.automationPackageLibraryResource = automationPackageLibraryResource;
    }

    @EntityReference(type = EntityConstants.resources)
    public String getAutomationPackageResource() {
        return automationPackageResource;
    }

    public void setAutomationPackageResource(String automationPackageResource) {
        this.automationPackageResource = automationPackageResource;
    }

    /**
     * @return the name of the project the dependencies of this package are deployed in, {@code null} for the project
     * of this package. It is a deployment parameter, so that the descriptor of the package stays portable
     */
    public String getDependenciesProjectName() {
        return dependenciesProjectName;
    }

    public void setDependenciesProjectName(String dependenciesProjectName) {
        this.dependenciesProjectName = dependenciesProjectName;
    }

    /**
     * @return the ids (hex strings) of the automation package dependencies of this package, in declaration order.
     * Declaration order is the lookup priority of their keywords and plans
     */
    public List<String> getAutomationPackageDependencyIds() {
        return automationPackageDependencyIds;
    }

    /**
     * @param automationPackageDependencyIds the ids of the automation package dependencies, in declaration order.
     *                                       {@code null} means none
     */
    public void setAutomationPackageDependencyIds(List<String> automationPackageDependencyIds) {
        this.automationPackageDependencyIds = automationPackageDependencyIds == null ? new ArrayList<>() : new ArrayList<>(automationPackageDependencyIds);
    }

    /**
     * @return the identity of this automation package if it is deployed for the dependencies of other automation
     * packages, {@code null} for a regular automation package
     */
    public AutomationPackageDependencyInfo getDependencyInfo() {
        return dependencyInfo;
    }

    /**
     * @param dependencyInfo the identity of this automation package dependency, or {@code null} for a regular one
     */
    public void setDependencyInfo(AutomationPackageDependencyInfo dependencyInfo) {
        this.dependencyInfo = dependencyInfo;
    }

    /**
     * @return true if this automation package is deployed for the dependencies of other automation packages
     */
    @JsonIgnore
    public boolean isDependency() {
        return dependencyInfo != null;
    }

    public String getAutomationPackageResourceRevision() {
        return automationPackageResourceRevision;
    }

    public void setAutomationPackageResourceRevision(String automationPackageResourceRevision) {
        this.automationPackageResourceRevision = automationPackageResourceRevision;
    }

    public String getAutomationPackageLibraryResourceRevision() {
        return automationPackageLibraryResourceRevision;
    }

    public void setAutomationPackageLibraryResourceRevision(String automationPackageLibraryResourceRevision) {
        this.automationPackageLibraryResourceRevision = automationPackageLibraryResourceRevision;
    }
}
