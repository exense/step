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
package step.automation.packages.execution;

import org.bson.types.ObjectId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import step.artefacts.CallPlan;
import step.artefacts.TestCase;
import step.artefacts.TestSet;
import step.automation.packages.*;
import step.automation.packages.accessor.AutomationPackageAccessor;
import step.automation.packages.accessor.LayeredAutomationPackageAccessor;
import step.automation.packages.library.AutomationPackageLibraryProvider;
import step.core.accessors.AbstractOrganizableObject;
import step.core.accessors.Accessor;
import step.core.accessors.LayeredAccessor;
import step.core.artefacts.AbstractArtefact;
import step.core.artefacts.reports.ReportNodeStatus;
import step.core.execution.ExecutionContext;
import step.core.execution.ExecutionContextBindings;
import step.core.execution.model.ExecutionParameters;
import step.core.execution.model.IsolatedAutomationPackageExecutionParameters;
import step.core.maven.MavenArtifactIdentifier;
import step.core.objectenricher.ObjectEnricher;
import step.core.objectenricher.ObjectPredicate;
import step.core.plans.InMemoryPlanAccessor;
import step.core.plans.LayeredPlanAccessor;
import step.core.plans.Plan;
import step.core.plans.PlanAccessor;
import step.core.plans.PlanFilter;
import step.core.plans.builder.PlanBuilder;
import step.core.plans.filters.*;
import step.core.repositories.*;
import step.expressions.ExpressionHandler;
import step.functions.Function;
import step.functions.accessor.FunctionAccessor;
import step.functions.type.FunctionTypeRegistry;
import step.repositories.ArtifactRepositoryConstants;
import step.repositories.TestSetTestRunsParser;
import step.resources.*;

import java.io.*;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static step.automation.packages.execution.IsolatedAutomationPackageRepository.CONTEXT_ID_CUSTOM_FIELD;
import static step.automation.packages.execution.IsolatedAutomationPackageRepository.LAST_EXECUTION_TIME_CUSTOM_FIELD;
import static step.core.objectenricher.WriteAccessValidator.NO_CHECKS_VALIDATOR;
import static step.planbuilder.BaseArtefacts.callPlan;

public abstract class RepositoryWithAutomationPackageSupport extends AbstractRepository {

    public static final Logger log = LoggerFactory.getLogger(RepositoryWithAutomationPackageSupport.class);

    public static final String AP_NAME = "apName";
    public static final String AP_ID = "apID";
    public static final String REPOSITORY_PARAM_CONTEXTID = "contextid";
    public static final String AP_NAME_CUSTOM_FIELD = "apName";

    public static final String CONFIGURATION_MAVEN_FOLDER = "repository.artifact.maven.folder";
    public static final String DEFAULT_MAVEN_FOLDER = "maven";

    public static final String PACKAGE_LIBRARY_MAVEN_SOURCE = "package-library-maven-source";

    private static final List<String> PLAN_FILTER_PARAMETERS = List.of(ArtifactRepositoryConstants.PARAM_INCLUDE_PLANS,
        ArtifactRepositoryConstants.PARAM_EXCLUDE_PLANS, ArtifactRepositoryConstants.PARAM_INCLUDE_CATEGORIES,
        ArtifactRepositoryConstants.PARAM_EXCLUDE_CATEGORIES);
    private static final int MAX_LISTED_PLANS = 10;

    // context id -> automation package manager (cache)
    protected final ConcurrentHashMap<String, PackageExecutionContext> sharedPackageExecutionContexts = new ConcurrentHashMap<>();
    protected final AutomationPackageManager manager;
    protected final FunctionTypeRegistry functionTypeRegistry;
    protected final FunctionAccessor functionAccessor;
    protected final PlanAccessor planAccessor;
    protected final ResourceManager resourceManager;
    protected final ExpressionHandler expressionHandler;

    public RepositoryWithAutomationPackageSupport(Set<String> canonicalRepositoryParameters,
                                                  AutomationPackageManager manager,
                                                  FunctionTypeRegistry functionTypeRegistry,
                                                  FunctionAccessor functionAccessor,
                                                  PlanAccessor planAccessor,
                                                  ResourceManager resourceManager,
                                                  ExpressionHandler expressionHandler) {
        super(canonicalRepositoryParameters);
        this.manager = manager;
        this.functionTypeRegistry = functionTypeRegistry;
        this.functionAccessor = functionAccessor;
        this.planAccessor = planAccessor;
        this.resourceManager = resourceManager;
        this.expressionHandler = expressionHandler;
    }

