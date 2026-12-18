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

import ch.exense.commons.io.FileHelper;
import org.apache.commons.io.FileUtils;
import org.bson.types.ObjectId;
import org.junit.After;
import org.junit.Test;
import step.core.accessors.AbstractOrganizableObject;
import step.core.maven.MavenArtifactIdentifier;
import step.core.collections.inmemory.InMemoryCollectionFactory;
import step.core.collections.Filters;
import step.core.objectenricher.ObjectHookRegistry;
import step.core.objectenricher.ObjectPredicate;
import step.core.objectenricher.WriteAccessValidator;
import step.core.plans.Plan;
import step.functions.Function;
import step.parameter.Parameter;
import step.repositories.artifact.ResolvedMavenArtifact;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static step.automation.packages.AutomationPackageEntity.getAutomationPackageIdCriteria;

public class AutomationPackageDependenciesManagerTest extends AbstractAutomationPackageManagerTest {

    private static final String SHARED_V1 = "mvn:ch.exense.test:shared:1.0.0";
    private static final String SHARED_V2 = "mvn:ch.exense.test:shared:2.0.0";
    private static final String OTHER = "mvn:ch.exense.test:other:1.0.0";
    private static final String LIBRARY = "mvn:ch.exense.test:shared-lib:1.0.0";
    private static final String MISSING = "mvn:ch.exense.test:missing:1.0.0";

    private final List<File> temporaryDirectories = new ArrayList<>();

    @After
    public void deleteTemporaryDirectories() {
        temporaryDirectories.forEach(FileUtils::deleteQuietly);
    }

    @Test
    public void dependencyIsDeployedWithOnlyItsSupportedEntities() throws IOException {
        publish(SHARED_V1, archive("shared-v1", dependencyYaml("shared", "v1", true)));

        ObjectId consumerId = deploy(consumerPackage("consumer1", SHARED_V1));

        AutomationPackage consumer = automationPackageAccessor.get(consumerId);
        assertFalse(consumer.isDependency());
        assertEquals(1, consumer.getAutomationPackageDependencyIds().size());

        AutomationPackage dependency = dependencyOf(consumer, 0);
        assertTrue(dependency.isDependency());
        assertEquals(new AutomationPackageDependencyInfo(SHARED_V1, null), dependency.getDependencyInfo());
        assertEquals("shared", dependency.getAttribute(AbstractOrganizableObject.NAME));
        assertEquals(List.of(), dependency.getAutomationPackageDependencyIds());

        // Keywords, plans and parameters are deployed, linked and marked
        List<Plan> plans = manager.getPackagePlans(dependency.getId());
        List<Function> functions = manager.getPackageFunctions(dependency.getId());
        List<Parameter> parameters = parameterAccessor.findManyByCriteria(getAutomationPackageIdCriteria(dependency.getId())).collect(Collectors.toList());
        assertEquals(List.of("SharedPlan"), names(plans));
        assertEquals(List.of("SharedKeyword"), names(functions));
        assertEquals(List.of("sharedParam"), parameters.stream().map(Parameter::getKey).toList());
        assertTrue(plans.stream().allMatch(AutomationPackageEntity::isDependencyEntity));
        assertTrue(functions.stream().allMatch(AutomationPackageEntity::isDependencyEntity));
        assertTrue(parameters.stream().allMatch(AutomationPackageEntity::isDependencyEntity));

        // Schedules are ignored, and so are the dependencies of a dependency
        assertEquals(0, executionTaskAccessor.findManyByCriteria(getAutomationPackageIdCriteria(dependency.getId())).count());
        assertEquals(2, automationPackageAccessor.stream().count());

        // The entities of the declaring package are not marked
        assertFalse(manager.getPackagePlans(consumerId).stream().anyMatch(AutomationPackageEntity::isDependencyEntity));
    }

