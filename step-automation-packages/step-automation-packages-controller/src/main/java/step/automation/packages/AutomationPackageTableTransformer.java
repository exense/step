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

import step.attachments.FileResolver;
import step.automation.packages.accessor.AutomationPackageAccessor;
import step.core.accessors.AbstractOrganizableObject;
import step.core.accessors.DefaultJacksonMapperProvider;
import step.framework.server.Session;
import step.resources.ResourceManager;

import java.util.Objects;
import java.util.function.BiFunction;
import java.util.stream.Collectors;

/**
 * Turns the automation packages of the table into {@link AutomationPackageTableRecord}, with the information shown by
 * the table. The rows are read as {@link AutomationPackage}: an in-memory collection, e.g. in Step Studio, returns the
 * stored objects whatever the class it is asked for.
 */
public class AutomationPackageTableTransformer implements BiFunction<AutomationPackage, Session<?>, AutomationPackage> {

    private final ResourceManager resourceManager;
    private final FileResolver fileResolver;
    private final AutomationPackageAccessor automationPackageAccessor;

    public AutomationPackageTableTransformer(ResourceManager resourceManager, AutomationPackageAccessor automationPackageAccessor) {
        this.resourceManager = resourceManager;
        this.automationPackageAccessor = Objects.requireNonNull(automationPackageAccessor, "automationPackageAccessor must not be null");
        fileResolver = new FileResolver(resourceManager);
    }

    @Override
    public AutomationPackageTableRecord apply(AutomationPackage row, Session<?> session) {
        if (row == null) {
            return null;
        }
        AutomationPackageTableRecord automationPackage = (row instanceof AutomationPackageTableRecord tableRecord) ? tableRecord
            : DefaultJacksonMapperProvider.getObjectMapper().convertValue(row, AutomationPackageTableRecord.class);

        // extend the original object with information about linked resources
        if (FileResolver.isResource(automationPackage.getAutomationPackageResource())) {
            String resourceId = FileResolver.resolveResourceId(automationPackage.getAutomationPackageResource());
            automationPackage.setAutomationPackageResourceObj(resourceManager.getResource(resourceId));
        }

        if (FileResolver.isResource(automationPackage.getAutomationPackageLibraryResource())) {
            String resourceId = FileResolver.resolveResourceId(automationPackage.getAutomationPackageLibraryResource());
            automationPackage.setAutomationPackageLibraryResourceObj(resourceManager.getResource(resourceId));
        }

        if (automationPackage.isDependency()) {
            automationPackage.setConsumerNames(automationPackageAccessor.findConsumersOfDependency(automationPackage.getId()).stream()
                .map(consumer -> consumer.getAttribute(AbstractOrganizableObject.NAME))
                .collect(Collectors.toList()));
        } else if (!automationPackage.getAutomationPackageDependencyIds().isEmpty()) {
            automationPackage.setDependencyNames(automationPackage.getAutomationPackageDependencyIds().stream()
                .map(automationPackageAccessor::get)
                .filter(Objects::nonNull)
                .map(dependency -> dependency.getAttribute(AbstractOrganizableObject.NAME))
                .collect(Collectors.toList()));
        }

        return automationPackage;
    }

}