    protected boolean isLayeredAccessor(Accessor<?> accessor) {
        return accessor instanceof LayeredAccessor;
    }

    @Override
    public TestSetStatusOverview getTestSetStatusOverview(Map<String, String> repositoryParameters, ObjectPredicate objectPredicate, String actorUser) throws Exception {
        PackageExecutionContext ctx = null;
        try {
            File artifact = getArtifact(repositoryParameters, objectPredicate);

            // keyword library file is not required here
            ctx = createIsolatedPackageExecutionContext(null, objectPredicate, new ObjectId().toString(), new ObjectId().toString(),
                new AutomationPackageFile(artifact, null), false, null, actorUser);
            TestSetStatusOverview overview = new TestSetStatusOverview();
            overview.setRuns(getTestRuns(ctx, repositoryParameters, objectPredicate));
            return overview;
        } finally {
            if (ctx != null) {
                ctx.close();
            }
        }
    }

    @Override
    public ImportResult importArtefact(ExecutionContext context, Map<String, String> repositoryParameters) throws IOException {
        PackageExecutionContext ctx = null;

        ImportResult result = new ImportResult();
        try {
            try {
                ctx = getOrRestorePackageExecutionContext(consumeSharedContextId(context), repositoryParameters, context.getObjectEnricher(),
                    context.getObjectPredicate(), context.getExecutionParameters().getUserID());
                //If context is shared across multiple executions, it was created externally and will be closed by the creator,
                // otherwise it should be closed once the executions ends from the execution context
                if (!ctx.isShared()) {
                    context.put(PackageExecutionContext.class, ctx);
                }
            } catch (AutomationPackageManagerException e) {
                result.setErrors(List.of(e.getMessage()));
                return result;
            }
            AutomationPackage automationPackage = ctx.getAutomationPackage();
            AutomationPackageManager apManager = ctx.getAutomationPackageManager();
            Plan plan;

            boolean wrapped = false;
            if (!isWrapPlansIntoTestSet(repositoryParameters)) {
                // if we don't wrap into test set, we should have one and only filtered plan
                List<Plan> filteredPlans = getFilteredPackagePlans(automationPackage, repositoryParameters, ctx.getAutomationPackageManager()).collect(Collectors.toList());
                String packageName = automationPackage.getAttribute(AbstractOrganizableObject.NAME);
                if (filteredPlans.isEmpty()) {
                    result.setErrors(List.of("No plan to execute was found in the automation package '" + packageName + "': "
                        + describeNoMatchingPlan(repositoryParameters)));
                    return result;
                }
                if (filteredPlans.size() > 1) {
                    result.setErrors(List.of("Unable to determine which plan to execute in the automation package '" + packageName + "': "
                        + describeMatchingPlans(filteredPlans, repositoryParameters) + " An execution runs exactly one plan: refine the filters"
                        + " so that a single plan matches, or set " + ArtifactRepositoryConstants.PARAM_WRAP_PLANS_INTO_TEST_SET
                        + "=true to run all matching plans together in one test set."));
                    return result;
                }

                plan = filteredPlans.get(0);
            } else {
                plan = wrapAllPlansFromApToTestSet(ctx, repositoryParameters);
                wrapped = true;
            }

            if (plan == null) {
                // failed result
                result.setErrors(List.of("Automation package " + automationPackage.getAttribute(AbstractOrganizableObject.NAME) + " has no plan for execution"));
                return result;
            }

            return importPlanForExecutionWithinAp(context, result, plan, apManager, automationPackage, wrapped);
        } catch (Exception e) {
            log.error("Error while importing / parsing artifact for execution " + context.getExecutionId(), e);
            List<String> errors = new ArrayList<>();
            errors.add("Error while importing / parsing artifact: " + e.getMessage());
            result.setSuccessful(false);
            result.setErrors(errors);
            return result;
        }
    }

    /**
     * Returns the shared context id of the execution and removes it from its parameters, in the execution context and
     * in the persisted execution. Re-executions copying the parameters must not use the shared context, which was
     * created for another execution context (user, project...)
     */
    private static String consumeSharedContextId(ExecutionContext context) {
        String sharedContextId = context.getExecutionParameters().getSharedContextId();
        if (sharedContextId != null) {
            context.getExecutionParameters().setSharedContextId(null);
            context.getExecutionManager().updateExecution(e -> e.getExecutionParameters().setSharedContextId(null));
            if (log.isDebugEnabled()) {
                log.debug("Consumed shared context {} by execution {}", sharedContextId, context.getExecutionId());
            }
        }
        return sharedContextId;
    }

