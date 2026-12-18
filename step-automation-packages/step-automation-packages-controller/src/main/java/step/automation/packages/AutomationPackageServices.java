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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.xml.XmlMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.PostConstruct;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.commons.lang3.StringUtils;
import org.apache.http.HttpStatus;
import org.bson.types.ObjectId;
import org.glassfish.jersey.media.multipart.FormDataBodyPart;
import org.glassfish.jersey.media.multipart.FormDataContentDisposition;
import org.glassfish.jersey.media.multipart.FormDataParam;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import step.attachments.FileResolver;
import step.automation.packages.accessor.AutomationPackageAccessor;
import step.automation.packages.execution.AutomationPackageExecutor;
import step.controller.services.async.AsyncTaskStatus;
import step.core.access.User;
import step.core.accessors.AbstractOrganizableObject;
import step.core.deployment.AbstractStepAsyncServices;
import step.core.deployment.ControllerServiceException;
import step.core.entities.EntityConstants;
import step.core.execution.model.AutomationPackageExecutionParameters;
import step.core.execution.model.IsolatedAutomationPackageExecutionParameters;
import step.core.filebrowser.DirectoryListing;
import step.core.maven.MavenArtifactIdentifier;
import step.core.maven.MavenArtifactIdentifierFromXmlParser;
import step.framework.server.audit.AuditLogger;
import step.framework.server.security.Secured;
import step.framework.server.tables.service.TableService;
import step.framework.server.tables.service.bulk.BulkOperationWarningException;
import step.framework.server.tables.service.bulk.TableBulkOperationReport;
import step.framework.server.tables.service.bulk.TableBulkOperationRequest;
import step.resources.Resource;
import step.resources.ResourceManager;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

@Path("/automation-packages")
@Tag(name = "Automation packages")
public class AutomationPackageServices extends AbstractStepAsyncServices {

    private static final Logger logger = LoggerFactory.getLogger(AutomationPackageServices.class);

    public static final String PLANS_ATTRIBUTES = "plansAttributes";
    public static final String FUNCTIONS_ATTRIBUTES = "functionsAttributes";
    public static final String TOKEN_SELECTION_CRITERIA = "tokenSelectionCriteria";
    public static final String EXECUTE_FUNCTIONS_LOCALLY = "executeFunctionsLocally";
    public static final String DEPENDENCIES_PROJECT_NAME = "dependenciesProjectName";
    protected AutomationPackageManager automationPackageManager;
    protected AutomationPackageExecutor automationPackageExecutor;
    protected TableService tableService;
    protected XmlMapper xmlMapper;

    private static final String COLLISION_ERROR_NAME = "Automation Package Conflict";

    @PostConstruct
    public void init() throws Exception {
        super.init();
        automationPackageManager = getContext().get(AutomationPackageManager.class);
        automationPackageExecutor = getContext().get(AutomationPackageExecutor.class);
        tableService = getContext().require(TableService.class);
        xmlMapper = new XmlMapper();
        xmlMapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    }

    @GET
    @Path("/{id}")
    @Produces(MediaType.APPLICATION_JSON)
    @Secured(right = "automation-package-read")
    public AutomationPackage getAutomationPackage(@PathParam("id") String id) {
        try {
            return automationPackageManager.getAutomatonPackageById(new ObjectId(id), getObjectPredicate());
        } catch (Exception e) {
            throw new ControllerServiceException(e.getMessage());
        }
    }

    @Operation(description = "Returns the dependencies of the given automation package, in declaration order.")
    @GET
    @Path("/{id}/dependencies")
    @Produces(MediaType.APPLICATION_JSON)
    @Secured(right = "automation-package-read")
    public List<AutomationPackage> getAutomationPackageDependencies(@PathParam("id") String id) {
        try {
            return automationPackageManager.getDependencies(new ObjectId(id), getObjectPredicate());
        } catch (Exception e) {
            throw new ControllerServiceException(e.getMessage());
        }
    }

    @Operation(description = "Returns the automation packages that declare the given automation package dependency.")
    @GET
    @Path("/{id}/consumers")
    @Produces(MediaType.APPLICATION_JSON)
    @Secured(right = "automation-package-read")
    public List<AutomationPackage> getAutomationPackageConsumers(@PathParam("id") String id) {
        try {
            return automationPackageManager.getConsumers(new ObjectId(id), getObjectPredicate());
        } catch (Exception e) {
            throw new ControllerServiceException(e.getMessage());
        }
    }

    private void auditLog(String operation, ObjectId apId) {
        if (apId != null) {
            auditLog(operation, apId.toString());
        }
    }

    private void auditLog(String operation, String apId) {
        if (apId != null && AuditLogger.isEntityModificationsLoggingEnabled()) {
            try {
                auditLog(operation, getAutomationPackage(apId));
            } catch (Exception ignored) {
                // not expected to fail, but let's not crash in case it does
            }
        }
    }

    private void auditLog(String operation, AutomationPackage ap) {
        if (ap != null) {
            AuditLogger.logEntityModification(getSession(), operation, "automation-packages", ap, getObjectEnricher());
        }
    }

    private void auditLog(String operation, Resource resource) {
        if (resource != null) {
            AuditLogger.logEntityModification(getSession(), operation, "automation-packages-resources", resource, getObjectEnricher());
        }
    }

    private void auditLogForResource(String operation, String resourceId) {
        if (resourceId != null && AuditLogger.isEntityModificationsLoggingEnabled()) {
            try {
                auditLog(operation, automationPackageManager.getResourceManager().getResource(resourceId));
            } catch (Exception ignored) {
                // not expected to fail, but let's not crash in case it does
            }
        }
    }

    @DELETE
    @Path("/{id}")
    @Produces(MediaType.APPLICATION_JSON)
    @Secured(right = "automation-package-delete")
    public void deleteAutomationPackage(@PathParam("id") String id) {
        deleteSingleAutomationPackage(id);
    }

    private void deleteSingleAutomationPackage(String id) {
        try {
            AutomationPackage automationPackage = getAutomationPackage(id);
            assertEntityIsEditableInContext(automationPackage);
            automationPackageManager.removeAutomationPackage(new ObjectId(id),
                getSession().getUser().getUsername(),
                getObjectPredicate(), getWriteAccessValidator());
            auditLog("delete", automationPackage);
        } catch (AutomationPackageAccessException ex) {
            throw new ControllerServiceException(HttpStatus.SC_FORBIDDEN, ex.getMessage());
        } catch (Exception e) {
            throw new ControllerServiceException(e.getMessage());
        }
    }

