/*
 * ******************************************************************************
 *  * Copyright (C) 2020, exense GmbH
 *  *
 *  * This file is part of STEP
 *  *
 *  * STEP is free software: you can redistribute it and/or modify
 *  * it under the terms of the GNU Affero General Public License as published by
 *  * the Free Software Foundation, either version 3 of the License, or
 *  * (at your option) any later version.
 *  *
 *  * STEP is distributed in the hope that it will be useful,
 *  * but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  * GNU Affero General Public License for more details.
 *  *
 *  * You should have received a copy of the GNU Affero General Public License
 *  * along with STEP.  If not, see <http://www.gnu.org/licenses/>.
 *  *****************************************************************************
 */
package step.automation.packages;

import step.resources.Resource;

import java.util.List;

public class AutomationPackageTableRecord extends AutomationPackage {
    private Resource automationPackageResourceObj;
    private Resource automationPackageLibraryResourceObj;
    private List<String> consumerNames;
    private List<String> dependencyNames;

    public AutomationPackageTableRecord() {
    }

    public Resource getAutomationPackageResourceObj() {
        return automationPackageResourceObj;
    }

    public void setAutomationPackageResourceObj(Resource automationPackageResourceObj) {
        this.automationPackageResourceObj = automationPackageResourceObj;
    }

    public Resource getAutomationPackageLibraryResourceObj() {
        return automationPackageLibraryResourceObj;
    }

    public void setAutomationPackageLibraryResourceObj(Resource automationPackageLibraryResourceObj) {
        this.automationPackageLibraryResourceObj = automationPackageLibraryResourceObj;
    }

    /**
     * @return for an automation package dependency, the names of the automation packages declaring it, in all projects.
     * {@code null} for a regular automation package
     */
    public List<String> getConsumerNames() {
        return consumerNames;
    }

    public void setConsumerNames(List<String> consumerNames) {
        this.consumerNames = consumerNames;
    }

    /**
     * @return for an automation package declaring dependencies, their names in declaration order. {@code null} if it
     * declares none
     */
    public List<String> getDependencyNames() {
        return dependencyNames;
    }

    public void setDependencyNames(List<String> dependencyNames) {
        this.dependencyNames = dependencyNames;
    }
}