    @Override
    public void postExecution(ExecutionContext context, RepositoryObjectReference repositoryObjectReference) throws Exception {
        super.postExecution(context, repositoryObjectReference);
        RepositoryWithAutomationPackageSupport.PackageExecutionContext packageExecutionContext = context.get(RepositoryWithAutomationPackageSupport.PackageExecutionContext.class);
        if (packageExecutionContext != null) {
            try {
                packageExecutionContext.close();
            } catch (IOException e) {
                log.error("Unable to clean up the automation package context for execution {}", context.getExecutionId(), e);
            }
        }
    }

    protected AutomationPackageFile getAutomationPackageFileByResource(String contextId, Resource resource) {
        File file = null;

        ResourceRevisionFileHandle fileHandle = resourceManager.getResourceFile(resource.getId().toString());
        if (fileHandle != null) {
            file = fileHandle.getResourceFile();
        }
        if (file == null || !file.exists()) {
            if (!tryToReloadResourceFromMaven(resource)) {
                throw new AutomationPackageManagerException("Automation package file is not found for execution context " + contextId);
            }
        }

        updateLastExecution(resource);
        return new AutomationPackageFile(file, resource);
    }

    protected void updateLastExecution(Resource resource) {
        try {
            resource.addCustomField(LAST_EXECUTION_TIME_CUSTOM_FIELD, OffsetDateTime.now().format(DateTimeFormatter.ISO_DATE_TIME));
            resourceManager.saveResource(resource);
        } catch (IOException exception) {
            throw new AutomationPackageManagerException("Cannot update the execution time for automation package " + resource.getCustomField(AP_NAME_CUSTOM_FIELD));
        }
    }

    protected boolean isWrapPlansIntoTestSet(Map<String, String> repositoryParameters) {
        //By default, we wrap into test set if not specified otherwise
        return Boolean.parseBoolean(repositoryParameters.getOrDefault(ArtifactRepositoryConstants.PARAM_WRAP_PLANS_INTO_TEST_SET, "true"));
    }

    private Plan wrapAllPlansFromApToTestSet(PackageExecutionContext ctx, Map<String, String> repositoryParameters) {
        PlanBuilder planBuilder = PlanBuilder.create();
        TestSet testSet;
        String testSetNumberOfThread = repositoryParameters.get(ArtifactRepositoryConstants.PARAM_THREAD_NUMBER);
        if (testSetNumberOfThread == null || testSetNumberOfThread.isBlank()) {
            testSet = new TestSet();
        } else {
            testSet = new TestSet(Integer.parseInt(testSetNumberOfThread));
        }
        AutomationPackage ap = ctx.getAutomationPackage();
        testSet.addAttribute(AbstractArtefact.NAME, ap.getAttribute(AbstractOrganizableObject.NAME));

        planBuilder.startBlock(testSet);
        getFilteredPackagePlans(ap, repositoryParameters, ctx.getAutomationPackageManager()).forEach(plan -> {
            String name = getPlanName(plan);

            planBuilder.add(wrapCallPlanInTestCaseIfRequired(plan, name));
        });
        planBuilder.endBlock();

        return planBuilder.build();
    }

    /**
     * When wrapping the execution in a TestSet all plan should be called as Test case to benefit of all TestSet features
     * In the plan if already a test case just call it otherwise create a Test Case artefact doing the call plan
     *
     * @param plan         the plan to be called
     * @param testCaseName the name to be used when creating a test case
     * @return the artefact (Test case or direct call plan) to be added to the TestSet for this plan
     */
    protected AbstractArtefact wrapCallPlanInTestCaseIfRequired(Plan plan, String testCaseName) {
        AbstractArtefact root = plan.getRoot();
        CallPlan callPlan = callPlan(plan.getId().toString(), testCaseName);
        if (root instanceof TestCase) {
            return callPlan;
        } else {
            TestCase testCase = new TestCase();
            testCase.addAttribute(AbstractArtefact.NAME, testCaseName);
            testCase.addChild(callPlan);
            return testCase;
        }
    }