    /**
     * Convenience service to only allow creation of a new package
     *
     * @param apVersion                      the version to be set for this AP
     * @param activationExpression           activation expression to selected entities of this AP during executions
     * @param forceRefreshOfSnapshots        if other AP would be modified (because they use the same snapshot artefacts that has a new version) this flag must be true to allow the update
     * @param automationPackageInputStream   AP package file as input stream
     * @param fileDetail                     FormDataContentDisposition of the file when provided as inputstream
     * @param apMavenSnippet                 maven snippet of the package when deploying from a maven repository
     *                                       Example:
     *                                       <dependency>
     *                                       <groupId>junit</groupId>
     *                                       <artifactId>junit</artifactId>
     *                                       <version>4.13.2</version>
     *                                       <scope>test</scope>
     *                                       <classifier>tests</scope>
     *                                       </dependency>
     * @param apLibraryInputStream           AP library file as input stream
     * @param apLibraryFileDetail            FormDataContentDisposition of the library file when provided as input stream
     * @param apLibraryMavenSnippet          maven snippet of the library when deploying from a maven repository
     * @param apResourceId                   id of the package resource when deploying with an existing resource
     * @param apLibraryResourceId            id of the library resource when deploying with an existing resource
     * @param plansAttributesAsString        Serialized Map of plan attributes
     * @param functionsAttributesAsString    Serialized Map of function attributes
     * @param tokenSelectionCriteriaAsString Serialized Map of functions token selection criteria
     * @param executeFunctionsLocally        whether functions should be executed locally
     * @param dependenciesProjectName        the project to deploy the dependencies in, empty for the project of the package
     * @return the ID of the created AP
     */
    @POST
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    @Produces(MediaType.APPLICATION_JSON)
    @Secured(right = "automation-package-write")
    public AutomationPackageUpdateResult createAutomationPackage(@FormDataParam("versionName") String apVersion,
                                                                 @FormDataParam("activationExpr") String activationExpression,
                                                                 @FormDataParam("forceRefreshOfSnapshots") boolean forceRefreshOfSnapshots,
                                                                 @FormDataParam("file") InputStream automationPackageInputStream,
                                                                 @FormDataParam("file") FormDataContentDisposition fileDetail,
                                                                 @FormDataParam("apMavenSnippet") String apMavenSnippet,
                                                                 @FormDataParam("apResourceId") String apResourceId,
                                                                 @FormDataParam("apLibrary") InputStream apLibraryInputStream,
                                                                 @FormDataParam("apLibrary") FormDataContentDisposition apLibraryFileDetail,
                                                                 @FormDataParam("apLibraryMavenSnippet") String apLibraryMavenSnippet,
                                                                 @FormDataParam("apLibraryResourceId") String apLibraryResourceId,
                                                                 @FormDataParam("managedLibraryName") String managedLibraryName,
                                                                 @FormDataParam(PLANS_ATTRIBUTES) String plansAttributesAsString,
                                                                 @FormDataParam(FUNCTIONS_ATTRIBUTES) String functionsAttributesAsString,
                                                                 @FormDataParam(TOKEN_SELECTION_CRITERIA) String tokenSelectionCriteriaAsString,
                                                                 @FormDataParam(EXECUTE_FUNCTIONS_LOCALLY) boolean executeFunctionsLocally,
                                                                 @FormDataParam(DEPENDENCIES_PROJECT_NAME) String dependenciesProjectName) {
        try {
            ParsedRequestParameters parsedRequestParameters = getParsedRequestParameters(automationPackageInputStream, fileDetail,
                apMavenSnippet, apLibraryInputStream, apLibraryFileDetail, apLibraryMavenSnippet, apResourceId, apLibraryResourceId,
                managedLibraryName, plansAttributesAsString, functionsAttributesAsString, tokenSelectionCriteriaAsString);

            AutomationPackageUpdateParameter parameters = getAutomationPackageUpdateParameterBuilder()
                .withAllowCreate(true).withAllowUpdate(false).withAsync(false)
                .withForceRefreshOfSnapshots(forceRefreshOfSnapshots).withCheckForSameOrigin(true)
                .withApSource(parsedRequestParameters.apFileSource).withApLibrarySource(parsedRequestParameters.apLibrarySource)
                .withVersionName(apVersion).withActivationExpression(activationExpression)
                .withPlansAttributes(parsedRequestParameters.plansAttributes).withFunctionsAttributes(parsedRequestParameters.functionsAttributes)
                .withTokenSelectionCriteria(parsedRequestParameters.tokenSelectionCriteria).withExecuteFunctionsLocally(executeFunctionsLocally)
                .withDependenciesProjectName(dependenciesProjectName)
                .build();
            AutomationPackageUpdateResult result = automationPackageManager.createOrUpdateAutomationPackage(parameters);
            ObjectId id = result.getId();
            auditLog("create", id);
            return result;
        } catch (AutomationPackageManagerException e) {
            throw new ControllerServiceException(e.getMessage(), e);
        }
    }

    private AutomationPackageUpdateParameterBuilder getAutomationPackageUpdateParameterBuilder() {
        return new AutomationPackageUpdateParameterBuilder()
            .withEnricher(getObjectEnricher())
            .withObjectPredicate(getObjectPredicate())
            .withWriteAccessValidator(getWriteAccessValidator())
            .withActorUser(getUser());
    }

    protected MavenArtifactIdentifier getMavenArtifactIdentifierFromXml(String mavenArtifactXml) throws JsonProcessingException {
        return new MavenArtifactIdentifierFromXmlParser(xmlMapper).parse(mavenArtifactXml);
    }

    @POST
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    @Produces(MediaType.APPLICATION_JSON)
    @Path("/execute")
    @Secured(right = "automation-package-execute")
    public List<String> executeAutomationPackage(@FormDataParam("file") InputStream automationPackageInputStream,
                                                 @FormDataParam("file") FormDataContentDisposition fileDetail,
                                                 @FormDataParam("apMavenSnippet") String apMavenSnippet,
                                                 @FormDataParam("apResourceId") String apResourceId,
                                                 @FormDataParam("apLibrary") InputStream apLibraryInputStream,
                                                 @FormDataParam("apLibrary") FormDataContentDisposition apLibraryFileDetail,
                                                 @FormDataParam("apLibraryMavenSnippet") String apLibraryMavenSnippet,
                                                 @FormDataParam("apLibraryResourceId") String apLibraryResourceId,
                                                 @FormDataParam("managedLibraryName") String managedLibraryName,
                                                 @FormDataParam("executionParams") FormDataBodyPart executionParamsBodyPart) {
        IsolatedAutomationPackageExecutionParameters executionParameters;
        if (executionParamsBodyPart != null) {
            // The workaround to parse execution parameters as application/json even if the Content-Type for this part is not explicitly set in request
            executionParamsBodyPart.setMediaType(MediaType.APPLICATION_JSON_TYPE);
            executionParameters = executionParamsBodyPart.getValueAs(IsolatedAutomationPackageExecutionParameters.class);
        } else {
            executionParameters = new IsolatedAutomationPackageExecutionParameters();
        }

        // in executionParameters we can define the user 'onBehalfOf'
        // if this user is not defined, the user from session is taken
        checkRightsOnBehalfOf("automation-package-execute", executionParameters.getUserID());
        if (executionParameters.getUserID() == null) {
            User user = getSession().getUser();
            if (user != null) {
                executionParameters.setUserID(user.getUsername());
            }
        }

        try {
            AutomationPackageFileSource apLibrarySource = getLibraryFileSource(apLibraryInputStream, apLibraryFileDetail, apLibraryMavenSnippet,
                apLibraryResourceId, managedLibraryName);
            AutomationPackageFileSource apSource = getApFileSource(automationPackageInputStream, fileDetail, apMavenSnippet, apResourceId);

            return automationPackageExecutor.runInIsolation(
                apSource,
                executionParameters,
                apLibrarySource, getUser(),
                getObjectEnricher(),
                getObjectPredicate());
        } catch (AutomationPackageManagerException e) {
            throw new ControllerServiceException(e.getMessage(), e);
        }
    }

