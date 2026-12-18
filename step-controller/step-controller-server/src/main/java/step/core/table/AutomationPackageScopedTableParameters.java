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
package step.core.table;

/**
 * Table parameters naming an automation package, so that the table also returns the entities of the dependency
 * automation packages it may use. Sent by the plan editor (the automation package of the edited plan) and by the view
 * of the entities of an automation package.
 *
 * @see AutomationPackageDependencyTableFilter
 */
public class AutomationPackageScopedTableParameters extends ActivableEntitiesTableParameters {

    private String automationPackageId;

    /**
     * @return the id of the automation package, {@code null} for none
     */
    public String getAutomationPackageId() {
        return automationPackageId;
    }

    public void setAutomationPackageId(String automationPackageId) {
        this.automationPackageId = automationPackageId;
    }
}
