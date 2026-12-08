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
import ch.exense.commons.io.FileHelper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import step.automation.packages.accessor.AutomationPackageAccessor;
import step.artefacts.handlers.FunctionLocator;
import step.artefacts.handlers.PlanLocator;
import step.artefacts.handlers.SelectorHelper;
import step.core.access.InMemoryUserAccessor;
import step.core.access.User;
import step.core.access.UserAccessor;
import step.core.artefacts.handlers.ArtefactHandlerRegistry;
import step.core.artefacts.reports.InMemoryReportNodeAccessor;
import step.core.artefacts.reports.ReportNode;
import step.core.artefacts.reports.ReportNodeAccessor;
import step.core.collections.inmemory.InMemoryCollection;
import step.core.dynamicbeans.DynamicBeanResolver;
import step.core.dynamicbeans.DynamicJsonObjectResolver;
import step.core.dynamicbeans.DynamicJsonValueResolver;
import step.core.dynamicbeans.DynamicValueResolver;
import step.core.entities.Entity;
import step.core.entities.EntityConstants;
import step.core.entities.EntityManager;
import step.core.execution.model.Execution;
import step.core.execution.model.ExecutionAccessor;
import step.core.execution.model.InMemoryExecutionAccessor;
import step.core.execution.notices.ExecutionNoticeManager;
import step.core.metrics.MetricTypeRegistry;
import step.core.plans.InMemoryPlanAccessor;
import step.core.plans.PlanEntity;
import step.core.plugins.ControllerPluginManager;
import step.core.plugins.PluginManager.Builder.CircularDependencyException;
import step.core.repositories.RepositoryObjectManager;
import step.core.scheduler.ExecutiontTaskParameters;
import step.core.scheduler.InMemoryExecutionTaskAccessor;
import step.core.scheduler.ScheduleEntity;
import step.core.timeseries.metric.MetricTypeAccessor;
import step.expressions.ExpressionHandler;
import step.framework.server.ServerPluginManager;
import step.framework.server.tables.TableRegistry;
import step.functions.accessor.FunctionAccessor;
import step.functions.accessor.FunctionEntity;
import step.functions.accessor.InMemoryFunctionAccessorImpl;
import step.resources.InMemoryResourceAccessor;
import step.resources.InMemoryResourceRevisionAccessor;
import step.resources.LocalResourceManagerImpl;
import step.resources.ResourceAccessor;
import step.resources.ResourceEntity;
import step.resources.ResourceManager;
import step.resources.ResourceRevision;
import step.resources.ResourceRevisionAccessor;

import java.io.File;
import java.io.IOException;

public class GlobalContextBuilder {

    private static final Logger logger = LoggerFactory.getLogger(GlobalContextBuilder.class);

    public static GlobalContext createGlobalContext() throws CircularDependencyException, InstantiationException, IllegalAccessException, ClassNotFoundException {
        GlobalContext context = new GlobalContext();

        ExpressionHandler expressionHandler = new ExpressionHandler();
        context.setExpressionHandler(expressionHandler);
        DynamicBeanResolver dynamicBeanResolver = new DynamicBeanResolver(new DynamicValueResolver(context.getExpressionHandler()));
        context.setDynamicBeanResolver(dynamicBeanResolver);

        //new since SED-440, class need a full refactoring
        context.setExpressionHandler(expressionHandler);
        context.setDynamicBeanResolver(dynamicBeanResolver);

        Configuration configuration = new Configuration();
        ControllerPluginManager pluginManager = new ControllerPluginManager(new ServerPluginManager(configuration, null));
        context.setContorllerPluginManager(pluginManager);

        context.setConfiguration(configuration);

        context.put(TableRegistry.class, new TableRegistry());
        InMemoryExecutionAccessor executionAccessor = new InMemoryExecutionAccessor();
        context.setExecutionAccessor(executionAccessor);
        context.setPlanAccessor(new InMemoryPlanAccessor());
        context.setReportNodeAccessor(new InMemoryReportNodeAccessor());
        context.setScheduleAccessor(new InMemoryExecutionTaskAccessor());
        context.setUserAccessor(new InMemoryUserAccessor());
        context.setRepositoryObjectManager(new RepositoryObjectManager());

        FunctionAccessor functionAccessor = new InMemoryFunctionAccessorImpl();
        context.put(FunctionAccessor.class, functionAccessor);

        ResourceAccessor resourceAccessor = new InMemoryResourceAccessor();
        InMemoryResourceRevisionAccessor resourceRevisionAccessor = new InMemoryResourceRevisionAccessor();
        try {
            // WARNING: The following folder is leaked unless it's cleaned up
            // in the referencing unit tests (e.g. using ResourceManager#cleanup) - tracked in SED-4849
            File resourceRootFolder = FileHelper.createTempFolder("step-resourceManager-");
            ResourceManager resourceManager = new LocalResourceManagerImpl(resourceRootFolder, resourceAccessor, resourceRevisionAccessor);
            context.setResourceManager(resourceManager);
        } catch (IOException e) {
            logger.error("Unable to create temp folder for the resource manager", e);
        }

        DynamicJsonObjectResolver dynamicJsonObjectResolver = new DynamicJsonObjectResolver(new DynamicJsonValueResolver(context.getExpressionHandler()));
        SelectorHelper selectorHelper = new SelectorHelper(dynamicJsonObjectResolver);
        PlanLocator planLocator = new PlanLocator(context.getPlanAccessor(), selectorHelper);
        FunctionLocator functionLocator = new FunctionLocator(functionAccessor, selectorHelper);

        EntityManager entityManager = new EntityManager();
        context.setEntityManager(entityManager);
        context.getEntityManager()
            .register(new Entity<Execution, ExecutionAccessor>(EntityConstants.executions,
                context.getExecutionAccessor(), Execution.class))
            .register(new PlanEntity(context.getPlanAccessor(), planLocator, entityManager, () -> context.get(AutomationPackageAccessor.class)))
            .register(new Entity<ReportNode, ReportNodeAccessor>(EntityConstants.reports, context.getReportAccessor(),
                ReportNode.class))
            .register(new ScheduleEntity(context.getScheduleAccessor(), ExecutiontTaskParameters.class, entityManager))
            .register(new Entity<User, UserAccessor>(EntityConstants.users, context.getUserAccessor(), User.class))
            .register(new FunctionEntity(functionAccessor, functionLocator, entityManager, () -> context.get(AutomationPackageAccessor.class)))
            .register(new ResourceEntity(resourceAccessor, entityManager))
            .register(new Entity<ResourceRevision, ResourceRevisionAccessor>(EntityConstants.resourceRevisions,
                resourceRevisionAccessor, ResourceRevision.class));

        context.setArtefactHandlerRegistry(new ArtefactHandlerRegistry());

        MetricTypeAccessor accessor = new MetricTypeAccessor(new InMemoryCollection<>());
        context.put(MetricTypeRegistry.class, new MetricTypeRegistry(accessor));
        context.put(ExecutionNoticeManager.class, new ExecutionNoticeManager(100));
        return context;
    }
}