    private String getUser() {
        return getSession().getUser().getUsername();
    }

    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @Path("/execute/{id}")
    @Secured(right = "automation-package-execute")
    public List<String> executeDeployedAutomationPackage(@PathParam("id") String automationPackageId,
                                                         AutomationPackageExecutionParameters executionParameters) {
        // in executionParameters we can define the user 'onBehalfOf'
        // if this user is not defined, the user from session is taken
        checkRightsOnBehalfOf("automation-package-execute", executionParameters.getUserID());
        if (executionParameters.getUserID() == null) {
            User user = getSession().getUser();
            if (user != null) {
                executionParameters.setUserID(user.getUsername());
            }
        }

        try {
            return automationPackageExecutor.runDeployedAutomationPackage(
                new ObjectId(automationPackageId),
                executionParameters,
                getObjectEnricher(),
                getObjectPredicate()
            );
        } catch (AutomationPackageManagerException e) {
            throw new ControllerServiceException(e.getMessage());
        }
    }

    @PUT
    @Path("/{id}")
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    @Produces(MediaType.APPLICATION_JSON)
    @Secured(right = "automation-package-write")
    public AutomationPackageUpdateResult updateAutomationPackage(@PathParam("id") String id,
                                                                 @FormDataParam("async") boolean async,
                                                                 @FormDataParam("versionName") String apVersion,
                                                                 @FormDataParam("activationExpr") String activationExpression,
                                                                 @FormDataParam("forceRefreshOfSnapshots") boolean forceRefreshOfSnapshots,
                                                                 @FormDataParam("file") InputStream uploadedInputStream,
                                                                 @FormDataParam("file") FormDataContentDisposition fileDetail,
                                                                 @FormDataParam("apMavenSnippet") String apMavenSnippet,
                                                                 @FormDataParam("apLibrary") InputStream apLibraryInputStream,
                                                                 @FormDataParam("apLibrary") FormDataContentDisposition apLibraryFileDetail,
                                                                 @FormDataParam("apLibraryMavenSnippet") String apLibraryMavenSnippet,
                                                                 @FormDataParam("apResourceId") String apResourceId,
                                                                 @FormDataParam("apLibraryResourceId") String apLibraryResourceId,
                                                                 @FormDataParam("managedLibraryName") String managedLibraryName,
                                                                 @FormDataParam(PLANS_ATTRIBUTES) String plansAttributesAsString,
                                                                 @FormDataParam(FUNCTIONS_ATTRIBUTES) String functionsAttributesAsString,
                                                                 @FormDataParam(TOKEN_SELECTION_CRITERIA) String tokenSelectionCriteriaAsString,
                                                                 @FormDataParam(EXECUTE_FUNCTIONS_LOCALLY) boolean executeFunctionsLocally,
                                                                 @FormDataParam(DEPENDENCIES_PROJECT_NAME) String dependenciesProjectName) {
        try {
            checkAutomationPackageAcceptable(id);
            ParsedRequestParameters parsedRequestParameters = getParsedRequestParameters(uploadedInputStream, fileDetail, apMavenSnippet, apLibraryInputStream, apLibraryFileDetail,
                apLibraryMavenSnippet, apResourceId, apLibraryResourceId, managedLibraryName, plansAttributesAsString, functionsAttributesAsString, tokenSelectionCriteriaAsString);

            AutomationPackageUpdateParameter updateParameters = getAutomationPackageUpdateParameterBuilder().withAllowCreate(false).withExplicitOldId(new ObjectId(id))
                .withApSource(parsedRequestParameters.apFileSource).withApLibrarySource(parsedRequestParameters.apLibrarySource)
                .withVersionName(apVersion).withActivationExpression(activationExpression)
                .withAsync(async).withForceRefreshOfSnapshots(forceRefreshOfSnapshots)
                .withPlansAttributes(parsedRequestParameters.plansAttributes).withFunctionsAttributes(parsedRequestParameters.functionsAttributes)
                .withTokenSelectionCriteria(parsedRequestParameters.tokenSelectionCriteria).withExecuteFunctionsLocally(executeFunctionsLocally)
                .withDependenciesProjectName(dependenciesProjectName)
                .build();
            AutomationPackageUpdateResult result = automationPackageManager.createOrUpdateAutomationPackage(updateParameters);
            auditLog("update", result.getId());
            return result;
        } catch (AutomationPackageAccessException ex) {
            throw new ControllerServiceException(HttpStatus.SC_FORBIDDEN, ex.getMessage());
        } catch (AutomationPackageManagerException e) {
            throw new ControllerServiceException(e.getMessage());
        }
    }

    private void checkAutomationPackageAcceptable(String id) {
        AutomationPackage automationPackage = null;
        try {
            automationPackage = getAutomationPackage(id);
        } catch (Exception e) {
            //getAutomationPackage throws exception if the package doesn't exist, whether this is an errors is managed in below createOrUpdateAutomationPackage
        }
        if (automationPackage != null) {
            assertEntityIsEditableInContext(automationPackage);
        }
    }

    private AutomationPackageFileSource getApFileSource(InputStream uploadedInputStream, FormDataContentDisposition fileDetail,
                                                        String apMavenSnippet, String resourceIdPath) {
        return getFileSource(uploadedInputStream, fileDetail, apMavenSnippet, "Invalid maven snippet for automation package: ", resourceIdPath, null);
    }

    private AutomationPackageFileSource getLibraryFileSource(InputStream uploadedInputStream, FormDataContentDisposition fileDetail,
                                                             String apMavenSnippet, String resourceIdPath,
                                                             String managedLibraryName) {
        return getFileSource(uploadedInputStream, fileDetail, apMavenSnippet, "Invalid maven snippet for automation package library: ", resourceIdPath, managedLibraryName);
    }

    private AutomationPackageFileSource getFileSource(InputStream uploadedInputStream, FormDataContentDisposition fileDetail,
                                                      String apMavenSnippet, String invalidSnippetErrorText, String resourceIdPath,
                                                      String managedLibraryName) {

        try {
            AutomationPackageFileSource automationPackageFileSource = AutomationPackageFileSource.empty();
            if (uploadedInputStream != null) {
                automationPackageFileSource.setInputStream(uploadedInputStream, fileDetail == null ? null : fileDetail.getFileName());
            } else if (apMavenSnippet != null) {
                automationPackageFileSource.setMavenIdentifier(getMavenArtifactIdentifierFromXml(apMavenSnippet));
            } else if (resourceIdPath != null) {
                if (!FileResolver.isResource(resourceIdPath)) {
                    throw new ControllerServiceException("Invalid resource path: '" + resourceIdPath + "' Resource paths must be given in the format 'resource:<id>'.");
                }
                automationPackageFileSource.setResourceId(FileResolver.resolveResourceId(resourceIdPath));
            } else if (managedLibraryName != null) {
                automationPackageFileSource.setManagedLibraryKey(managedLibraryName);
            }
            return automationPackageFileSource;
        } catch (JsonProcessingException e) {
            throw new ControllerServiceException(invalidSnippetErrorText + e.getMessage());
        }
    }