    @Test
    public void dependencyIsSharedAndDeletedWithTheLastConsumer() throws IOException {
        publish(SHARED_V1, dependencyPackage("shared", "v1"));

        ObjectId consumer1 = deploy(consumerPackage("consumer1", SHARED_V1));
        ObjectId consumer2 = deploy(consumerPackage("consumer2", SHARED_V1));
        AutomationPackage dependency = dependencyOf(automationPackageAccessor.get(consumer1), 0);
        assertEquals(dependency.getId(), dependencyOf(automationPackageAccessor.get(consumer2), 0).getId());
        assertEquals(Set.of(consumer1, consumer2), consumerIds(dependency.getId()));

        remove(consumer1);
        assertTrue(exists(dependency.getId()));
        assertEquals(Set.of(consumer2), consumerIds(dependency.getId()));

        remove(consumer2);
        assertFalse(exists(dependency.getId()));
        assertEquals(0, manager.getPackagePlans(dependency.getId()).size());
        assertEquals(0, manager.getPackageFunctions(dependency.getId()).size());
        assertEquals(0, parameterAccessor.findManyByCriteria(getAutomationPackageIdCriteria(dependency.getId())).count());
        assertEquals(0, automationPackageAccessor.stream().count());
    }

    @Test
    public void versionsCoexistAndAnUpdateDeletesTheUnusedOne() throws IOException {
        publish(SHARED_V1, dependencyPackage("shared", "v1"));
        publish(SHARED_V2, dependencyPackage("shared", "v2"));

        ObjectId consumerA = deploy(consumerPackage("consumerA", SHARED_V1));
        ObjectId consumerB = deploy(consumerPackage("consumerB", SHARED_V2));
        AutomationPackage v1 = dependencyOf(automationPackageAccessor.get(consumerA), 0);
        AutomationPackage v2 = dependencyOf(automationPackageAccessor.get(consumerB), 0);
        assertFalse(v1.getId().equals(v2.getId()));
        assertEquals(4, automationPackageAccessor.stream().count());

        // The update keeps the id of consumerA, which now uses v2. v1 is not used anymore
        assertEquals(consumerA, deploy(consumerPackage("consumerA", SHARED_V2)));
        assertFalse(exists(v1.getId()));
        assertEquals(List.of(v2.getId().toHexString()), automationPackageAccessor.get(consumerA).getAutomationPackageDependencyIds());
        assertEquals(Set.of(consumerA, consumerB), consumerIds(v2.getId()));

        // Redeploying without change reuses the dependency
        deploy(consumerPackage("consumerA", SHARED_V2));
        assertTrue(exists(v2.getId()));
        assertEquals(3, automationPackageAccessor.stream().count());
    }

    @Test
    public void dependenciesKeepTheirDeclarationOrder() throws IOException {
        publish(SHARED_V1, dependencyPackage("shared", "v1"));
        publish(OTHER, dependencyPackage("other", "v1"));

        AutomationPackage consumer = automationPackageAccessor.get(deploy(consumerPackage("consumer1", OTHER, SHARED_V1, OTHER)));

        // The duplicate declaration is ignored
        assertEquals(2, consumer.getAutomationPackageDependencyIds().size());
        assertEquals("other", dependencyOf(consumer, 0).getAttribute(AbstractOrganizableObject.NAME));
        assertEquals("shared", dependencyOf(consumer, 1).getAttribute(AbstractOrganizableObject.NAME));
    }

    @Test
    public void theLibraryIsPartOfTheIdentity() throws IOException {
        publish(SHARED_V1, dependencyPackage("shared", "v1"));
        mavenMocks().put(MavenArtifactIdentifier.fromShortString(LIBRARY),
            new ResolvedMavenArtifact(new File("src/test/resources/samples/" + KW_LIB_FILE_NAME), null));

        AutomationPackage withoutLibrary = dependencyOf(automationPackageAccessor.get(deploy(consumerPackage("consumer1", SHARED_V1))), 0);
        AutomationPackage withLibrary = dependencyOf(automationPackageAccessor.get(deploy(consumerPackage("consumer2",
            "  - package: " + SHARED_V1 + "\n    library: " + LIBRARY + "\n"))), 0);

        assertFalse(withoutLibrary.getId().equals(withLibrary.getId()));
        assertEquals(new AutomationPackageDependencyInfo(SHARED_V1, LIBRARY), withLibrary.getDependencyInfo());
        assertTrue(withLibrary.getAutomationPackageLibraryResource() != null);
        assertNull(withoutLibrary.getAutomationPackageLibraryResource());
    }

