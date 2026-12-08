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
package step.core;

import ch.exense.commons.app.Configuration;
import step.automation.packages.accessor.AutomationPackageAccessor;
import step.artefacts.handlers.PlanLocator;
import step.artefacts.handlers.SelectorHelper;
import step.commons.activation.Activator;
import step.core.access.User;
import step.core.access.UserAccessorImpl;
import step.core.accessors.AbstractAccessor;
import step.core.accessors.AbstractUser;
import step.core.artefacts.handlers.ArtefactHandlerRegistry;
import step.core.artefacts.reports.ReportNode;
import step.core.artefacts.reports.ReportNodeAccessorImpl;
import step.core.artefacts.reports.aggregated.ReportNodeTimeSeries;
import step.core.artefacts.reports.resolvedplan.ResolvedPlanNodeAccessor;
import step.core.collections.Collection;
import step.core.collections.CollectionFactory;
import step.core.collections.CollectionFactoryConfigurationParser;
import step.core.controller.SessionResponseBuilder;
import step.core.controller.settings.ObjectScopeHandler;
import step.core.controller.settings.ObjectScopeRegistry;
import step.core.deployment.WebApplicationConfigurationManager;
import step.core.dynamicbeans.DynamicBeanResolver;
import step.core.dynamicbeans.DynamicJsonObjectResolver;
import step.core.dynamicbeans.DynamicJsonValueResolver;
import step.core.dynamicbeans.DynamicValueResolver;
import step.core.entities.Bean;
import step.core.entities.Entity;
import step.core.entities.EntityConstants;
import step.core.entities.EntityManager;
import step.core.execution.model.Execution;
import step.core.execution.model.ExecutionAccessorImpl;
import step.core.execution.notices.ExecutionNoticeManager;
import step.core.metrics.MetricTypeRegistry;
import step.core.plans.Plan;
import step.core.plans.PlanAccessorImpl;
import step.core.plans.PlanEntity;
import step.core.plugins.ControllerPluginManager;
import step.core.plugins.PluginManager;
import step.core.repositories.RepositoryObjectManager;
import step.core.scheduler.ExecutionTaskAccessorImpl;
import step.core.scheduler.ExecutiontTaskParameters;
import step.core.scheduler.ScheduleEntity;
import step.core.timeseries.metric.MetricType;
import step.core.timeseries.metric.MetricTypeAccessor;
import step.expressions.ExpressionHandler;
import step.framework.server.ServerPluginManager;
import step.framework.server.ServiceRegistrationCallback;
import step.framework.server.Session;
import step.framework.server.access.AuthorizationManager;
import step.framework.server.access.NoAuthorizationManager;
import step.framework.server.tables.Table;
import step.framework.server.tables.TableRegistry;
import step.resources.Resource;
import step.resources.ResourceAccessor;
import step.resources.ResourceAccessorImpl;
import step.resources.ResourceEntity;
import step.resources.ResourceImporter;
import step.resources.ResourceManager;
import step.resources.ResourceManagerControllerPlugin;
import step.resources.ResourceManagerImpl;
import step.resources.ResourceRevision;
import step.resources.ResourceRevisionAccessor;
import step.resources.ResourceRevisionAccessorImpl;

import java.io.File;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;


public class Controller {

    public static final Version VERSION = Constants.STEP_VERSION;
    public static final String EXECUTION_NOTICES_MAX_PER_EXECUTION = "execution.notices.max-per-execution";

    public static String USER_ACTIVITY_MAP_KEY = "userActivityMap";
    public static final String USER = "user";
    private Configuration configuration;

    private GlobalContext context;

    private ServiceRegistrationCallback serviceRegistrationCallback;

    private CollectionFactory collectionFactory;
    private ReportNodeTimeSeries reportNodeTimeSeries;

    public Controller(GlobalContext context) {
        super();
        this.context = context;
        this.configuration = context.getConfiguration();
    }

    public void init(ServiceRegistrationCallback serviceRegistrationCallback) throws Exception {
        this.serviceRegistrationCallback = serviceRegistrationCallback;

        initContext();
        context.setServiceRegistrationCallback(serviceRegistrationCallback);
    }