    /**
     * Creates or updates an automation package.
     * <p>
     * By default (when {@code asyncDeployment} is {@code true}, as sent by current clients) the deployment is
     * processed asynchronously: the uploaded content is buffered on the request thread and the actual deployment is
     * then scheduled on the {@link step.controller.services.async.AsyncTaskManager}. This prevents the REST call from
     * timing out while the deployment waits for running executions to release the package (the locking mechanism still
     * applies, it just runs inside the background task now). The returned {@link AsyncTaskStatus} is meant to be polled
     * by the client until it becomes ready, at which point it carries either the {@link AutomationPackageUpdateResult}
     * or the server-side error message.
     * <p>
     * When {@code asyncDeployment} is {@code false} - which is the case for CLIs and Maven plugins from a previous minor
     * version that do not know how to poll the async task - the deployment is processed synchronously on the request
     * thread and the {@link AutomationPackageUpdateResult} is returned directly. This preserves the pre-async wire
     * contract so that those older clients keep working against this server (they retain the original read-timeout
     * limitation, which is the behavior they had against a previous-minor server).
     */
    @PUT
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    @Produces(MediaType.APPLICATION_JSON)
    @Secured(right = "automation-package-write")
    @Operation(description = "Creates or updates an automation package. Current clients set 'asyncDeployment' to true and receive an AsyncTaskStatus to poll; clients from a previous minor version omit it and receive the AutomationPackageUpdateResult synchronously.",
        responses = {@ApiResponse(responseCode = "200", content = @Content(schema = @Schema(anyOf = {AsyncTaskStatusAutomationPackageUpdateResult.class, AutomationPackageUpdateResult.class})))})
    public Response createOrUpdateAutomationPackage(@FormDataParam("async") boolean async,
                                                    @FormDataParam("versionName") String apVersion,
                                                    @FormDataParam("forceRefreshOfSnapshots") boolean forceRefreshOfSnapshots,
                                                    @FormDataParam("activationExpr") String activationExpression,
                                                    @FormDataParam("file") InputStream uploadedInputStream,
                                                    @FormDataParam("file") FormDataContentDisposition fileDetail,
                                                    @FormDataParam("apMavenSnippet") String apMavenSnippet,
                                                    @FormDataParam("apLibrary") InputStream apLibraryInputStream,
                                                    @FormDataParam("apLibrary") FormDataContentDisposition apLibraryFileDetail,
                                                    @FormDataParam("apLibraryMavenSnippet") String apLibraryMavenSnippet,
                                                    @FormDataParam("apResourceId") String apResourceId,
                                                    @FormDataParam("apLibraryResourceId") String apLibraryResourceId,
                                                    @FormDataParam("managedLibraryName") String managedLibraryName,
                                                    @FormDataParam(PLANS_ATTRIBUTES) String plansAttributesAsString,
                                                    @FormDataParam(FUNCTIONS_ATTRIBUTES) String functionsAttributesAsString,
                                                    @FormDataParam(TOKEN_SELECTION_CRITERIA) String tokenSelectionCriteriaAsString,
                                                    @FormDataParam(EXECUTE_FUNCTIONS_LOCALLY) boolean executeFunctionsLocally,
                                                    @FormDataParam(DEPENDENCIES_PROJECT_NAME) String dependenciesProjectName,
                                                    @DefaultValue("false") @FormDataParam("asyncDeployment") boolean asyncDeployment) {
        // In the asynchronous case, the uploaded streams have to be buffered into temp files *on the request thread*.
        // This is required because the multipart input streams are bound to the HTTP request and would be closed by the
        // time the background task reads them.
        // The buffered temp files are owned by the scheduled task (which cleans them up in its own finally block);
        // until the task has been successfully scheduled we are responsible for cleaning them up ourselves. The
        // 'taskScheduled' flag together with the finally block guarantees this happens for any failure on the request
        // thread - including unexpected runtime exceptions and a failure while scheduling the task itself.
        final List<InputStreamToTempFileDownloader.TempFile> tempFiles = new ArrayList<>();
        final List<AutomationPackageFileSource> sources = new ArrayList<>();
        boolean taskScheduled = false;
        try {
            final ParsedRequestParameters parsedRequestParameters = getParsedRequestParameters(uploadedInputStream, fileDetail, apMavenSnippet, apLibraryInputStream,
                apLibraryFileDetail, apLibraryMavenSnippet, apResourceId, apLibraryResourceId, managedLibraryName,
                plansAttributesAsString, functionsAttributesAsString, tokenSelectionCriteriaAsString);
            addIfNotNull(sources, parsedRequestParameters.apFileSource);
            addIfNotNull(sources, parsedRequestParameters.apLibrarySource);

            if (!asyncDeployment) {
                // Legacy synchronous path for clients that cannot poll the async task: run the deployment inline (the
                // multipart streams are still open on the request thread, so no buffering is needed) and return the
                // result directly. The 'finally' below cleans up since taskScheduled stays false.
                AutomationPackageUpdateResult result = deployAutomationPackage(parsedRequestParameters, async, apVersion,
                    activationExpression, forceRefreshOfSnapshots, executeFunctionsLocally, dependenciesProjectName);
                return Response.ok(result).build();
            }

            addIfNotNull(tempFiles, bufferUploadedStream(parsedRequestParameters.apFileSource));
            addIfNotNull(tempFiles, bufferUploadedStream(parsedRequestParameters.apLibrarySource));

            AsyncTaskStatus<AutomationPackageUpdateResult> taskStatus = scheduleAsyncTaskWithinSessionContext(h -> {
                try {
                    logger.info("Starting the automation package deployment (task id: {})", h.getId());
                    AutomationPackageUpdateResult result = deployAutomationPackage(parsedRequestParameters, async, apVersion,
                        activationExpression, forceRefreshOfSnapshots, executeFunctionsLocally, dependenciesProjectName);
                    logger.info("Completed the automation package deployment (task id: {})", h.getId());
                    return result;
                } finally {
                    closeSourcesQuietly(sources);
                    cleanupBufferedUploads(tempFiles);
                }
            });
            taskScheduled = true;
            logger.info("Automation package deployment scheduled (task id: {})", taskStatus.getId());
            return Response.ok(taskStatus).build();
        } catch (AutomationPackageManagerException e) {
            throw new ControllerServiceException(e.getMessage(), e);
        } catch (IOException e) {
            throw new ControllerServiceException("Unable to buffer the uploaded automation package content: " + e.getMessage());
        } finally {
            if (!taskScheduled) {
                closeSourcesQuietly(sources);
                cleanupBufferedUploads(tempFiles);
            }
        }
    }

