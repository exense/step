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

import org.apache.commons.io.FileUtils;
import org.bson.types.ObjectId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import step.automation.packages.accessor.AutomationPackageAccessor;
import step.core.accessors.AbstractOrganizableObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Resolves the dependencies declared by an automation package (each one is reused if it is already deployed,
 * deployed otherwise), and deletes the automation package dependencies that no automation package declares anymore.
 * <p>
 * Two in-memory mechanisms keep this consistent within one controller, as {@link AutomationPackageLocks} does:
 * <ul>
 *     <li>One lock per dependency (package and library). It is held while a dependency is searched and deployed, and
 *     while it is checked and deleted. Two deployments therefore never deploy the same dependency twice.</li>
 *     <li>One reservation per automation package dependency. A deployment reserves the dependencies it resolves until
 *     its automation package is saved or its deployment failed. A reserved dependency is never deleted, even if no
 *     saved automation package declares it yet.</li>
 * </ul>
 */
class AutomationPackageDependencyManager {

    private static final Logger logger = LoggerFactory.getLogger(AutomationPackageDependencyManager.class);

    /**
     * How often the deletion of an unused dependency is retried when executions keep using it
     */
    static final int MAX_DELAYED_DELETION_ATTEMPTS = 10;

    private final AutomationPackageManager manager;
    private final AutomationPackageAccessor accessor;
    private final Map<AutomationPackageDependencyInfo, ReentrantLock> dependencyLocks = new ConcurrentHashMap<>();
    // Only used in synchronized methods: the deployments and deletions of different automation packages run in parallel
    private final Map<ObjectId, Integer> reservations = new HashMap<>();

    AutomationPackageDependencyManager(AutomationPackageManager manager, AutomationPackageAccessor accessor) {
        this.manager = Objects.requireNonNull(manager, "manager must not be null");
        this.accessor = Objects.requireNonNull(accessor, "accessor must not be null");
    }

    /**
     * Resolves the dependencies declared in the given content, in declaration order: each one is reused if it is
     * already deployed, deployed otherwise. The caller must end the returned {@link ResolvedDependencies}: with
     * {@link ResolvedDependencies#release()} once the declaring automation package is saved, with
     * {@link ResolvedDependencies#rollback()} if its deployment fails.
     *
     * @param content            the content of the automation package declaring the dependencies
     * @param consumerParameters the deployment parameters of that automation package
     * @return the resolved dependencies
     * @throws AutomationPackageManagerException if a dependency cannot be resolved. The automation package dependencies
     *                                           deployed until then are rolled back
     */
    ResolvedDependencies resolveDependencies(AutomationPackageContent content, AutomationPackageUpdateParameter consumerParameters) {
        Objects.requireNonNull(content, "content must not be null");
        Objects.requireNonNull(consumerParameters, "consumerParameters must not be null");
        ResolvedDependencies resolvedDependencies = new ResolvedDependencies();
        try {
            for (AutomationPackageDependencyDeclaration declaration : content.getDependencies()) {
                ObjectId dependencyId = resolveDependency(declaration, consumerParameters, resolvedDependencies);
                if (!resolvedDependencies.dependencyIds.add(dependencyId.toHexString())) {
                    logger.warn("The automation package '{}' declares the dependency '{}' twice. The second declaration is ignored.",
                        content.getName(), declaration.displayReference());
                }
            }
        } catch (RuntimeException | Error e) {
            // An error too: the caller only gets the dependencies to roll back once they are all resolved
            resolvedDependencies.rollback();
            throw e;
        }
        return resolvedDependencies;
    }

    /**
     * Deploys dependencies without the automation package declaring them, each on its own: a failing dependency
     * does not stop the others. Used to show the dependencies of an automation package that is being edited.
     * <p>
     * No automation package stores their ids, so nothing protects them from {@link #deleteUnusedDependencies}. The
     * caller deletes them with it once they are not needed anymore.
     *
     * @param declarations the dependencies to deploy
     * @param parameters   the deployment parameters of the automation package declaring them
     * @return one result per declaration, in declaration order
     */
    List<AutomationPackageDependencyDeployment> deployDependencies(List<AutomationPackageDependencyDeclaration> declarations,
                                                                 AutomationPackageUpdateParameter parameters) {
        Objects.requireNonNull(declarations, "declarations must not be null");
        Objects.requireNonNull(parameters, "parameters must not be null");
        List<AutomationPackageDependencyDeployment> deployments = new ArrayList<>();
        for (AutomationPackageDependencyDeclaration declaration : declarations) {
            ResolvedDependencies resolvedDependencies = new ResolvedDependencies();
            try {
                ObjectId dependencyId = resolveDependency(declaration, parameters, resolvedDependencies);
                resolvedDependencies.release();
                deployments.add(new AutomationPackageDependencyDeployment(declaration, dependencyId, null));
            } catch (RuntimeException e) {
                resolvedDependencies.rollback();
                deployments.add(new AutomationPackageDependencyDeployment(declaration, null, e.getMessage()));
            } catch (Error e) {
                resolvedDependencies.rollback();
                throw e;
            }
        }
        return deployments;
    }