    @Test
    public void snapshotsAndLocalPathsAreRejectedOnAController() throws IOException {
        File consumer = consumerPackage("consumer1", "mvn:ch.exense.test:shared:1.0.0-SNAPSHOT");
        AutomationPackageManagerException snapshot = assertThrows(AutomationPackageManagerException.class, () -> deploy(consumer));
        assertTrue(snapshot.getMessage(), snapshot.getMessage().contains("SNAPSHOT"));

        File localConsumer = consumerPackage("consumer1", "  - package: ../shared\n");
        AutomationPackageManagerException localPath = assertThrows(AutomationPackageManagerException.class, () -> deploy(localConsumer));
        assertTrue(localPath.getMessage(), localPath.getMessage().contains("Local paths are only supported"));

        assertEquals(0, automationPackageAccessor.stream().count());
    }

    @Test
    public void localDependenciesWhenAllowed() throws IOException {
        manager.setLocalFileDependenciesAllowed(true);
        File workspace = temporaryDirectory();
        File sharedDirectory = new File(workspace, "shared");
        Files.createDirectories(sharedDirectory.toPath());
        Files.writeString(new File(sharedDirectory, "automation-package.yaml").toPath(), dependencyYaml("shared", "v1", false));
        File otherArchive = new File(workspace, "libs/other.stz");
        FileUtils.copyFile(dependencyPackage("other", "v1"), otherArchive);
        File consumer = consumerPackage("consumer1", "  - package: " + sharedDirectory.getAbsolutePath() + "\n  - package: "
            + otherArchive.getAbsolutePath() + "\n");

        AutomationPackage deployed = automationPackageAccessor.get(deploy(consumer));
        AutomationPackage directoryDependency = dependencyOf(deployed, 0);
        AutomationPackage fileDependency = dependencyOf(deployed, 1);
        assertEquals(sharedDirectory.toPath().normalize().toString(), directoryDependency.getDependencyInfo().getPackageReference());
        assertEquals(List.of("SharedPlan"), names(manager.getPackagePlans(directoryDependency.getId())));
        assertEquals(otherArchive.toPath().normalize().toString(), fileDependency.getDependencyInfo().getPackageReference());
        assertEquals("other", fileDependency.getAttribute(AbstractOrganizableObject.NAME));

        // Local paths must be absolute
        File relative = consumerPackage("consumer2", "  - package: ../shared\n");
        AutomationPackageManagerException relativePath = assertThrows(AutomationPackageManagerException.class, () -> deploy(relative));
        assertTrue(relativePath.getMessage(), relativePath.getMessage().contains("Local paths must be absolute"));

        File missing = consumerPackage("consumer3", "  - package: " + new File(workspace, "missing").getAbsolutePath() + "\n");
        AutomationPackageManagerException missingPath = assertThrows(AutomationPackageManagerException.class, () -> deploy(missing));
        assertTrue(missingPath.getMessage(), missingPath.getMessage().contains("does not exist"));
    }

    @Test
    public void aRegularPackageWithTheSameNameStaysSeparate() throws IOException {
        File shared = dependencyPackage("shared", "v1");
        publish(SHARED_V1, shared);
        AutomationPackage dependency = dependencyOf(automationPackageAccessor.get(deploy(consumerPackage("consumer1", SHARED_V1))), 0);

        // Deploying, redeploying and deleting the regular package never touches the dependency
        ObjectId regular = deploy(shared);
        assertFalse(regular.equals(dependency.getId()));
        assertEquals(regular, deploy(shared));
        assertEquals(regular, manager.getAutomationPackageByName("shared", o -> true).getId());
        remove(regular);
        assertTrue(exists(dependency.getId()));
        assertTrue(dependency.isDependency());

        // A dependency only changes through the packages declaring it
        AutomationPackageManagerException removal = assertThrows(AutomationPackageManagerException.class, () -> remove(dependency.getId()));
        assertTrue(removal.getMessage(), removal.getMessage().contains("is a dependency of other automation packages"));
        AutomationPackageManagerException update = assertThrows(AutomationPackageManagerException.class, () -> {
            try (InputStream is = new FileInputStream(shared)) {
                manager.createOrUpdateAutomationPackage(new AutomationPackageUpdateParameterBuilder().forJunit()
                    .withExplicitOldId(dependency.getId())
                    .withApSource(AutomationPackageFileSource.withInputStream(is, shared.getName())).build());
            }
        });
        assertTrue(update.getMessage(), update.getMessage().contains("cannot be updated directly"));
        assertTrue(exists(dependency.getId()));
    }