    protected PlanMultiFilter getPlanFilter(Map<String, String> repositoryParameters) {
        List<PlanFilter> multiFilter = new ArrayList<>();
        if (repositoryParameters.get(ArtifactRepositoryConstants.PARAM_INCLUDE_PLANS) != null) {
            multiFilter.add(new PlanByIncludedNamesFilter(parseList(repositoryParameters.get(ArtifactRepositoryConstants.PARAM_INCLUDE_PLANS))));
        }
        if (repositoryParameters.get(ArtifactRepositoryConstants.PARAM_EXCLUDE_PLANS) != null) {
            multiFilter.add(new PlanByExcludedNamesFilter(parseList(repositoryParameters.get(ArtifactRepositoryConstants.PARAM_EXCLUDE_PLANS))));
        }
        if (repositoryParameters.get(ArtifactRepositoryConstants.PARAM_INCLUDE_CATEGORIES) != null) {
            multiFilter.add(new PlanByIncludedCategoriesFilter(parseList(repositoryParameters.get(ArtifactRepositoryConstants.PARAM_INCLUDE_CATEGORIES))));
        }
        if (repositoryParameters.get(ArtifactRepositoryConstants.PARAM_EXCLUDE_CATEGORIES) != null) {
            multiFilter.add(new PlanByExcludedCategoriesFilter(parseList(repositoryParameters.get(ArtifactRepositoryConstants.PARAM_EXCLUDE_CATEGORIES))));
        }
        return new PlanMultiFilter(multiFilter);
    }

    /**
     * @return the plan filters set in the repository parameters, as "name=value" pairs. Null if none is set
     */
    private static String describePlanFilters(Map<String, String> repositoryParameters) {
        String filters = PLAN_FILTER_PARAMETERS.stream()
            .filter(parameter -> repositoryParameters.get(parameter) != null)
            .map(parameter -> parameter + "=" + repositoryParameters.get(parameter))
            .collect(Collectors.joining(", "));
        return filters.isEmpty() ? null : filters;
    }

    private static String describeNoMatchingPlan(Map<String, String> repositoryParameters) {
        String filters = describePlanFilters(repositoryParameters);
        return filters == null ? "it contains no plan."
            : "none of its plans match the filters of this execution (" + filters + ").";
    }

    private static String describeMatchingPlans(List<Plan> plans, Map<String, String> repositoryParameters) {
        String filters = describePlanFilters(repositoryParameters);
        List<String> names = plans.stream().map(p -> p.getAttribute(AbstractOrganizableObject.NAME)).collect(Collectors.toList());
        StringBuilder description = new StringBuilder();
        description.append(plans.size());
        description.append(filters == null ? " plans match, as no filter is set for this execution"
            : " plans match the filters of this execution (" + filters + ")");
        description.append(": ");
        description.append(names.stream().limit(MAX_LISTED_PLANS).map(name -> "'" + name + "'").collect(Collectors.joining(", ")));
        if (names.size() > MAX_LISTED_PLANS) {
            description.append("... and ").append(names.size() - MAX_LISTED_PLANS).append(" more");
        }
        description.append(".");
        if (new HashSet<>(names).size() < names.size()) {
            description.append(" Several plans of the package have the same name.");
        }
        return description.toString();
    }

    private List<String> parseList(String string) {
        return (string == null || string.isBlank()) ? new ArrayList<>() : Arrays.stream(string.split(",")).collect(Collectors.toList());
    }

    protected Stream<Plan> getFilteredPackagePlans(AutomationPackage ap, Map<String, String> repositoryParameters, AutomationPackageManager apManager) {
        PlanMultiFilter planFilter = getPlanFilter(repositoryParameters);
        return apManager.getPackagePlans(ap.getId()).stream().filter(p -> planFilter == null || planFilter.isSelected(p));
    }