    private AutomationPackageUpdateResult deployAutomationPackage(ParsedRequestParameters parsedRequestParameters, boolean async,
                                                                  String apVersion, String activationExpression,
                                                                  boolean forceRefreshOfSnapshots, boolean executeFunctionsLocally,
                                                                  String dependenciesProjectName) {
        AutomationPackageUpdateParameter updateParameters = getAutomationPackageUpdateParameterBuilder()
            .withApSource(parsedRequestParameters.apFileSource).withApLibrarySource(parsedRequestParameters.apLibrarySource)
            .withVersionName(apVersion).withActivationExpression(activationExpression)
            .withAsync(async).withForceRefreshOfSnapshots(forceRefreshOfSnapshots)
            .withPlansAttributes(parsedRequestParameters.plansAttributes).withFunctionsAttributes(parsedRequestParameters.functionsAttributes)
            .withTokenSelectionCriteria(parsedRequestParameters.tokenSelectionCriteria).withExecuteFunctionsLocally(executeFunctionsLocally)
            .withDependenciesProjectName(dependenciesProjectName)
            .build();
        AutomationPackageUpdateResult result = automationPackageManager.createOrUpdateAutomationPackage(updateParameters);
        auditLog("create-or-update", result.getId());
        return result;
    }

    /**
     * Buffers the uploaded stream of the given source (if any) into a temp file and replaces the source's stream with
     * a fresh stream over that temp file, so that it can safely be consumed after the request thread has returned.
     *
     * @return the created temp file to be cleaned up once the deployment completed, or {@code null} if the source has no uploaded stream
     */
    private InputStreamToTempFileDownloader.TempFile bufferUploadedStream(AutomationPackageFileSource source) throws IOException {
        if (source == null || source.getMode() != AutomationPackageFileSource.Mode.INPUT_STREAM) {
            return null;
        }
        String fileName = source.getFileName() != null ? source.getFileName() : "automation-package";
        InputStreamToTempFileDownloader.TempFile tempFile;
        try (InputStream in = source.getInputStream()) {
            tempFile = InputStreamToTempFileDownloader.copyStreamToTempFile(in, fileName);
        }
        source.setInputStream(new FileInputStream(tempFile.getTempFile()), source.getFileName());
        return tempFile;
    }

    private static <T> void addIfNotNull(List<T> list, T element) {
        if (element != null) {
            list.add(element);
        }
    }

    private static void cleanupBufferedUploads(List<InputStreamToTempFileDownloader.TempFile> tempFiles) {
        tempFiles.forEach(InputStreamToTempFileDownloader::cleanupTempFiles);
    }

    private static void closeSourcesQuietly(List<AutomationPackageFileSource> sources) {
        sources.forEach(AutomationPackageServices::closeSourceQuietly);
    }

    private static void closeSourceQuietly(AutomationPackageFileSource source) {
        if (source != null && source.getInputStream() != null) {
            try {
                source.getInputStream().close();
            } catch (IOException ignored) {
                // best effort: the temp file cleanup will report any leftover
            }
        }
    }

    private ParsedRequestParameters getParsedRequestParameters(InputStream uploadedInputStream, FormDataContentDisposition fileDetail,
                                                               String apMavenSnippet, InputStream apLibraryInputStream, FormDataContentDisposition apLibraryFileDetail,
                                                               String apLibraryMavenSnippet, String apResourceId, String apLibraryResourceId, String managedLibraryName,
                                                               String plansAttributesAsString, String functionsAttributesAsString, String tokenSelectionCriteriaAsString) {
        AutomationPackageFileSource apFileSource = getApFileSource(uploadedInputStream, fileDetail,
            apMavenSnippet, apResourceId);
        AutomationPackageFileSource apLibrarySource = getLibraryFileSource(apLibraryInputStream, apLibraryFileDetail,
            apLibraryMavenSnippet, apLibraryResourceId, managedLibraryName);

        Map<String, String> plansAttributes = deserializeFormDataParamToMapOfStrings(plansAttributesAsString, PLANS_ATTRIBUTES);
        Map<String, String> functionsAttributes = deserializeFormDataParamToMapOfStrings(functionsAttributesAsString, FUNCTIONS_ATTRIBUTES);
        Map<String, String> tokenSelectionCriteria = deserializeFormDataParamToMapOfStrings(tokenSelectionCriteriaAsString, TOKEN_SELECTION_CRITERIA);
        return new ParsedRequestParameters(apFileSource, apLibrarySource, plansAttributes, functionsAttributes, tokenSelectionCriteria);
    }

    private static class ParsedRequestParameters {
        public final AutomationPackageFileSource apFileSource;
        public final AutomationPackageFileSource apLibrarySource;
        public final Map<String, String> plansAttributes;
        public final Map<String, String> functionsAttributes;
        public final Map<String, String> tokenSelectionCriteria;

        public ParsedRequestParameters(AutomationPackageFileSource apFileSource, AutomationPackageFileSource apLibrarySource, Map<String, String> plansAttributes, Map<String, String> functionsAttributes, Map<String, String> tokenSelectionCriteria) {
            this.apFileSource = apFileSource;
            this.apLibrarySource = apLibrarySource;
            this.plansAttributes = plansAttributes;
            this.functionsAttributes = functionsAttributes;
            this.tokenSelectionCriteria = tokenSelectionCriteria;
        }
    }

    private Map<String, String> deserializeFormDataParamToMapOfStrings(String stringValue, String fieldName) {
        if (stringValue != null) {
            ObjectMapper objectMapper = new ObjectMapper();
            try {
                return objectMapper.readValue(stringValue, new TypeReference<Map<String, String>>() {
                });
            } catch (JsonProcessingException e) {
                throw new AutomationPackageManagerException("Cannot deserialize " + fieldName + ". Reason: " + e.getMessage());
            }
        }
        return null;
    }

    @GET
    @Path("/schema")
    @Produces(MediaType.APPLICATION_JSON)
    public String getAutomationPackageDescriptorSchema() {
        return automationPackageManager.getDescriptorJsonSchema();
    }

    @GET
    @Path("{id}/entities")
    @Produces(MediaType.APPLICATION_JSON)
    @Secured(right = "automation-package-read")
    public Map<String, List<? extends AbstractOrganizableObject>> listEntities(@PathParam("id") String id) {
        try {
            ObjectId automationPackageId = new ObjectId(id);
            // Fails if the automation package is not readable, e.g. belongs to another project
            automationPackageManager.getAutomationPackageById(automationPackageId, getObjectPredicate());
            return automationPackageManager.getAllEntities(automationPackageId);
        } catch (AutomationPackageManagerException e) {
            throw new ControllerServiceException(e.getMessage());
        }
    }

    /**
     * Removes the automation package dependencies from the targets of a bulk operation. They are managed through the
     * automation packages declaring them.
     */
    private void excludeDependencies(TableBulkOperationRequest request) {
        // Without table parameters, the table filter hides the automation package dependencies
        request.setTableParameters(null);
        if (request.getIds() != null) {
            AutomationPackageAccessor automationPackageAccessor = automationPackageManager.getAutomationPackageAccessor();
            request.setIds(request.getIds().stream()
                .filter(id -> {
                    AutomationPackage automationPackage = ObjectId.isValid(id) ? automationPackageAccessor.get(id) : null;
                    return automationPackage == null || !automationPackage.isDependency();
                })
                .collect(Collectors.toList()));
        }
    }

