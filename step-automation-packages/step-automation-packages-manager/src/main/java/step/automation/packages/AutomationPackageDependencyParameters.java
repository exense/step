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

import step.core.objectenricher.ObjectEnricher;
import step.core.objectenricher.ObjectPredicate;
import step.core.objectenricher.WriteAccessValidator;

import java.util.Objects;

/**
 * The parameters to reuse or deploy an automation package dependency. The access parameters (enricher, read predicate,
 * write validator, user) are used to deploy it, e.g. in the target project.
 */
public class AutomationPackageDependencyParameters extends AutomationPackageAccessParameters {

    /**
     * Filter applied to the existing automation package dependencies with the same package and library. The first one
     * matching it is reused, e.g. the one of the target project.
     */
    public final ObjectPredicate existingDependencyFilter;

    /**
     * Run before a new automation package dependency is deployed. Throws if the deployment is not allowed, e.g. if the
     * user cannot deploy in the target project.
     */
    public final Runnable creationCheck;

    /**
     * @param enricher                 the enricher of the automation package dependency and its entities, {@code null}
     *                                 for none
     * @param objectPredicate          the read access used to deploy the dependency
     * @param writeAccessValidator     the write access used to deploy the dependency
     * @param actorUser                the user deploying the automation package declaring the dependency
     * @param existingDependencyFilter see {@link #existingDependencyFilter}
     * @param creationCheck            see {@link #creationCheck}
     */
    public AutomationPackageDependencyParameters(ObjectEnricher enricher, ObjectPredicate objectPredicate, WriteAccessValidator writeAccessValidator,
                                                 String actorUser, ObjectPredicate existingDependencyFilter, Runnable creationCheck) {
        super(enricher, objectPredicate, writeAccessValidator, actorUser);
        this.existingDependencyFilter = Objects.requireNonNull(existingDependencyFilter, "existingDependencyFilter must not be null");
        this.creationCheck = Objects.requireNonNull(creationCheck, "creationCheck must not be null");
    }
}