    /**
     * When plans are wrapped into a test set, each filtered plan of the package is a test case. Otherwise, if the single
     * filtered plan is a {@link TestSet}, its test cases are parsed like for plans of the local repository.
     */
    protected List<TestRunStatus> getTestRuns(PackageExecutionContext ctx, Map<String, String> repositoryParameters, ObjectPredicate objectPredicate) {
        AutomationPackage ap = ctx.getAutomationPackage();
        AutomationPackageManager apManager = ctx.getAutomationPackageManager();
        List<Plan> plans = getFilteredPackagePlans(ap, repositoryParameters, apManager).collect(Collectors.toList());
        if (!isWrapPlansIntoTestSet(repositoryParameters) && plans.size() == 1 && TestSetTestRunsParser.isTestSet(plans.get(0))) {
            // Called plans are resolved within the package and its dependencies first, then among the globally available plans
            InMemoryPlanAccessor packagePlanAccessor = new InMemoryPlanAccessor();
            getPackageAndDependencyIds(ap).forEach(packageId -> apManager.getPackagePlans(packageId).forEach(packagePlanAccessor::save));
            Map<String, Object> bindings = ExecutionContextBindings.withAutomationPackage(null, ap.getId().toHexString(),
                apManager.getAutomationPackageAccessor());
            PlanAccessor testSetPlanAccessor = packagePlanAccessor;
            ObjectPredicate planPredicate = o -> true;
            if (planAccessor != null) {
                testSetPlanAccessor = new LayeredPlanAccessor(List.of(packagePlanAccessor, planAccessor));
                // Package plans are always visible, global plans only if they match the provided predicate
                planPredicate = o -> (o instanceof Plan && packagePlanAccessor.get(((Plan) o).getId()) != null)
                    || objectPredicate == null || objectPredicate.test(o);
            }
            return new TestSetTestRunsParser(testSetPlanAccessor, expressionHandler).getTestRuns(plans.get(0), planPredicate, bindings);
        }
        return plans.stream().map(plan -> new TestRunStatus(getPlanName(plan), getPlanName(plan), ReportNodeStatus.NORUN)).collect(Collectors.toList());
    }

    protected String getPlanName(Plan plan) {
        return plan.getAttributes().get(AbstractOrganizableObject.NAME);
    }

    public AutomationPackageFile getApFileForExecution(InputStream apInputStream, String inputStreamFileName,
                                                       IsolatedAutomationPackageExecutionParameters parameters,
                                                       ObjectId contextId, ObjectEnricher enricher, ObjectPredicate objectPredicate,
                                                       String actorUser, String resourceType) {
        // for files provided by artifact repository we don't store the file as resource, but just load the file from this repository
        RepositoryObjectReference repositoryObject = parameters.getOriginalRepositoryObject();
        if (repositoryObject == null) {
            throw new AutomationPackageManagerException("Unable to resolve AP file. Repository object is undefined");
        }
        File artifact = getArtifact(repositoryObject.getRepositoryParameters(), objectPredicate);
        return new AutomationPackageFile(artifact, null);
    }

    /**
     * @param sharedContextId the id of the shared context to be used, {@code null} if none. If it isn't available, a
     *                        new context is restored with its own id
     */
    protected PackageExecutionContext getOrRestorePackageExecutionContext(String sharedContextId, Map<String, String> repositoryParameters,
                                                                          ObjectEnricher enricher, ObjectPredicate predicate, String actorUser) {
        String contextId = repositoryParameters.get(REPOSITORY_PARAM_CONTEXTID);

        // Execution context can be created in-advance and shared between several plans
        PackageExecutionContext current = sharedContextId == null ? null : sharedPackageExecutionContexts.get(sharedContextId);
        if (current == null) {
            if (contextId == null) {
                contextId = new ObjectId().toString();
            }
            // Here we resolve the original AP file used for previous isolated execution and re-use it to create the execution context
            AutomationPackageFile apFile = restorePackageFile(contextId, repositoryParameters, predicate);

            // Restore keyword library file
            AutomationPackageFile kwLibFile = restoreLibraryFile(contextId, repositoryParameters, predicate);
            return createIsolatedPackageExecutionContext(
                enricher, predicate, contextId, new ObjectId().toString(), apFile, false,
                kwLibFile,
                actorUser
            );
        } else {
            return current;
        }
    }

    protected AutomationPackageFile restorePackageFile(String contextId, Map<String, String> repositoryParameters, ObjectPredicate objectPredicate) {
        File artifact = getArtifact(repositoryParameters, objectPredicate);
        if (artifact == null) {
            throw new AutomationPackageManagerException("Unable to resolve the requested Automation Package file in artifact repository " + this.getClass().getSimpleName() + " with parameters " + repositoryParameters);
        }
        return new AutomationPackageFile(artifact, null);
    }