    @POST
    @Path("/bulk/delete")
    @Consumes(MediaType.APPLICATION_JSON)
    @Secured(right = "automation-package-delete")
    public AsyncTaskStatus<TableBulkOperationReport> bulkDelete(TableBulkOperationRequest request) {
        Consumer<String> consumer = this::deleteSingleAutomationPackage;
        excludeDependencies(request);
        return scheduleAsyncTaskWithinSessionContext(h ->
            tableService.performBulkOperation(AutomationPackageEntity.entityName, request, consumer, getSession()));
    }

    @POST
    @Path("/resources")
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    @Secured(right = "automation-package-write")
    public String createNewAutomationPackageResource(@FormDataParam("resourceType") String resourceType,
                                                     @FormDataParam("file") InputStream uploadedInputStream,
                                                     @FormDataParam("file") FormDataContentDisposition fileDetail,
                                                     @FormDataParam("mavenSnippet") String mavenSnippet,
                                                     @FormDataParam("managedLibraryName") String managedLibraryName) {
        try {
            AutomationPackageUpdateParameter automationPackageUpdateParameter = createAutomationPackageUpdateParameterBuilder().build();
            Resource resource = automationPackageManager.createAutomationPackageResource(
                resourceType,
                getLibraryFileSource(uploadedInputStream, fileDetail, mavenSnippet, null, null),
                managedLibraryName,
                automationPackageUpdateParameter
            );
            auditLog("create", resource);
            return resource == null ? null : resource.getId().toHexString();
        } catch (AutomationPackageAccessException ex) {
            throw new ControllerServiceException(HttpStatus.SC_FORBIDDEN, ex.getMessage());
        } catch (AutomationPackageManagerException e) {
            throw new ControllerServiceException(e.getMessage(), e);
        }
    }

    @POST
    @Path("/library")
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    @Secured(right = "automation-package-write")
    public AutomationPackageUpdateResult deployAutomationPackageLibrary(@FormDataParam("file") InputStream uploadedInputStream,
                                                                        @FormDataParam("file") FormDataContentDisposition fileDetail,
                                                                        @FormDataParam("mavenSnippet") String mavenSnippet,
                                                                        @FormDataParam("managedLibraryName") String managedLibraryName) {
        try {
            AutomationPackageUpdateParameter automationPackageUpdateParameter = createAutomationPackageUpdateParameterBuilder().build();
            //in case of managed library we first determine if we are creating a new one or updating an existing one, otherwise we always create a new library
            boolean managedLibrary = !StringUtils.isBlank(managedLibraryName);
            String resourceType = (managedLibrary) ? ResourceManager.RESOURCE_TYPE_AP_MANAGED_LIBRARY : ResourceManager.RESOURCE_TYPE_AP_LIBRARY;
            Resource updated = null;
            AutomationPackageUpdateStatus status = null;
            if (managedLibrary) {
                Resource existingResource = automationPackageManager.getResourceManager().getResourceByNameAndType(managedLibraryName, resourceType, getObjectPredicate());
                if (existingResource != null) {
                    updated = automationPackageManager.updateAutomationPackageManagedLibrary(existingResource.getId().toHexString(),
                        getLibraryFileSource(uploadedInputStream, fileDetail, mavenSnippet, null, null),
                        managedLibraryName,
                        automationPackageUpdateParameter);
                    status = AutomationPackageUpdateStatus.UPDATED;
                    auditLog("deploy(update)", updated);
                }
            }
            //If it's not a managed library or if it's a new managed library we use the create method
            if (!managedLibrary || updated == null) {
                updated = automationPackageManager.createAutomationPackageResource(
                    resourceType,
                    getLibraryFileSource(uploadedInputStream, fileDetail, mavenSnippet, null, null),
                    managedLibraryName,
                    automationPackageUpdateParameter
                );
                status = AutomationPackageUpdateStatus.CREATED;
                auditLog("deploy(create)", updated);
            }
            return new AutomationPackageUpdateResult(status, updated.getId(), new ConflictingAutomationPackages(), Set.of());
        } catch (AutomationPackageAccessException ex) {
            throw new ControllerServiceException(HttpStatus.SC_FORBIDDEN, ex.getMessage());
        } catch (AutomationPackageManagerException e) {
            throw new ControllerServiceException(e.getMessage(), e);
        }
    }

    @POST
    @Path("/resources/{id}")
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    @Secured(right = "automation-package-write")
    public String updateAutomationPackageResource(@PathParam("id") String id,
                                                  @FormDataParam("file") InputStream uploadedInputStream,
                                                  @FormDataParam("file") FormDataContentDisposition fileDetail,
                                                  @FormDataParam("mavenSnippet") String mavenSnippet,
                                                  @FormDataParam("newManagedLibraryName") String newManagedLibraryName) {
        try {
            AutomationPackageUpdateParameter automationPackageUpdateParameter = createAutomationPackageUpdateParameterBuilder()
                .withForceRefreshOfSnapshots(true).build();
            Resource resource = automationPackageManager.updateAutomationPackageManagedLibrary(
                id,
                getLibraryFileSource(uploadedInputStream, fileDetail, mavenSnippet, null, null),
                newManagedLibraryName,
                automationPackageUpdateParameter
            );
            auditLog("update", resource);
            return resource == null ? null : resource.getId().toHexString();
        } catch (AutomationPackageAccessException ex) {
            throw new ControllerServiceException(HttpStatus.SC_FORBIDDEN, ex.getMessage());
        } catch (AutomationPackageManagerException e) {
            throw new ControllerServiceException(e.getMessage(), e);
        }
    }

    @POST
    @Path("/{id}/refresh")
    @Produces(MediaType.APPLICATION_JSON)
    @Secured(right = "automation-package-write")
    public RefreshResourceResult refreshAutomationPackage(@PathParam("id") String automationPackageId) {
        try {
            // An automation package dependency can be refreshed too, e.g. to download its files again if they were removed
            AutomationPackage automationPackage = getAutomationPackage(automationPackageId);
            assertEntityIsEditableInContext(automationPackage);
            if (automationPackage.getAutomationPackageResource() == null) {
                throw new ControllerServiceException("The Automation Package (" + automationPackageId +
                    ") has no package defined and cannot be refreshed. This is the case for Automation Package deployed before Step 29.0");
            }
            if (!FileResolver.isResource(automationPackage.getAutomationPackageResource())) {
                throw new ControllerServiceException("The Automation Package (" + automationPackageId + ") cannot be refreshed because the resource path of his package file is invalid '" +
                    automationPackage.getAutomationPackageResource() + "'. Resource paths should be in the format 'resource:<id>'.");
            }
            return refreshResourceAndLinkedPackages(FileResolver.resolveResourceId(automationPackage.getAutomationPackageResource()));
        } catch (AutomationPackageAccessException ex) {
            throw new ControllerServiceException(HttpStatus.SC_FORBIDDEN, ex.getMessage());
        } catch (AutomationPackageManagerException e) {
            throw new ControllerServiceException(e.getMessage(), e);
        }
    }