    private ObjectId resolveDependency(AutomationPackageDependencyDeclaration declaration, AutomationPackageUpdateParameter consumerParameters,
                                       ResolvedDependencies resolvedDependencies) {
        String description = "'" + declaration.displayReference() + "'";
        try {
            declaration.validateForDeployment(manager.isLocalFileDependenciesAllowed());
            ResolvedSource packageSource = resolveSource(declaration.packageSource(), true);
            ResolvedSource librarySource = declaration.librarySource()
                .map(source -> resolveSource(source, false)).orElse(null);
            AutomationPackageDependencyInfo dependencyInfo = new AutomationPackageDependencyInfo(packageSource.reference(),
                librarySource == null ? null : librarySource.reference());
            description = "'" + dependencyInfo + "'";
            AutomationPackageDependencyParameters dependencyParameters = manager.getDependencyParametersProvider()
                .getParameters(consumerParameters.dependenciesProjectName, consumerParameters);

            ReentrantLock dependencyLock = dependencyLocks.computeIfAbsent(dependencyInfo, k -> new ReentrantLock());
            dependencyLock.lock();
            try {
                Optional<AutomationPackage> existingDependency = accessor.findDependencies(dependencyInfo).stream()
                    .filter(dependencyParameters.existingDependencyFilter).findFirst();
                ObjectId dependencyId;
                if (existingDependency.isPresent()) {
                    dependencyId = existingDependency.get().getId();
                    logger.info("Reusing the automation package dependency {} ({}).", description, dependencyId);
                } else {
                    dependencyParameters.creationCheck.run();
                    dependencyId = deployDependency(dependencyInfo, packageSource, librarySource, dependencyParameters);
                    resolvedDependencies.deployedIds.add(dependencyId);
                    logger.info("Deployed the automation package dependency {} ({}).", description, dependencyId);
                }
                reserve(dependencyId);
                resolvedDependencies.reservedIds.add(dependencyId);
                return dependencyId;
            } finally {
                dependencyLock.unlock();
            }
        } catch (RuntimeException e) {
            throw new AutomationPackageManagerException("Unable to deploy the dependency " + description + ": " + e.getMessage(), e);
        }
    }

    private ObjectId deployDependency(AutomationPackageDependencyInfo dependencyInfo, ResolvedSource packageSource, ResolvedSource librarySource,
                                      AutomationPackageDependencyParameters dependencyParameters) {
        List<File> temporaryArchives = new ArrayList<>();
        List<InputStream> streams = new ArrayList<>();
        try {
            AutomationPackageFileSource packageFileSource = toFileSource(packageSource, temporaryArchives, streams);
            AutomationPackageFileSource libraryFileSource = librarySource == null ? null : toFileSource(librarySource, temporaryArchives, streams);
            AutomationPackageUpdateParameter parameters = new AutomationPackageUpdateParameterBuilder()
                .withCreateOnly()
                .withApSource(packageFileSource)
                .withApLibrarySource(libraryFileSource)
                .withEnricher(dependencyParameters.enricher)
                .withObjectPredicate(dependencyParameters.objectPredicate)
                .withWriteAccessValidator(dependencyParameters.writeAccessValidator)
                .withActorUser(dependencyParameters.actorUser)
                .withAsync(false)
                .withDependencyInfo(dependencyInfo)
                .build();
            return manager.createOrUpdateAutomationPackage(parameters).getId();
        } catch (IOException e) {
            throw new AutomationPackageManagerException("Unable to read the local file: " + e.getMessage(), e);
        } finally {
            for (InputStream stream : streams) {
                try {
                    stream.close();
                } catch (IOException e) {
                    logger.warn("Unable to close the stream of a dependency file", e);
                }
            }
            for (File temporaryArchive : temporaryArchives) {
                // The archiver creates each archive in a temporary directory of its own
                FileUtils.deleteQuietly(temporaryArchive.getParentFile());
            }
        }
    }

    private static AutomationPackageFileSource toFileSource(ResolvedSource source, List<File> temporaryArchives, List<InputStream> streams) throws IOException {
        if (source.source() instanceof AutomationPackageDependencySource.Maven maven) {
            return AutomationPackageFileSource.withMavenIdentifier(maven.artifact());
        }
        File file = new File(source.reference());
        if (file.isDirectory()) {
            file = AutomationPackageDirectoryArchiver.pack(file);
            temporaryArchives.add(file);
        }
        InputStream stream = new FileInputStream(file);
        streams.add(stream);
        return AutomationPackageFileSource.withInputStream(stream, file.getName());
    }