    protected AutomationPackageFile restoreLibraryFile(String contextId, Map<String, String> repositoryParameters, ObjectPredicate objectPredicate) {
        String maven_source = repositoryParameters.get(PACKAGE_LIBRARY_MAVEN_SOURCE);
        if (maven_source != null && !maven_source.isBlank()) {
            AutomationPackageFileSource libraryFileSource = AutomationPackageFileSource.withMavenIdentifier(MavenArtifactIdentifier.fromShortString(maven_source));
            try {
                AutomationPackageLibraryProvider libraryProvider = manager.getAutomationPackageLibraryProvider(libraryFileSource, objectPredicate);
                return new AutomationPackageFile(libraryProvider.getAutomationPackageLibrary(), null);
            } catch (AutomationPackageReadingException e) {
                throw new AutomationPackageManagerException("Unable to resolve package library with maven source " + maven_source + ".", e, true);
            } catch (ManagedLibraryMissingException e) {
                throw new AutomationPackageManagerException("Unexpected exception while resolving library with maven coordinate " + maven_source + ".", e, true);
            }
        } else {
            List<Resource> foundResources = resourceManager.findManyByCriteria(
                Map.of("resourceType", ResourceManager.RESOURCE_TYPE_ISOLATED_AP_LIB,
                    "customFields." + CONTEXT_ID_CUSTOM_FIELD, contextId)
            );
            Resource resource = null;
            if (!foundResources.isEmpty()) {
                resource = foundResources.get(0);
            } else {
                return null;
            }
            return getAutomationPackageFileByResource(contextId, resource);
        }
    }

    protected boolean tryToReloadResourceFromMaven(Resource resource) {
        File file;
        if (resource.getOrigin() != null && resource.getOrigin().startsWith(MavenArtifactIdentifier.MVN_PREFIX)) {
            MavenArtifactIdentifier mavenArtifactIdentifier = MavenArtifactIdentifier.fromShortString(resource.getOrigin());
            if (mavenArtifactIdentifier.isSnapshot()) {
                log.warn("The maven artifact {} cannot be reloaded, because it is SNAPSHOT", mavenArtifactIdentifier.toStringRepresentation());
            } else {
                try {
                    // restore the automation package file from maven
                    file = MavenArtifactDownloader.getFile(manager.getMavenConfig(), mavenArtifactIdentifier, null).artifactFile;
                    try (FileInputStream fis = new FileInputStream(file)) {
                        resourceManager.saveResourceContent(resource.getId().toHexString(), fis, file.getName(), mavenArtifactIdentifier.toStringRepresentation(), resource.getCreationUser());
                        return true;
                    }
                } catch (InvalidResourceFormatException | IOException | AutomationPackageReadingException ex) {
                    throw new AutomationPackageManagerException("Cannot restore the file for from maven artifactory.", ex, true);
                }
            }
        }
        return false;
    }

    /**
     * @param contextId       the id of the context under which the AP and library files are stored for re-executions
     * @param sharedContextId the id of the created context instance. It identifies the context in the executions using
     *                        it when the context is shared (see {@link ExecutionParameters#getSharedContextId()})
     */
    public IsolatedPackageExecutionContext createIsolatedPackageExecutionContext(ObjectEnricher enricher, ObjectPredicate predicate,
                                                                                 String contextId, String sharedContextId, AutomationPackageFile apFile, boolean shared,
                                                                                 AutomationPackageFile keywordLibraryFile, String actorUser) {
        // prepare the isolated in-memory automation package manager with the only one automation package
        AutomationPackageManager inMemoryPackageManager = manager.createIsolated(
            new ObjectId(contextId), sharedContextId, functionTypeRegistry,
            functionAccessor
        );

        // create the automation package in the isolated manager. Its dependencies are deployed in the same manager
        ObjectId automationPackageId;
        try (FileInputStream fis = new FileInputStream(apFile.getFile());
             FileInputStream kwLibFis = (keywordLibraryFile != null && keywordLibraryFile.getFile() != null) ?
                 new FileInputStream(keywordLibraryFile.getFile()) : null) {
            // the apVersion is null (we always use the actual version), because we only create the isolated in-memory AP here
            AutomationPackageUpdateParameterBuilder paramBuilder = new AutomationPackageUpdateParameterBuilder()
                .withAllowUpdate(false)
                .withApSource(AutomationPackageFileSource.withInputStream(fis, apFile.getFile().getName()))
                .withEnricher(enricher).withObjectPredicate(predicate)
                .withWriteAccessValidator(NO_CHECKS_VALIDATOR) //this is read only and inMemory anyway
                .withActorUser(actorUser);

            if (kwLibFis != null) {
                paramBuilder.withApLibrarySource(AutomationPackageFileSource.withInputStream(kwLibFis, keywordLibraryFile.getFile().getName()));
            }
            automationPackageId = inMemoryPackageManager.createOrUpdateAutomationPackage(paramBuilder.build()).getId();
        } catch (IOException e) {
            throw new AutomationPackageManagerException("Cannot read the AP file: " + apFile.getFile().getName());
        }

        IsolatedPackageExecutionContext res = new IsolatedPackageExecutionContext(contextId, sharedContextId, inMemoryPackageManager,
            automationPackageId, shared);
        if (shared) {
            sharedPackageExecutionContexts.put(sharedContextId, res);
            if (log.isDebugEnabled()) {
                log.debug("Stored shared package execution context {}, new shared context cache size {}", sharedContextId, sharedPackageExecutionContexts.size());
            }
        }
        return res;
    }