    @POST
    @Path("/bulk/refresh")
    @Consumes(MediaType.APPLICATION_JSON)
    @Secured(right = "automation-package-write")
    public AsyncTaskStatus<TableBulkOperationReport> bulkRefresh(TableBulkOperationRequest request) {
        Consumer<String> consumer = this::refreshAutomationPackage;
        excludeDependencies(request);
        return scheduleAsyncTaskWithinSessionContext(h ->
            tableService.performBulkOperation(AutomationPackageEntity.entityName, request, consumer, getSession()));
    }

    @POST
    @Path("/resources/{id}/refresh")
    @Produces(MediaType.APPLICATION_JSON)
    @Secured(right = "automation-package-write")
    public RefreshResourceResult refreshAutomationPackageResource(@PathParam("id") String resourceId) {
        try {
            return refreshResourceAndLinkedPackages(resourceId);
        } catch (AutomationPackageAccessException ex) {
            throw new ControllerServiceException(HttpStatus.SC_FORBIDDEN, ex.getMessage());
        } catch (AutomationPackageManagerException e) {
            throw new ControllerServiceException(e.getMessage(), e);
        }
    }

    private RefreshResourceResult refreshResourceAndLinkedPackages(String resourceId) {
        AutomationPackageUpdateParameter automationPackageUpdateParameter = createAutomationPackageUpdateParameterBuilder()
            .withForceRefreshOfSnapshots(true).build();
        RefreshResourceResult refreshResourceResult = automationPackageManager.getAutomationPackageResourceManager().refreshResourceAndLinkedPackages(resourceId, automationPackageUpdateParameter, automationPackageManager);
        if (!refreshResourceResult.isFailed()) {
            auditLogForResource("refresh", resourceId);
        }
        return refreshResourceResult;
    }

    private AutomationPackageUpdateParameterBuilder createAutomationPackageUpdateParameterBuilder() {
        return new AutomationPackageUpdateParameterBuilder()
            .withEnricher(getObjectEnricher())
            .withObjectPredicate(getObjectPredicate())
            .withWriteAccessValidator(getWriteAccessValidator())
            .withActorUser(getUser());
    }

    @POST
    @Path("/resources/bulk/delete")
    @Produces(MediaType.APPLICATION_JSON)
    @Consumes(MediaType.APPLICATION_JSON)
    @Secured(right = "automation-package-delete")
    public AsyncTaskStatus<TableBulkOperationReport> bulkDeleteAutomationPackageResource(TableBulkOperationRequest request) {
        Consumer<String> consumer = resourceId -> {
            try {
                automationPackageManager.getAutomationPackageResourceManager().deleteResource(resourceId, getWriteAccessValidator());
                auditLogForResource("delete", resourceId);
            } catch (AutomationPackageUnsupportedResourceTypeException e) {
                throw new BulkOperationWarningException(e.getMessage());
            }
        };
        return scheduleAsyncTaskWithinSessionContext(h ->
            tableService.performBulkOperation(EntityConstants.resources, request, consumer, getSession()));
    }

    @POST
    @Path("/resources/bulk/refresh")
    @Produces(MediaType.APPLICATION_JSON)
    @Consumes(MediaType.APPLICATION_JSON)
    @Secured(right = "automation-package-write")
    public AsyncTaskStatus<TableBulkOperationReport> bulkRefreshAutomationPackageResource(TableBulkOperationRequest request) {
        Consumer<String> consumer = this::refreshResourceAndLinkedPackages;
        return scheduleAsyncTaskWithinSessionContext(h ->
            tableService.performBulkOperation(EntityConstants.resources, request, consumer, getSession()));
    }

    @DELETE
    @Path("/resources/{id}")
    @Secured(right = "automation-package-delete")
    public void deleteAutomationPackageResource(@PathParam("id") String resourceId) {
        try {
            automationPackageManager.getAutomationPackageResourceManager().deleteResource(resourceId, getWriteAccessValidator());
            auditLogForResource("delete", resourceId);
        } catch (AutomationPackageAccessException ex) {
            throw new ControllerServiceException(HttpStatus.SC_FORBIDDEN, ex.getMessage());
        } catch (AutomationPackageManagerException | AutomationPackageUnsupportedResourceTypeException e) {
            throw new ControllerServiceException(e.getMessage(), e);
        }
    }