    @Test
    public void aFailedDeploymentDeletesTheDependenciesItCreated() throws IOException {
        publish(SHARED_V1, dependencyPackage("shared", "v1"));
        publish(OTHER, dependencyPackage("other", "v1"));
        ObjectId consumer1 = deploy(consumerPackage("consumer1", SHARED_V1));
        AutomationPackage shared = dependencyOf(automationPackageAccessor.get(consumer1), 0);

        // 'other' is created, then the missing artifact fails the deployment: 'other' is deleted, 'shared' is kept
        AutomationPackageManagerException e = assertThrows(AutomationPackageManagerException.class,
            () -> deploy(consumerPackage("consumer2", SHARED_V1, OTHER, MISSING)));
        assertTrue(e.getMessage(), e.getMessage().contains(MISSING));

        assertEquals(Set.of(consumer1, shared.getId()), automationPackageAccessor.stream().map(AutomationPackage::getId).collect(Collectors.toSet()));
        assertEquals(1, manager.getPackagePlans(shared.getId()).size());
    }

    @Test
    public void theParametersProviderDecidesWhereDependenciesAreDeployed() throws IOException {
        publish(SHARED_V1, dependencyPackage("shared", "v1"));
        List<String> creationChecks = new ArrayList<>();
        manager.setDependencyParametersProvider((projectName, consumerParameters) -> {
            String project = projectName == null ? "consumerProject" : projectName;
            ObjectPredicate inProject = o -> project.equals(((AutomationPackage) o).getAttribute("project"));
            return new AutomationPackageDependencyParameters(o -> ((AbstractOrganizableObject) o).addAttribute("project", project),
                consumerParameters.objectPredicate, consumerParameters.writeAccessValidator, consumerParameters.actorUser, inProject, () -> {
                creationChecks.add(project);
                if (project.equals("Forbidden")) {
                    throw new AutomationPackageManagerException("Not allowed to deploy in " + project);
                }
            });
        });
        AutomationPackage consumer1 = automationPackageAccessor.get(deploy(consumerPackage("consumer1", SHARED_V1), "Common"));
        AutomationPackage common = dependencyOf(consumer1, 0);
        AutomationPackage reused = dependencyOf(automationPackageAccessor.get(deploy(consumerPackage("consumer2", SHARED_V1), "Common")), 0);
        AutomationPackage local = dependencyOf(automationPackageAccessor.get(deploy(consumerPackage("consumer3", SHARED_V1))), 0);

        // The project is stored, so that a reload of the automation package deploys its dependencies in the same project
        assertEquals("Common", consumer1.getDependenciesProjectName());
        assertEquals("Common", new AutomationPackageUpdateParameterBuilder().forRedeployPackage(new ObjectHookRegistry(), consumer1,
            new AutomationPackageUpdateParameterBuilder().forJunit().build()).build().dependenciesProjectName);
        assertEquals("Common", common.getAttribute("project"));
        assertEquals(common.getId(), reused.getId());
        assertEquals("consumerProject", local.getAttribute("project"));
        assertFalse(local.getId().equals(common.getId()));
        // The check only runs when a dependency is created
        assertEquals(List.of("Common", "consumerProject"), creationChecks);
        assertTrue(manager.getPackagePlans(common.getId()).stream().allMatch(p -> "Common".equals(p.getAttribute("project"))));

        AutomationPackageManagerException e = assertThrows(AutomationPackageManagerException.class,
            () -> deploy(consumerPackage("consumer4", SHARED_V1), "Forbidden"));
        assertTrue(e.getMessage(), e.getMessage().contains("Not allowed to deploy in Forbidden"));
    }