    public void setApNameForResource(Resource resource, String apName) {
        resource.addCustomField(AP_NAME_CUSTOM_FIELD, apName);
    }

    protected ImportResult importPlanForExecutionWithinAp(ExecutionContext context, ImportResult result,
                                                          Plan plan, AutomationPackageManager apManager,
                                                          AutomationPackage automationPackage,
                                                          boolean fakeWrappedPlan) {
        result.setPlanId(plan.getId().toString());
        enrichPlan(context, plan);

        // the plan accessor in context should be layered with 'inMemory' accessor on the top to temporarily store
        // all plans from AP (in code below)
        PlanAccessor planAccessor = context.getPlanAccessor();
        if (!isLayeredAccessor(planAccessor)) {
            result.setErrors(List.of(planAccessor.getClass() + " is not layered"));
            return result;
        }

        planAccessor.save(plan);

        // save ALL plans from AP and its dependencies to the execution context to support the 'callPlan' artefact
        // (if some plan from the AP is call from 'callPlan', it should be saved in execution context)
        List<ObjectId> packageIds = getPackageAndDependencyIds(automationPackage);
        for (ObjectId packageId : packageIds) {
            for (Plan packagePlan : apManager.getPackagePlans(packageId)) {
                enrichPlan(context, packagePlan);
                planAccessor.save(packagePlan);
            }
        }

        // populate function accessor for execution context with all functions loaded from AP
        FunctionAccessor functionAccessor = context.get(FunctionAccessor.class);
        List<Function> functionsForSave = new ArrayList<>();
        if (plan.getFunctions() != null) {
            plan.getFunctions().iterator().forEachRemaining(functionsForSave::add);
        }
        for (ObjectId packageId : packageIds) {
            functionsForSave.addAll(apManager.getPackageFunctions(packageId));
        }
        functionAccessor.save(functionsForSave);

        ResourceManager contextResourceManager = context.getResourceManager();
        if (!(contextResourceManager instanceof LayeredResourceManager)) {
            result.setErrors(List.of(contextResourceManager.getClass() + " is not layered"));
            return result;
        }

        // import all resources from automation package to execution context by adding the layer to contextResourceManager
        // resource manager used in isolated package manager is non-permanent
        ((LayeredResourceManager) contextResourceManager).pushManager(apManager.getResourceManager(), false);

        // Make the apResource: resolver see the isolated automation package: the global accessor
        // installed at execution init does not contain the in-memory isolated AP. We layer the
        // isolated accessor on top of the global one (mirroring the resource-manager layer pushed just
        // above) rather than replacing it: an isolated execution may still run a globally-deployed
        // keyword (surfaced through the layered function accessor) whose apResource: reference points
        // to the global automation package, which must remain resolvable.
        AutomationPackageAccessor globalAccessor = context.get(AutomationPackageAccessor.class);
        AutomationPackageAccessor isolatedAccessor = apManager.getAutomationPackageAccessor();
        AutomationPackageAccessor layeredAccessor = (globalAccessor != null)
            ? new LayeredAutomationPackageAccessor(List.of(isolatedAccessor, globalAccessor))
            : isolatedAccessor;
        context.put(AutomationPackageAccessor.class, layeredAccessor);

        // call some hooks on import
        apManager.runExtensionsBeforeIsolatedExecution(automationPackage, context, apManager.getExtensions(), result);

        result.setSuccessful(true);

        return result;
    }

    /**
     * @return the id of the automation package, then the ids of its dependencies in declaration order
     */
    private static List<ObjectId> getPackageAndDependencyIds(AutomationPackage automationPackage) {
        List<ObjectId> packageIds = new ArrayList<>();
        packageIds.add(automationPackage.getId());
        automationPackage.getAutomationPackageDependencyIds().forEach(id -> packageIds.add(new ObjectId(id)));
        return packageIds;
    }

