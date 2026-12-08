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
package step.controller.grid.services;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.annotation.PostConstruct;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.UriInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import step.artefacts.CallFunction;
import step.artefacts.handlers.FunctionLocator;
import step.artefacts.handlers.SelectorHelper;
import step.controller.services.entities.AbstractEntityServices;
import step.core.access.User;
import step.core.accessors.AbstractOrganizableObject;
import step.core.deployment.ControllerServiceException;
import step.core.dynamicbeans.DynamicJsonObjectResolver;
import step.core.dynamicbeans.DynamicJsonValueResolver;
import step.core.entities.EntityConstants;
import step.core.objectenricher.ObjectPredicate;
import step.core.objectenricher.ObjectPredicateFactory;
import step.framework.server.Session;
import step.framework.server.security.Secured;
import step.functions.Function;
import step.functions.accessor.FunctionAccessor;
import step.functions.editors.FunctionEditor;
import step.functions.editors.FunctionEditorRegistry;
import step.functions.execution.FunctionExecutionService;
import step.functions.execution.FunctionExecutionServiceException;
import step.functions.io.FunctionInput;
import step.functions.io.Output;
import step.functions.manager.FunctionManager;
import step.functions.services.GetTokenHandleParameter;
import step.functions.type.FunctionTypeException;
import step.functions.type.SetupFunctionException;
import step.grid.TokenWrapper;
import step.automation.packages.accessor.AutomationPackageAccessor;
import step.core.execution.ExecutionContextBindings;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static step.core.table.ActivableEntityTableEnricher.enrichBindingsWithSession;

public abstract class AbstractFunctionServices extends AbstractEntityServices<Function> {

    private static final Logger log = LoggerFactory.getLogger(AbstractFunctionServices.class);

    protected FunctionAccessor functionAccessor;
    protected FunctionManager functionManager;

    protected FunctionExecutionService functionExecutionService;

    protected SelectorHelper selectorHelper;
    protected FunctionLocator functionLocator;
    protected ObjectPredicateFactory objectPredicateFactory;

    public AbstractFunctionServices() {
        super(EntityConstants.functions);
    }

    @PostConstruct
    public void init() throws Exception {
        super.init();
        functionAccessor = getContext().get(FunctionAccessor.class);
        functionManager = getContext().get(FunctionManager.class);
        functionExecutionService = getContext().get(FunctionExecutionService.class);
        DynamicJsonObjectResolver dynamicJsonObjectResolver = new DynamicJsonObjectResolver(new DynamicJsonValueResolver(getContext().getExpressionHandler()));
        selectorHelper = new SelectorHelper(dynamicJsonObjectResolver);
        functionLocator = new FunctionLocator(functionAccessor, selectorHelper);
        objectPredicateFactory = getContext().get(ObjectPredicateFactory.class);
    }

    @Operation(operationId = "getAll{Entity}s")
    @GET
    @Produces(MediaType.APPLICATION_JSON)
    @Secured(right = "{entity}-read")
    public List<Function> getAllFunctions(@QueryParam("skip") Integer skip, @QueryParam("limit") Integer limit) {
        if (skip != null && limit != null) {
            return functionAccessor.getRange(skip, limit);
        } else {
            return getAllFunctions(0, 1000);
        }
    }

    @Operation(operationId = "search{Entity}")
    @POST
    @Path("/search")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @Secured(right = "{entity}-read")
    public Function searchFunction(Map<String, String> attributes) {
        return functionManager.getFunctionByAttributes(attributes);
    }

    @Operation(operationId = "lookupCall{Entity}", description = "Returns the function referenced by the given callFunction without applying any binding parameters.")
    @POST
    @Path("/lookup")
    @Produces(MediaType.APPLICATION_JSON)
    @Consumes(MediaType.APPLICATION_JSON)
    @Secured(right = "{entity}-read")
    public Function lookupCallFunction(CallFunction callFunction) {
        Function function = null;
        try {
            ObjectPredicate objectPredicate = objectPredicateFactory.getObjectPredicate(getSession());
            function = functionLocator.getFunction(callFunction, objectPredicate, null);
        } catch (RuntimeException e) {
            logLookupError(callFunction, e);
        }
        return function;
    }

    @Operation(operationId = "lookupCall{Entity}WithBindings", description = "Returns the function referenced by the given callFunction applying the provided binding parameters.")
    @POST
    @Path("/lookup-with-bindings")
    @Produces(MediaType.APPLICATION_JSON)
    @Consumes(MediaType.APPLICATION_JSON)
    @Secured(right = "{entity}-read")
    public Function lookupCallFunctionWithBindings(LookupCallFunctionRequest lookupCallFunctionRequest) {
        Function function = null;
        try {
            ObjectPredicate objectPredicate = objectPredicateFactory.getObjectPredicate(getSession());
            Session<User> session = getSession();
            Map<String, Object> contextBindings = ExecutionContextBindings.withAutomationPackage(
                enrichBindingsWithSession(session, lookupCallFunctionRequest.bindings), lookupCallFunctionRequest.automationPackageId,
                getContext().get(AutomationPackageAccessor.class));
            function = functionLocator.getFunction(lookupCallFunctionRequest.callFunction, objectPredicate, contextBindings);
        } catch (RuntimeException e) {
            logLookupError(lookupCallFunctionRequest.callFunction, e);
        }
        return function;
    }

    public static class LookupCallFunctionRequest {
        public CallFunction callFunction;
        public Map<String, Object> bindings;
        /**
         * The automation package of the edited plan or composite keyword, {@code null} for none. Its keywords and the
         * keywords of its dependencies are selected first, as in an execution
         */
        public String automationPackageId;