    @Test
    public void dependenciesAndConsumersAreListedWhenReadable() throws IOException {
        publish(SHARED_V1, dependencyPackage("shared", "v1"));
        publish(OTHER, dependencyPackage("other", "v1"));
        ObjectId consumer1 = deploy(consumerPackage("consumer1", OTHER, SHARED_V1));
        ObjectId consumer2 = deploy(consumerPackage("consumer2", SHARED_V1));
        AutomationPackage other = dependencyOf(automationPackageAccessor.get(consumer1), 0);
        AutomationPackage shared = dependencyOf(automationPackageAccessor.get(consumer1), 1);

        assertEquals(List.of(other.getId(), shared.getId()), ids(manager.getDependencies(consumer1, o -> true)));
        assertEquals(Set.of(consumer1, consumer2), Set.copyOf(ids(manager.getConsumers(shared.getId(), o -> true))));

        // Only what is readable is returned, e.g. the automation packages of the current project
        ObjectPredicate withoutConsumer2AndOther = o -> !((AutomationPackage) o).getId().equals(consumer2) && !((AutomationPackage) o).getId().equals(other.getId());
        assertEquals(List.of(shared.getId()), ids(manager.getDependencies(consumer1, withoutConsumer2AndOther)));
        assertEquals(List.of(consumer1), ids(manager.getConsumers(shared.getId(), withoutConsumer2AndOther)));
        assertThrows(AutomationPackageManagerException.class, () -> manager.getConsumers(other.getId(), withoutConsumer2AndOther));
    }

    @Test
    public void theAutomationPackageTableHidesDependenciesByDefault() throws IOException {
        publish(SHARED_V1, dependencyPackage("shared", "v1"));
        ObjectId consumer = deploy(consumerPackage("consumer1", SHARED_V1));
        ObjectId dependency = dependencyOf(automationPackageAccessor.get(consumer), 0).getId();

        assertEquals(Set.of(consumer), findInTable(null));
        assertEquals(Set.of(consumer), findInTable(new AutomationPackageTableParameters()));
        AutomationPackageTableParameters includingDependencies = new AutomationPackageTableParameters();
        includingDependencies.setIncludeDependencies(true);
        assertEquals(Set.of(consumer, dependency), findInTable(includingDependencies));

        // Only the dependencies declared by the named automation package
        publish(OTHER, dependencyPackage("other", "v1"));
        ObjectId otherConsumer = deploy(consumerPackage("consumer2", OTHER));
        ObjectId otherDependency = dependencyOf(automationPackageAccessor.get(otherConsumer), 0).getId();
        AutomationPackageTableParameters dependenciesOfConsumer = new AutomationPackageTableParameters();
        dependenciesOfConsumer.setAutomationPackageId(consumer.toHexString());
        assertEquals(Set.of(consumer, otherConsumer, dependency), findInTable(dependenciesOfConsumer));
        AutomationPackageTableParameters dependenciesOfOther = new AutomationPackageTableParameters();
        dependenciesOfOther.setAutomationPackageId(otherConsumer.toHexString());
        assertEquals(Set.of(consumer, otherConsumer, otherDependency), findInTable(dependenciesOfOther));
        // An invalid id names no automation package
        AutomationPackageTableParameters invalidId = new AutomationPackageTableParameters();
        invalidId.setAutomationPackageId("invalid");
        assertEquals(Set.of(consumer, otherConsumer), findInTable(invalidId));

        // A dependency shows the names of the automation packages declaring it
        AutomationPackageTableTransformer transformer = new AutomationPackageTableTransformer(resourceManager, automationPackageAccessor);
        AutomationPackageTableRecord dependencyRecord = new AutomationPackageTableRecord();
        dependencyRecord.setId(dependency);
        dependencyRecord.setDependencyInfo(new AutomationPackageDependencyInfo(SHARED_V1, null));
        assertEquals(List.of("consumer1"), transformer.apply(dependencyRecord, null).getConsumerNames());
        // A consumer shows the names of its dependencies
        AutomationPackageTableRecord consumerRecord = new AutomationPackageTableRecord();
        consumerRecord.setId(consumer);
        consumerRecord.setAutomationPackageDependencyIds(List.of(dependency.toHexString()));
        AutomationPackageTableRecord transformedConsumer = transformer.apply(consumerRecord, null);
        assertNull(transformedConsumer.getConsumerNames());
        assertEquals(List.of("shared"), transformedConsumer.getDependencyNames());
        // The table reads the automation packages as table records, also from an in-memory collection (Step Studio)
        InMemoryCollectionFactory inMemoryCollectionFactory = new InMemoryCollectionFactory(new Properties());
        inMemoryCollectionFactory.getCollection(AutomationPackageEntity.entityName, AutomationPackage.class).save(automationPackageAccessor.get(dependency));
        AutomationPackageTableRecord storedDependency = inMemoryCollectionFactory
            .getCollection(AutomationPackageEntity.entityName, AutomationPackageTableRecord.class)
            .find(Filters.empty(), null, null, null, 0).findFirst().orElseThrow();
        assertEquals(List.of("consumer1"), transformer.apply(storedDependency, null).getConsumerNames());
    }