    /**
     * Normalizes a source: Maven coordinates in the short form, local paths normalized (see
     * {@link AutomationPackageDependencySource.LocalFile#validateAndNormalize()}).
     */
    private static ResolvedSource resolveSource(AutomationPackageDependencySource source, boolean directoryAllowed) {
        return switch (source) {
            case AutomationPackageDependencySource.Maven maven -> new ResolvedSource(source, maven.artifact().toShortString());
            case AutomationPackageDependencySource.LocalFile localFile -> {
                Path path = localFile.validateAndNormalize();
                if (!directoryAllowed && Files.isDirectory(path)) {
                    throw new AutomationPackageManagerException("The library " + path + " is a directory. A library must be a file.");
                }
                yield new ResolvedSource(source, path.toString());
            }
        };
    }

    /**
     * Deletes the given automation package dependencies that no automation package declares anymore. No write access
     * is checked: this is housekeeping following the deletion or update of the automation packages declaring them. A
     * dependency used by running executions is deleted once they are done.
     *
     * @param dependencyIds the ids (hex strings) of the automation package dependencies to check
     */
    void deleteUnusedDependencies(Collection<String> dependencyIds) {
        Objects.requireNonNull(dependencyIds, "dependencyIds must not be null");
        for (String dependencyId : new LinkedHashSet<>(dependencyIds)) {
            deleteIfUnused(new ObjectId(dependencyId), 1);
        }
    }

    private void deleteIfUnused(ObjectId dependencyId, int attempt) {
        try {
            AutomationPackage dependency = accessor.get(dependencyId);
            if (dependency == null || !dependency.isDependency()) {
                return;
            }
            String name = dependency.getAttribute(AbstractOrganizableObject.NAME);
            ReentrantLock dependencyLock = dependencyLocks.computeIfAbsent(dependency.getDependencyInfo(), k -> new ReentrantLock());
            boolean deleted;
            dependencyLock.lock();
            try {
                if (isReserved(dependencyId) || !accessor.findConsumersOfDependency(dependencyId).isEmpty()) {
                    return;
                }
                deleted = manager.tryDeleteAutomationPackageDependency(dependency);
            } finally {
                dependencyLock.unlock();
            }
            if (deleted) {
                logger.info("Deleted the automation package dependency '{}' ({}): no automation package declares it anymore.", name, dependencyId);
            } else if (attempt < MAX_DELAYED_DELETION_ATTEMPTS) {
                logger.info("The unused automation package dependency '{}' ({}) will be deleted once the executions using it are done.", name, dependencyId);
                manager.runWhenNotUsedByExecutions(dependencyId, () -> deleteIfUnused(dependencyId, attempt + 1));
            } else {
                logger.warn("The unused automation package dependency '{}' ({}) could not be deleted: executions keep using it.", name, dependencyId);
            }
        } catch (RuntimeException e) {
            logger.error("Unable to delete the unused automation package dependency {}", dependencyId, e);
        }
    }

    private synchronized void reserve(ObjectId dependencyId) {
        reservations.merge(dependencyId, 1, Integer::sum);
    }

    private synchronized void unreserve(ObjectId dependencyId) {
        reservations.computeIfPresent(dependencyId, (id, count) -> count > 1 ? count - 1 : null);
    }

    private synchronized boolean isReserved(ObjectId dependencyId) {
        return reservations.containsKey(dependencyId);
    }

    private record ResolvedSource(AutomationPackageDependencySource source, String reference) {
    }

    /**
     * The dependencies resolved for one deployment of an automation package. Ended exactly once, by
     * {@link #release()} or {@link #rollback()}: further calls do nothing.
     */
    class ResolvedDependencies {

        private final Set<String> dependencyIds = new LinkedHashSet<>();
        private final List<ObjectId> deployedIds = new ArrayList<>();
        private final List<ObjectId> reservedIds = new ArrayList<>();
        private boolean ended = false;

        /**
         * @return the ids (hex strings) of the automation package dependencies, in declaration order, without
         * duplicates
         */
        List<String> getDependencyIds() {
            return List.copyOf(dependencyIds);
        }

        /**
         * Releases the reservations, after the declaring automation package was saved. From then on, its saved
         * dependency ids protect the dependencies from deletion.
         */
        synchronized void release() {
            if (!ended) {
                ended = true;
                reservedIds.forEach(AutomationPackageDependencyManager.this::unreserve);
            }
        }

        /**
         * Releases the reservations and deletes the automation package dependencies deployed for this deployment,
         * after the deployment of the declaring automation package failed. A dependency another automation package
         * started using meanwhile is kept.
         */
        synchronized void rollback() {
            if (!ended) {
                release();
                deleteUnusedDependencies(deployedIds.stream().map(ObjectId::toHexString).toList());
            }
        }
    }
}