    @GET
    @Path("/resources/{id}/automation-packages")
    @Produces(MediaType.APPLICATION_JSON)
    @Secured(right = "automation-package-read")
    public List<AutomationPackage> getLinkedAutomationPackagesForResource(@PathParam("id") String resourceId) {
        try {
            return automationPackageManager.getAutomationPackageResourceManager().findAutomationPackagesByResourceId(resourceId, List.of());
        } catch (AutomationPackageAccessException ex) {
            throw new ControllerServiceException(HttpStatus.SC_FORBIDDEN, ex.getMessage());
        } catch (AutomationPackageManagerException e) {
            throw new ControllerServiceException(e.getMessage(), e);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // apResource services
    //
    // Files embedded in an automation package are not uploaded as Step resources anymore: they stay
    // in the package and are referenced as 'apResource:<apId>:<relativePath>'. The three services
    // below are the client side counterpart of that scheme - build a reference, download the content
    // of a reference, and browse a package to pick one. The reference format is assembled and parsed
    // here and never by the clients.
    // ---------------------------------------------------------------------------------------------

    /**
     * Builds the {@code apResource:} reference of a file of an automation package, for the case where
     * the user types the relative path by hand rather than picking it from the file browser.
     *
     * @param apId         the id of the automation package the file belongs to
     * @param relativePath the path of the file, relative to the root of the automation package
     * @return the reference to be stored in the referencing entity
     */
    @GET
    @Path("/ap-resources/reference")
    @Produces(MediaType.TEXT_PLAIN)
    @Secured(right = "automation-package-read")
    public String getApResourceReference(@QueryParam("apId") String apId, @QueryParam("path") String relativePath) {
        if (apId == null || apId.isBlank()) {
            throw badRequest("The query parameter 'apId' must be provided");
        }
        if (relativePath == null || relativePath.isBlank()) {
            throw badRequest("The query parameter 'path' must be provided");
        }
        // the path is not required to exist (yet), but it must be a valid archive relative path
        String normalizedPath = normalizeApRelativePath(relativePath);
        // the package must be visible in the current context, even though nothing of it is read here
        if (FileResolver.LOCAL_AP_ID.equals(apId)) {
            currentlyEditedAutomationPackageDirectory();
        } else {
            getAutomationPackage(apId);
        }
        return FileResolver.createPathForApResource(apId, normalizedPath);
    }

    /**
     * Downloads the content of a file of an automation package, the {@code apResource:} counterpart of
     * {@code GET /resources/{id}/content}.
     * <p>
     * The entry is streamed straight out of the package: unlike an execution, a download must neither
     * populate nor rely on the apResource cache.
     *
     * @param reference the {@code apResource:<apId>:<relativePath>} reference to download, as held
     *                  by the referencing entity. Alternatively {@code apId} and {@code path} can
     *                  be provided separately.
     * @param inline    whether the content should be served as {@code inline} rather than as an
     *                  attachment
     */
    @GET
    @Path("/ap-resources/content")
    @Produces(MediaType.APPLICATION_OCTET_STREAM)
    @Secured(right = "automation-package-read")
    public Response getApResourceContent(@QueryParam("reference") String reference,
                                         @QueryParam("apId") String apId,
                                         @QueryParam("path") String relativePath,
                                         @QueryParam("inline") boolean inline) {
        ApResourceTarget target = resolveApResourceTarget(reference, apId, relativePath);
        if (target.relativePath() == null || target.relativePath().isBlank()) {
            throw badRequest("The path of the apResource to download must be provided");
        }
        File archiveFile = getAutomationPackageArchiveFile(target.apId());
        ApResourceBrowser.ApResourceStream stream = openApResource(target, archiveFile);
        return ApResourceContentResponse.of(stream, inline);
    }

    /**
     * Lists the content of one directory of an automation package, to let the user pick a file to be
     * referenced.
     *
     * @param reference the {@code apResource:<apId>:<relativePath>} reference the browser should open
     *                  at, typically the value currently held by the edited field. Alternatively
     *                  {@code apId} and {@code path} can be provided separately, {@code path} being
     *                  optional and defaulting to the root of the package.
     * @param filesOnly whether directories should be left out of the listing
     * @param dirsOnly  whether files should be left out of the listing
     * @return the content of the directory itself if the path points to a directory, and of its parent
     * directory if it points to a file, so that the client can preselect that file. The directory that
     * was effectively listed is reported by {@link DirectoryListing#path()}.
     */
    @GET
    @Path("/ap-resources/browse")
    @Produces(MediaType.APPLICATION_JSON)
    @Secured(right = "automation-package-read")
    public DirectoryListing browseApResources(@QueryParam("reference") String reference,
                                              @QueryParam("apId") String apId,
                                              @QueryParam("path") String relativePath,
                                              @QueryParam("filesOnly") @DefaultValue("false") boolean filesOnly,
                                              @QueryParam("dirsOnly") @DefaultValue("false") boolean dirsOnly) {
        ApResourceTarget target = resolveApResourceTarget(reference, apId, relativePath);
        File archiveFile = getAutomationPackageArchiveFile(target.apId());
        try {
            return ApResourceBrowser.browse(archiveFile, target.relativePath(),
                path -> FileResolver.createPathForApResource(target.apId(), path),
                ApResourceBrowser.EntryFilter.of(filesOnly, dirsOnly));
        } catch (ApResourceNotFoundException e) {
            throw new ControllerServiceException(HttpStatus.SC_NOT_FOUND, e.getMessage());
        } catch (IllegalArgumentException e) {
            throw badRequest(e.getMessage());
        }
    }

    private record ApResourceTarget(String apId, String relativePath) {
    }

    /**
     * Accepts the apResource to work on either as a whole reference - the form the referencing
     * entities hold and the clients pass around - or as an explicit id and path pair, for the case
     * where no reference exists yet.
     */
    private ApResourceTarget resolveApResourceTarget(String reference, String apId, String relativePath) {
        boolean hasReference = reference != null && !reference.isBlank();
        boolean hasApId = apId != null && !apId.isBlank();
        if (hasReference) {
            if (hasApId) {
                throw badRequest("The query parameters 'reference' and 'apId' are mutually exclusive");
            }
            if (!FileResolver.isApResource(reference)) {
                throw badRequest("Invalid apResource reference: '" + reference
                    + "'. References must be given in the format 'apResource:<apId>:<relativePath>'.");
            }
            try {
                return new ApResourceTarget(FileResolver.extractApId(reference), FileResolver.extractApRelativePath(reference));
            } catch (IllegalArgumentException e) {
                throw badRequest(e.getMessage());
            }
        }
        if (!hasApId) {
            throw badRequest("Either the query parameter 'reference' or the query parameter 'apId' must be provided");
        }
        return new ApResourceTarget(apId, relativePath);
    }

    private ApResourceBrowser.ApResourceStream openApResource(ApResourceTarget target, File archiveFile) {
        try {
            return ApResourceBrowser.openEntry(archiveFile, target.relativePath());
        } catch (ApResourceNotFoundException e) {
            throw new ControllerServiceException(HttpStatus.SC_NOT_FOUND, e.getMessage());
        } catch (IllegalArgumentException e) {
            throw badRequest(e.getMessage());
        }
    }

    /**
     * Resolves the archive file of a deployed automation package, after having checked that the
     * package is visible in the current context — or, for the {@code local} id, the directory of the
     * package currently open in the editor, which {@link ApResourceBrowser} browses like any archive.
     */
    private File getAutomationPackageArchiveFile(String apId) {
        if (FileResolver.LOCAL_AP_ID.equals(apId)) {
            return currentlyEditedAutomationPackageDirectory();
        }
        AutomationPackage automationPackage = getAutomationPackage(apId);
        String archiveReference = automationPackage.getAutomationPackageResource();
        if (archiveReference == null) {
            throw new ControllerServiceException(HttpStatus.SC_NOT_FOUND, "The automation package " + apId
                + " has no package file. This is the case for automation packages deployed before Step 29.0");
        }
        File archiveFile = getContext().getFileResolver().resolve(archiveReference);
        if (archiveFile == null || !archiveFile.exists()) {
            throw new ControllerServiceException(HttpStatus.SC_NOT_FOUND, "The package file of the automation package "
                + apId + " could not be resolved from the reference " + archiveReference);
        }
        return archiveFile;
    }

    /**
     * @return the directory of the automation package currently open in the editor
     * @throws ControllerServiceException 400 on a distribution that has no editor — {@code local} is
     *                                    then simply not a package id — and 409 when the editor has no
     *                                    package open, which is a state problem rather than a
     *                                    malformed request: the very same call succeeds once one is
     *                                    opened
     */
    private File currentlyEditedAutomationPackageDirectory() {
        LocalAutomationPackageDirectoryProvider provider = getContext().get(LocalAutomationPackageDirectoryProvider.class);
        if (provider == null) {
            throw badRequest("'" + FileResolver.LOCAL_AP_ID + "' is not a valid automation package id here. "
                + "It references the automation package open in Step Studio.");
        }
        java.nio.file.Path directory = provider.getCurrentAutomationPackageDirectory();
        if (directory == null) {
            throw new ControllerServiceException(HttpStatus.SC_CONFLICT,
                "No automation package is currently open in the editor");
        }
        return directory.toFile();
    }

    private String normalizeApRelativePath(String relativePath) {
        try {
            return FileResolver.normalizeApRelativePath(relativePath);
        } catch (IllegalArgumentException e) {
            throw badRequest(e.getMessage());
        }
    }

    private static ControllerServiceException badRequest(String message) {
        return new ControllerServiceException(HttpStatus.SC_BAD_REQUEST, message);
    }
}