    private Set<ObjectId> findInTable(AutomationPackageTableParameters tableParameters) {
        return automationPackageAccessor.getCollectionDriver().find(AutomationPackageTableParameters.getTableFilter(tableParameters, automationPackageAccessor), null, null, null, 0)
            .map(AutomationPackage::getId).collect(Collectors.toSet());
    }

    private static List<ObjectId> ids(List<AutomationPackage> automationPackages) {
        return automationPackages.stream().map(AutomationPackage::getId).toList();
    }

    @Test
    public void dependenciesAreDeployedWithoutTheirConsumer() throws IOException {
        publish(SHARED_V1, dependencyPackage("shared", "v1"));
        AutomationPackageDependencyDeclaration shared = new AutomationPackageDependencyDeclaration(SHARED_V1, null);
        AutomationPackageDependencyDeclaration missing = new AutomationPackageDependencyDeclaration(MISSING, null);

        List<AutomationPackageDependencyDeployment> deployments = manager.deployDependencies(List.of(missing, shared),
            new AutomationPackageUpdateParameterBuilder().forJunit().build());

        // Each dependency is deployed on its own: the missing one does not stop the other one
        assertEquals(2, deployments.size());
        assertFalse(deployments.get(0).isDeployed());
        assertTrue(deployments.get(0).error(), deployments.get(0).error().startsWith("Unable to deploy the dependency '" + MISSING + "'"));
        assertTrue(deployments.get(1).isDeployed());
        AutomationPackage dependency = automationPackageAccessor.get(deployments.get(1).automationPackageId());
        assertTrue(dependency.isDependency());
        assertEquals(List.of("SharedPlan"), names(manager.getPackagePlans(dependency.getId())));
        // Only the dependency is deployed
        assertEquals(1, automationPackageAccessor.stream().count());
    }

