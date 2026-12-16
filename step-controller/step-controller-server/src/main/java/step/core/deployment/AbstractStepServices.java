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
package step.core.deployment;

import jakarta.annotation.PostConstruct;
import jakarta.inject.Inject;

import ch.exense.commons.app.Configuration;
import org.apache.http.HttpStatus;
import step.automation.packages.AutomationPackageEntity;
import step.core.GlobalContext;
import step.core.access.User;
import step.core.accessors.AbstractIdentifiableObject;
import step.core.execution.ExecutionContext;
import step.core.objectenricher.*;
import step.core.scheduler.ExecutionScheduler;
import step.framework.server.AbstractServices;
import step.framework.server.Session;
import step.framework.server.access.AuthorizationManager;

import java.util.Optional;

import static step.core.deployment.ObjectHookInterceptor.ENTITY_ACCESS_DENIED;

public abstract class AbstractStepServices extends AbstractServices<User> {

    public static final String SESSION = "session";
    public static final String RIGHT_SEPARATOR = "-";
    public static final String READ_RIGHT = "read";
    public static final String WRITE_RIGHT = "write";
    public static final String DELETE_RIGHT = "delete";
    public static final String EXECUTE_RIGHT = "execute";


    protected Configuration configuration;

    private ObjectHookRegistry objectHookRegistry;

    @Inject
    GlobalContext serverContext;

    public AbstractStepServices() {
        super();
    }

    @PostConstruct
    public void init() throws Exception {
        configuration = serverContext.getConfiguration();
        objectHookRegistry = serverContext.get(ObjectHookRegistry.class);
    }

    protected GlobalContext getContext() {
        return serverContext;
    }

    protected ExecutionScheduler getScheduler() {
        return serverContext.getScheduler();
    }

    protected ExecutionContext getExecutionRunnable(String executionID) {
        return getScheduler().getCurrentExecutions().stream().filter(e -> e.getExecutionId().equals(executionID))
            .findFirst().orElse(null);
    }

    protected ObjectEnricher getObjectEnricher() {
        return objectHookRegistry.getObjectEnricher(getSession());
    }

    protected ObjectFilter getObjectFilter() {
        return objectHookRegistry.getObjectFilter(getSession());
    }

    protected ObjectFilter getRestrictedObjectFilter() {
        Session<User> session = new RestrictedScopeSession(getSession());
        return objectHookRegistry.getObjectFilter(session);
    }

    protected ObjectFilter getUnscopedObjectFilter() {
        Session<User> session = new UnscopedSession(getSession());
        return objectHookRegistry.getObjectFilter(session);
    }

    protected ObjectPredicate getObjectPredicate() {
        return objectHookRegistry.getObjectPredicate(getSession());
    }

    protected AuthorizationManager<User, Session<User>> getAuthorizationManager() {
        return getContext().require(AuthorizationManager.class);
    }

    protected void checkRights(String right) {
        Session<User> session = getSession();
        try {
            if (!getAuthorizationManager().checkRightInContext(session, right)) {
                User user = session.getUser();
                throw new AuthorizationException("User " + (user == null ? "" : user.getUsername()) + " has no permission on '" + right + "'");
            }
        } catch (NotMemberOfProjectException ex) {
            // if user is not a member of the project, we want to return 'access denied' error
            throw new AuthorizationException(ex.getMessage());
        }
    }

    protected void checkRightsOnBehalfOf(String right, String userOnBehalfOf) {
        Session<User> session = getSession();
        try {
            if (!getAuthorizationManager().checkRightInContext(session, right, userOnBehalfOf)) {
                User user = session.getUser();
                throw new AuthorizationException("User " + (user == null ? "" : user.getUsername()) + " has no permission on '" + right + "' (on behalf of " + userOnBehalfOf + ")");
            }
        } catch (NotMemberOfProjectException ex) {
            // if 'userOnBehalf' is not a member of the project, we want to return 'access denied' error
            throw new AuthorizationException(ex.getMessage());
        }
    }

    protected void checkRightIfDefined(String right) {
        Session<User> session = getSession();
        try {
            if (!getAuthorizationManager().checkRightInContextIfDefined(session, right)) {
                User user = session.getUser();
                throw new AuthorizationException("User " + (user == null ? "" : user.getUsername()) + " has no permission on '" + right + "'");
            }
        } catch (NotMemberOfProjectException ex) {
            // if user is not a member of the project, we want to return 'access denied' error
            throw new AuthorizationException(ex.getMessage());
        }
    }

    /**
     * The ObjectHookInterceptor.aroundWriteTo can only be used for response returning an entity extending EnricheableObject
     * This method can be used as helper for all other cases where checking if the entity is readable in given context
     *
     * @param entity the entity to be asserted
     */
    protected void assertEntityIsReadableInContext(AbstractIdentifiableObject entity) {
        if (entity instanceof EnricheableObject enricheableObject) {
            Session<User> session = getSession();
            Optional<ObjectAccessException> optionalViolations = objectHookRegistry.isObjectReadableInContext(session, enricheableObject);
            if (optionalViolations.isPresent()) {
                ObjectAccessException objectAccessException = optionalViolations.get();
                throw new ControllerServiceException(
                    HttpStatus.SC_FORBIDDEN, ENTITY_ACCESS_DENIED,
                    objectAccessException.getMessage(), objectAccessException.getViolations()
                );
            }
        }
    }

    /**
     * The ObjectHookInterceptor.aroundReadFrom can only be used for POST request passing an entity as request BODY
     * This method can be used as helper for all other cases where checking if the entity is editable in given context (i.e. DELETE request...)
     *
     * @param entity the entity to be asserted
     */
    protected void assertEntityIsEditableInContext(AbstractIdentifiableObject entity) {
        assertIsNotAutomationPackageDependencyEntity(entity);
        if (entity instanceof EnricheableObject enricheableObject) {
            Session<User> session = getSession();
            Optional<ObjectAccessException> optionalViolations = objectHookRegistry.isObjectEditableInContext(session, enricheableObject);
            if (optionalViolations.isPresent()) {
                ObjectAccessException objectAccessException = optionalViolations.get();
                throw new ControllerServiceException(
                    HttpStatus.SC_FORBIDDEN, ENTITY_ACCESS_DENIED,
                    objectAccessException.getMessage(), objectAccessException.getViolations()
                );
            }
        }
    }

    /**
     * The entities of an automation package dependency are managed through the automation packages declaring them.
     * They are deployed and deleted by the automation package manager, which does not use the REST services.
     *
     * @param entity the entity to check, possibly {@code null}
     */
    public static void assertIsNotAutomationPackageDependencyEntity(AbstractIdentifiableObject entity) {
        if (AutomationPackageEntity.isDependencyEntity(entity)) {
            throw new ControllerServiceException(HttpStatus.SC_FORBIDDEN, ENTITY_ACCESS_DENIED,
                "This entity belongs to an automation package dependency and is read-only. It is managed through the"
                    + " automation packages declaring the dependency.");
        }
    }

    protected WriteAccessValidator getWriteAccessValidator() {
        return new WriteAccessValidatorImpl(objectHookRegistry, getSession());
    }
}