    private void initContext() throws ClassNotFoundException, PluginManager.Builder.CircularDependencyException, InstantiationException, IllegalAccessException {
        context.setConfiguration(configuration);
        context.setArtefactHandlerRegistry(new ArtefactHandlerRegistry());
        //Set version here for now
        context.put(Version.class, Controller.VERSION);

        collectionFactory = CollectionFactoryConfigurationParser.parseConfiguration(configuration);
        context.setCollectionFactory(collectionFactory);

        context.setContorllerPluginManager(new ControllerPluginManager(context.require(ServerPluginManager.class)));

        NoAuthorizationManager noAccessManager = new NoAuthorizationManager();
        context.put(AuthorizationManager.class, noAccessManager);

        SessionResponseBuilder sessionResponseBuilder = new SessionResponseBuilder();
        context.put(SessionResponseBuilder.class, sessionResponseBuilder);
        sessionResponseBuilder.registerHook(s -> Map.of("username", s.getUser().getSessionUsername()));
        //AuthorizationManager might get overwritten by plugins, FE still need a default role in OS
        sessionResponseBuilder.registerHook(s -> Map.of("role", context.get(AuthorizationManager.class).getRoleInContext(s)));
        sessionResponseBuilder.registerHook(s -> Map.of("authenticated", s.isAuthenticated()));

        ResourceAccessor resourceAccessor = new ResourceAccessorImpl(collectionFactory.getCollection("resources", Resource.class));

        Collection<ResourceRevision> resourceRevisionCollection = collectionFactory.getCollection(EntityConstants.resourceRevisions, ResourceRevision.class);
        resourceRevisionCollection.createOrUpdateIndex("resourceId");
        ResourceRevisionAccessor resourceRevisionAccessor = new ResourceRevisionAccessorImpl(resourceRevisionCollection);

        String resourceRootDir = ResourceManagerControllerPlugin.getResourceDir(configuration);
        ResourceManager resourceManager = new ResourceManagerImpl(new File(resourceRootDir), resourceAccessor, resourceRevisionAccessor);
        context.setResourceManager(resourceManager);

        TableRegistry tableRegistry = new TableRegistry();
        context.put(TableRegistry.class, tableRegistry);
        ExecutionAccessorImpl executionAccessor = new ExecutionAccessorImpl(
            collectionFactory.getCollection("executions", Execution.class));
        context.setExecutionAccessor(executionAccessor);

        PlanAccessorImpl plans = new PlanAccessorImpl(collectionFactory.getCollection("plans", Plan.class));
        plans.createDefaultIndexIfNeeded();
        context.setPlanAccessor(plans);

        context.setReportNodeAccessor(
            new ReportNodeAccessorImpl(collectionFactory.getCollection("reports", ReportNode.class)));
        reportNodeTimeSeries = new ReportNodeTimeSeries(collectionFactory, context.getConfiguration());
        context.put(ReportNodeTimeSeries.class, reportNodeTimeSeries);
        context.put(ResolvedPlanNodeAccessor.class, new ResolvedPlanNodeAccessor(collectionFactory));
        context.setScheduleAccessor(new ExecutionTaskAccessorImpl(
            collectionFactory.getCollection("tasks", ExecutiontTaskParameters.class)));

        Collection<User> userCollection = collectionFactory.getCollection("users", User.class);
        context.setUserAccessor(new UserAccessorImpl(userCollection));
        tableRegistry.register("users", new Table<>(userCollection, "user-read", false));

        ObjectScopeRegistry objectScopeRegistry = new ObjectScopeRegistry();
        objectScopeRegistry.register(USER, new ObjectScopeHandler(USER) {
            @Override
            protected String getScopeValue(Session<?> session) {
                AbstractUser user = session.getUser();
                return (user != null) ? user.getSessionUsername() : null;
            }

            @Override
            public int getPriority() {
                return 1000;
            }

        });
        context.put(ObjectScopeRegistry.class, objectScopeRegistry);

        //Im memory map to store last user activities
        Map<String, Long> userActivityMap = new ConcurrentHashMap<>();
        context.put(USER_ACTIVITY_MAP_KEY, userActivityMap);


        context.setRepositoryObjectManager(new RepositoryObjectManager());
        context.setExpressionHandler(new ExpressionHandler(configuration.getProperty("tec.expressions.scriptbaseclass"),
            configuration.getPropertyAsInteger("tec.expressions.warningthreshold", 200),
            configuration.getPropertyAsInteger("tec.expressions.pool.maxtotal", 1000),
            configuration.getPropertyAsInteger("tec.expressions.pool.maxTotalPerKey", 50),
            configuration.getPropertyAsInteger("tec.expressions.pool.maxIdlePerKey", -1),
            configuration.getPropertyAsInteger("tec.expressions.pool.monitoringIntervalSeconds", 60))
        );

        // Activator (used for evaluating activation expressions for instance of Parameters) gets its own ExpressionHandler instance;
        // It's OK to set this static field from here, as Controller is effectively also a Singleton.
        Activator.setGroovyExpressionHandler(new ExpressionHandler(null,
            configuration.getPropertyAsInteger("tec.activationExpressions.warningthreshold", 200),
            configuration.getPropertyAsInteger("tec.activationExpressions.pool.maxtotal", 1000),
            configuration.getPropertyAsInteger("tec.activationExpressions.pool.maxTotalPerKey", 50),
            configuration.getPropertyAsInteger("tec.activationExpressions.pool.maxIdlePerKey", -1),
            configuration.getPropertyAsInteger("tec.activationExpressions.pool.monitoringIntervalSeconds", 60))
        );

        context.setDynamicBeanResolver(new DynamicBeanResolver(new DynamicValueResolver(context.getExpressionHandler())));

        context.setEntityManager(new EntityManager());
        DynamicJsonObjectResolver dynamicJsonObjectResolver = new DynamicJsonObjectResolver(new DynamicJsonValueResolver(context.getExpressionHandler()));
        SelectorHelper selectorHelper = new SelectorHelper(dynamicJsonObjectResolver);
        PlanLocator planLocator = new PlanLocator(context.getPlanAccessor(), selectorHelper);

        EntityManager entityManager = context.getEntityManager();
        entityManager
            // Bean entity used for remote test
            .register(new Entity<Bean, AbstractAccessor<Bean>>("beans",
                new AbstractAccessor(context.getCollectionFactory().getCollection("beans", Bean.class)),
                Bean.class))
            .register(new Entity<>(EntityConstants.executions, context.getExecutionAccessor(), Execution.class))
            .register(new PlanEntity(context.getPlanAccessor(), planLocator, entityManager, () -> context.get(AutomationPackageAccessor.class)))
            .register(new Entity<>(EntityConstants.reports, context.getReportAccessor(), ReportNode.class))
            .register(new ScheduleEntity(context.getScheduleAccessor(), ExecutiontTaskParameters.class, entityManager))
            .register(new Entity<>(EntityConstants.tasks, context.getScheduleAccessor(), ExecutiontTaskParameters.class))
            .register(new Entity<>(EntityConstants.users, context.getUserAccessor(), User.class))
            .register(new ResourceEntity(resourceAccessor, entityManager))
            .register(new Entity<>(EntityConstants.resourceRevisions, resourceRevisionAccessor, ResourceRevision.class));

        entityManager.registerImportHook(new ResourceImporter(context.getResourceManager()));

        context.put(WebApplicationConfigurationManager.class, new WebApplicationConfigurationManager());

        MetricTypeAccessor metricTypeAccessor = new MetricTypeAccessor(context.getCollectionFactory().getCollection(EntityConstants.metricTypes, MetricType.class));
        context.put(MetricTypeRegistry.class, new MetricTypeRegistry(metricTypeAccessor));

        int maxNoticesPerExecution = context.getConfiguration().getPropertyAsInteger(EXECUTION_NOTICES_MAX_PER_EXECUTION, 100);
        context.put(ExecutionNoticeManager.class, new ExecutionNoticeManager(maxNoticesPerExecution));

        createOrUpdateIndexes();

    }

    private void createOrUpdateIndexes() {
        long dataTTL = context.getConfiguration().getPropertyAsInteger("db.datattl", 0);
        context.getReportAccessor().createIndexesIfNeeded(dataTTL);
        context.getExecutionAccessor().createIndexesIfNeeded(dataTTL);
    }

    public void destroy() {
        if (reportNodeTimeSeries != null) {
            reportNodeTimeSeries.close();
        }
        if (Activator.getGroovyExpressionHandler() != null) {
            try {
                Activator.getGroovyExpressionHandler().close();
            } catch (Exception e) {
                // no logger here, but this is extremely unlikely anyway
                e.printStackTrace();
            }
        }
        serviceRegistrationCallback.stop();
    }

    public void postShutdownHook() throws IOException {
        collectionFactory.close();
    }


}