    @Test
    public void parallelDeploymentsCreateADependencyOnce() throws Exception {
        publish(SHARED_V1, dependencyPackage("shared", "v1"));
        int consumers = 6;
        List<File> archives = new ArrayList<>();
        for (int i = 0; i < consumers; i++) {
            archives.add(consumerPackage("consumer" + i, SHARED_V1));
        }

        ExecutorService executor = Executors.newFixedThreadPool(consumers);
        try {
            List<Future<ObjectId>> deployments = new ArrayList<>();
            for (File archive : archives) {
                deployments.add(executor.submit(() -> deploy(archive)));
            }
            Set<String> dependencyIds = new HashSet<>();
            for (Future<ObjectId> deployment : deployments) {
                dependencyIds.addAll(automationPackageAccessor.get(deployment.get(60, TimeUnit.SECONDS)).getAutomationPackageDependencyIds());
            }
            assertEquals(1, dependencyIds.size());
            assertEquals(consumers + 1, automationPackageAccessor.stream().count());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    public void anUnusedDependencyIsDeletedOnceItsExecutionsAreDone() throws Exception {
        publish(SHARED_V1, dependencyPackage("shared", "v1"));
        ObjectId consumer = deploy(consumerPackage("consumer1", SHARED_V1));
        ObjectId dependencyId = dependencyOf(automationPackageAccessor.get(consumer), 0).getId();

        // A running execution holds the read lock of the dependency
        assertTrue(automationPackageLocks.tryReadLock(dependencyId.toHexString()));
        try {
            remove(consumer);
            assertTrue(exists(dependencyId));
        } finally {
            automationPackageLocks.readUnlock(dependencyId.toHexString());
        }

        long deadline = System.currentTimeMillis() + 10_000;
        while (exists(dependencyId) && System.currentTimeMillis() < deadline) {
            Thread.sleep(50);
        }
        assertFalse(exists(dependencyId));
    }

    private ObjectId deploy(File archive) throws IOException {
        return deploy(archive, null);
    }

    private ObjectId deploy(File archive, String dependenciesProjectName) throws IOException {
        try (InputStream is = new FileInputStream(archive)) {
            return manager.createOrUpdateAutomationPackage(new AutomationPackageUpdateParameterBuilder().forJunit()
                .withApSource(AutomationPackageFileSource.withInputStream(is, archive.getName()))
                .withDependenciesProjectName(dependenciesProjectName)
                .build()).getId();
        }
    }

    private void remove(ObjectId id) {
        manager.removeAutomationPackage(id, "testUser", o -> true, WriteAccessValidator.NO_CHECKS_VALIDATOR);
    }

    private boolean exists(ObjectId id) {
        return automationPackageAccessor.get(id) != null;
    }

    private Set<ObjectId> consumerIds(ObjectId dependencyId) {
        return automationPackageAccessor.findConsumersOfDependency(dependencyId).stream().map(AutomationPackage::getId).collect(Collectors.toSet());
    }

    private AutomationPackage dependencyOf(AutomationPackage consumer, int index) {
        return automationPackageAccessor.get(consumer.getAutomationPackageDependencyIds().get(index));
    }

    private static List<String> names(List<? extends AbstractOrganizableObject> entities) {
        return entities.stream().map(e -> e.getAttribute(AbstractOrganizableObject.NAME)).toList();
    }

    private Map<MavenArtifactIdentifier, ResolvedMavenArtifact> mavenMocks() {
        return ((MockedAutomationPackageProvidersResolver) manager.getProvidersResolver()).getMavenArtifactMocks();
    }

    private void publish(String coordinates, File archive) {
        mavenMocks().put(MavenArtifactIdentifier.fromShortString(coordinates), new ResolvedMavenArtifact(archive, null));
    }

    /**
     * @param dependencies either Maven coordinates, each becoming a declaration, or one raw YAML block of declarations
     */
    private File consumerPackage(String name, String... dependencies) throws IOException {
        StringBuilder yaml = new StringBuilder("""
            version: 1.4.0
            name: %s
            plans:
              - name: ConsumerPlan
                root:
                  testCase:
                    children:
                      - echo:
                          text: "consumer"
            dependencies:
            """.formatted(name));
        for (String dependency : dependencies) {
            yaml.append(dependency.startsWith("mvn:") ? "  - package: " + dependency + "\n" : dependency);
        }
        return archive(name, yaml.toString());
    }

    private File dependencyPackage(String name, String version) throws IOException {
        return archive(name + "-" + version, dependencyYaml(name, version, false));
    }

    /**
     * @param nestedDependency true to declare a dependency, which is ignored when the package is itself a dependency
     */
    private static String dependencyYaml(String name, String version, boolean nestedDependency) {
        String yaml = """
            version: 1.4.0
            name: %1$s
            keywords:
              - Composite:
                  name: %2$sKeyword
                  plan:
                    root:
                      testCase:
                        children:
                          - echo:
                              text: "%3$s"
            plans:
              - name: %2$sPlan
                root:
                  testCase:
                    children:
                      - echo:
                          text: "%3$s"
            parameters:
              - key: %1$sParam
                value: %3$s
            schedules:
              - name: %1$sSchedule
                cron: "0 * * * *"
                planName: %2$sPlan
            """.formatted(name, Character.toUpperCase(name.charAt(0)) + name.substring(1), version);
        return nestedDependency ? yaml + "dependencies:\n  - package: mvn:ch.exense.test:nested:1.0.0\n" : yaml;
    }

    private File archive(String name, String descriptor) throws IOException {
        File directory = new File(temporaryDirectory(), name);
        Files.createDirectories(directory.toPath());
        Files.writeString(new File(directory, "automation-package.yaml").toPath(), descriptor);
        File archive = new File(temporaryDirectory(), name + ".stz");
        FileHelper.zip(directory, archive);
        return archive;
    }

    private File temporaryDirectory() throws IOException {
        File directory = Files.createTempDirectory("ap-dependencies-test").toFile();
        temporaryDirectories.add(directory);
        return directory;
    }
}