    public static class AutomationPackageFile {
        private final File file;
        private final Resource resource;

        public AutomationPackageFile(File file, Resource localResource) {
            this.file = file;
            this.resource = localResource;
        }

        public File getFile() {
            return file;
        }

        public Resource getResource() {
            return resource;
        }
    }

    public interface PackageExecutionContext extends Closeable {
        AutomationPackageManager getAutomationPackageManager();

        AutomationPackage getAutomationPackage();

        boolean isShared();
    }

    public static class LocalPackageExecutionContext implements PackageExecutionContext {

        private final String contextId;
        private final AutomationPackageManager automationPackageManager;
        private final AutomationPackage automationPackage;

        public LocalPackageExecutionContext(String contextId, AutomationPackageManager automationPackageManager, AutomationPackage automationPackage) {
            this.contextId = contextId;
            this.automationPackageManager = automationPackageManager;
            this.automationPackage = automationPackage;
        }

        @Override
        public AutomationPackageManager getAutomationPackageManager() {
            return automationPackageManager;
        }

        @Override
        public AutomationPackage getAutomationPackage() {
            return automationPackage;
        }

        @Override
        public boolean isShared() {
            return false;
        }

        @Override
        public void close() throws IOException {

        }
    }

    public class IsolatedPackageExecutionContext implements PackageExecutionContext {
        private final String contextId;
        private final String sharedContextId;
        private final AutomationPackageManager inMemoryManager;
        private final ObjectId automationPackageId;
        private final boolean shared;

        /**
         * @param contextId           the id of the context under which the AP and library files are stored for re-executions
         * @param sharedContextId     the id of this context instance, identifying it in the executions using it when it is shared
         * @param inMemoryManager     the isolated manager. It also contains the dependencies of the automation package
         * @param automationPackageId the id of the executed automation package in the isolated manager
         */
        public IsolatedPackageExecutionContext(String contextId, String sharedContextId, AutomationPackageManager inMemoryManager,
                                               ObjectId automationPackageId, boolean shared) {
            this.contextId = contextId;
            this.sharedContextId = sharedContextId;
            this.inMemoryManager = Objects.requireNonNull(inMemoryManager, "inMemoryManager must not be null");
            this.automationPackageId = Objects.requireNonNull(automationPackageId, "automationPackageId must not be null");
            this.shared = shared;
        }

        public String getContextId() {
            return contextId;
        }

        public String getSharedContextId() {
            return sharedContextId;
        }

        @Override
        public AutomationPackageManager getAutomationPackageManager() {
            return inMemoryManager;
        }

        @Override
        public AutomationPackage getAutomationPackage() {
            return inMemoryManager.getAutomationPackageAccessor().get(automationPackageId);
        }

        @Override
        public boolean isShared() {
            return shared;
        }

        @Override
        public void close() throws IOException {
            // cleanup the associated automation package manager and remove this context from the shared map in case of shared context
            log.info("Cleanup isolated execution context");
            // Wipe the materialised apResource cache of the isolated packages before disposing the
            // manager (the APs are still reachable here). The cache root lives on the MAIN manager.
            wipeApResourceCache();
            //In case the Package execution context is shared (i.e. when triggering isolated executions from CLI), we close the shared context
            //and remove it from the shared map
            if (shared) {
                IsolatedAutomationPackageRepository.PackageExecutionContext automationPackageManager = sharedPackageExecutionContexts.remove(sharedContextId);
                if (log.isDebugEnabled()) {
                    log.debug("Removed shared package execution context {}, new shared context cache size {}", sharedContextId, sharedPackageExecutionContexts.size());
                }
                if (automationPackageManager != null) {
                    automationPackageManager.getAutomationPackageManager().cleanup();
                }
                //Otherwise directly clean the automation package stored in this context
            } else {
                inMemoryManager.cleanup();
            }
        }

        /**
         * Wipes the cache of the executed automation package and of its dependencies, all in the isolated manager
         */
        private void wipeApResourceCache() {
            File cacheRoot = manager.getApResourceCacheRoot();
            if (cacheRoot == null) {
                return;
            }
            inMemoryManager.getAllAutomationPackages(null).forEach(automationPackage -> {
                String apId = automationPackage.getId().toHexString();
                if (!ApResourceCache.wipe(cacheRoot, apId)) {
                    log.warn("Unable to fully wipe the apResource cache directory {}",
                        ApResourceCache.apDirectory(cacheRoot, apId).getAbsolutePath());
                }
            });
        }
    }
}