        @JsonCreator
        public LookupCallFunctionRequest(@JsonProperty("callFunction") CallFunction callFunction,
                                         @JsonProperty("bindings") Map<String, Object> bindings,
                                         @JsonProperty("automationPackageId") String automationPackageId) {
            this.callFunction = callFunction;
            this.bindings = bindings;
            this.automationPackageId = automationPackageId;
        }
    }

    private static void logLookupError(CallFunction callFunction, RuntimeException e) {
        String selectionCriteria = "unresolved selection criteria";
        try {
            selectionCriteria = callFunction.getFunction().get();
        } catch (Throwable t) {
        }
        log.warn("The referenced keyword with selection criteria '{}' could not be found. Reason: {}", selectionCriteria, e.getMessage());
    }

    @Operation(operationId = "get{Entity}Editor")
    @GET
    @Produces(MediaType.TEXT_HTML)
    @Path("/{id}/editor")
    @Secured(right = "{entity}-read")
    public String getFunctionEditor(@PathParam("id") String functionId) {
        Function function = functionManager.getFunctionById(functionId);
        FunctionEditor editor = getContext().get(FunctionEditorRegistry.class).getFunctionEditor(function);
        if (editor != null) {
            return editor.getEditorPath(function);
        } else {
            return null;
        }
    }

    @Override
    @Secured(right = "{entity}-write")
    public Function save(Function function) {
        try {
            var result = functionManager.saveFunction(function);
            auditLog("save", result);
            return result;
        } catch (SetupFunctionException | FunctionTypeException e) {
            throw new ControllerServiceException(e.getMessage());
        }
    }

    @Override
    @Secured(right = "{entity}-write")
    public Function clone(String id) {
        try {
            assertEntityIsEditableInContext(getEntity(id));
            var result = functionManager.copyFunction(id);
            auditLog("clone", result);
            return result;
        } catch (FunctionTypeException e) {
            throw new ControllerServiceException(e.getMessage());
        }
    }

    @Override
    @Secured(right = "{entity}-delete")
    public void delete(String functionId) {
        try {
            Function f = getEntity(functionId);
            assertEntityIsEditableInContext(f);
            functionManager.deleteFunction(functionId);
            auditLog("delete", f);
        } catch (FunctionTypeException e) {
            throw new ControllerServiceException(e.getMessage());
        }
    }

    @Operation(operationId = "new{Entity}TypeConf")
    @GET
    @Path("/types/{id}")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @Secured(right = "{entity}-read")
    public Function newFunctionTypeConf(@PathParam("id") String type) {
        Function newFunction = functionManager.newFunction(type);
        newFunction.setAttributes(new HashMap<>());
        newFunction.getAttributes().put(AbstractOrganizableObject.NAME, "");
        newFunction.setSchema(Json.createObjectBuilder().build());
        getObjectEnricher().accept(newFunction);
        return newFunction;
    }

    @Operation(operationId = "get{Entity}TokenHandle")
    @POST
    @Produces(MediaType.APPLICATION_JSON)
    @Consumes(MediaType.APPLICATION_JSON)
    @Path("/executor/tokens/select")
    @Secured(right = "{entity}-execute")
    public TokenWrapper getTokenHandle(GetTokenHandleParameter parameter, @Context HttpServletRequest req) throws FunctionExecutionServiceException {
        Session<User> session = getSession();
        if (!parameter.isLocal()) {
            FunctionServiceTokenWrapperOwner tokenWrapperOwner = new FunctionServiceTokenWrapperOwner();
            tokenWrapperOwner.setUsername(session.getUser().getUsername());
            tokenWrapperOwner.setIpAddress(req.getRemoteAddr());
            tokenWrapperOwner.setDescription(parameter.getReservationDescription());
            return functionExecutionService.getTokenHandle(parameter.getAttributes(), parameter.getInterests(), parameter.isCreateSession(), tokenWrapperOwner, parameter.isSkipAutoProvisioning());
        } else {
            return functionExecutionService.getLocalTokenHandle();
        }

    }

    @Operation(operationId = "return{Entity}TokenHandle")
    @POST
    @Produces(MediaType.APPLICATION_JSON)
    @Path("/executor/tokens/{id}/return")
    @Secured(right = "{entity}-execute")
    public void returnTokenHandle(@PathParam("id") String tokenId) throws FunctionExecutionServiceException {
        functionExecutionService.returnTokenHandle(tokenId);
    }

    @Operation(operationId = "call{Entity}ById")
    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @Path("/executor/tokens/{id}/execute/{functionId}")
    @Secured(right = "{entity}-execute")
    public Output<JsonObject> callFunctionById(@PathParam("id") String tokenId, @PathParam("functionId") String functionId, FunctionInput<JsonObject> input) {
        Function function = functionManager.getFunctionById(functionId);
        return functionExecutionService.callFunction(tokenId, function, input, JsonObject.class, null);
    }

    @Operation(operationId = "call{Entity}ByAttributes")
    @POST
    @Produces(MediaType.APPLICATION_JSON)
    @Consumes(MediaType.APPLICATION_JSON)
    @Path("/executor/tokens/{id}/execute")
    @Secured(right = "{entity}-execute")
    public Output<JsonObject> callFunctionByAttributes(@PathParam("id") String tokenId, FunctionInput<JsonObject> input, @Context UriInfo uriInfo) {
        Map<String, String> functionAttributes = new HashMap<>();
        uriInfo.getQueryParameters().entrySet().forEach(e -> {
            functionAttributes.put(e.getKey(), e.getValue().get(0));
        });
        Function function = functionAccessor.findByAttributes(functionAttributes);
        if (function == null) {
            throw new RuntimeException("No function found matching the attributes " + functionAttributes);
        }
        return functionExecutionService.callFunction(tokenId, function, input, JsonObject.class, null);
    }
}
