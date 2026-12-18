package step.repositories.artifact;

import org.apache.maven.model.building.DefaultModelBuilderFactory;
import org.apache.maven.model.building.ModelBuilder;
import org.apache.maven.repository.internal.MavenRepositorySystemUtils;
import org.apache.maven.settings.*;
import org.apache.maven.settings.building.*;
import org.eclipse.aether.DefaultRepositorySystemSession;
import org.eclipse.aether.RepositorySystem;
import org.eclipse.aether.RepositorySystemSession;
import org.eclipse.aether.artifact.Artifact;
import org.eclipse.aether.connector.basic.BasicRepositoryConnectorFactory;
import org.eclipse.aether.impl.DefaultServiceLocator;
import org.eclipse.aether.metadata.DefaultMetadata;
import org.eclipse.aether.metadata.Metadata;
import org.eclipse.aether.repository.Authentication;
import org.eclipse.aether.repository.LocalRepository;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.resolution.*;
import org.eclipse.aether.spi.connector.RepositoryConnectorFactory;
import org.eclipse.aether.spi.connector.transport.TransporterFactory;
import org.eclipse.aether.transfer.ArtifactNotFoundException;
import org.eclipse.aether.transfer.ArtifactTransferException;
import org.eclipse.aether.transfer.MetadataNotFoundException;
import org.eclipse.aether.transfer.MetadataTransferException;
import org.eclipse.aether.transport.file.FileTransporterFactory;
import org.eclipse.aether.transport.http.HttpTransporterFactory;
import org.eclipse.aether.util.repository.AuthenticationBuilder;
import org.eclipse.aether.util.repository.DefaultMirrorSelector;
import org.eclipse.aether.util.repository.DefaultProxySelector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Node;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathFactory;
import java.io.File;
import java.time.Duration;
import java.util.*;

public class MavenArtifactClient {

    private static final String AETHER_SNAPSHOT_PROPERTY = "aether.artifactResolver.snapshotNormalization";
    private static final String MAVEN_CENTRAL_ID = "central";
    private static final String MAVEN_CENTRAL_URL = "https://repo.maven.apache.org/maven2/";
    private final Settings settings;
    private final RepositorySystem repositorySystem;
    private final File localRepository;
    private final boolean commandLineDefaults;
    private volatile boolean cleanupEnabled = false;

    private static final Logger logger = LoggerFactory.getLogger(MavenArtifactClient.class);

    public MavenArtifactClient(String settingsXml, File localRepository, Duration maxAge, Duration cleanupFrequency) throws SettingsBuildingException {
        this(settingsXml, localRepository, maxAge, cleanupFrequency, false);
    }

    /**
     * @param localRepository     the local repository. With the command line defaults, the {@code localRepository} of
     *                            the settings replaces it
     * @param commandLineDefaults true to read the settings like the Maven command line does, for a user's own
     *                            {@code settings.xml}. The client then resolves the system properties, such as
     *                            {@code ${user.home}}, uses Maven Central as default repository, and follows the
     *                            {@code localRepository} and {@code offline} settings. Environment variables are
     *                            resolved in every case
     */
    public MavenArtifactClient(String settingsXml, File localRepository, Duration maxAge, Duration cleanupFrequency,
                               boolean commandLineDefaults) throws SettingsBuildingException {
        // SNAPSHOT jar files cannot be read without this property
        // let the user a chance to still override it
        if (System.getProperty(AETHER_SNAPSHOT_PROPERTY) == null) {
            System.setProperty(AETHER_SNAPSHOT_PROPERTY, "false");
        }

        this.commandLineDefaults = commandLineDefaults;
        settings = createSettings(settingsXml, commandLineDefaults);
        repositorySystem = getRepositorySystem();
        String settingsLocalRepository = settings.getLocalRepository();
        if (commandLineDefaults && settingsLocalRepository != null && !settingsLocalRepository.isBlank()) {
            this.localRepository = new File(settingsLocalRepository);
        } else {
            this.localRepository = localRepository;
        }
        if (maxAge != null && maxAge.toMillis() > 0L) {
            enableAutomaticCleanup(maxAge, cleanupFrequency);
        }
    }

    private static RepositorySystem getRepositorySystem() {
        final DefaultServiceLocator locator = MavenRepositorySystemUtils.newServiceLocator();
        locator.setServices(ModelBuilder.class, new DefaultModelBuilderFactory().newInstance());

        locator.addService(RepositoryConnectorFactory.class, BasicRepositoryConnectorFactory.class);
        locator.addService(TransporterFactory.class, FileTransporterFactory.class);
        locator.addService(TransporterFactory.class, HttpTransporterFactory.class);

        return locator.getService(RepositorySystem.class);
    }

    private static Settings createSettings(String settingsXml, boolean commandLineDefaults) throws SettingsBuildingException {
        DefaultSettingsBuilderFactory settingsBuilderFactory = new DefaultSettingsBuilderFactory();
        SettingsBuilder settingsBuilder = settingsBuilderFactory.newInstance();
        DefaultSettingsBuildingRequest request = new DefaultSettingsBuildingRequest();
        request.setUserSettingsSource(new StringSettingsSource(settingsXml));
        if (commandLineDefaults) {
            // The settings builder always resolves the environment variables. The Maven command line also resolves
            // the system properties, e.g. ${user.home}
            Properties properties = new Properties();
            properties.putAll(System.getProperties());
            request.setSystemProperties(properties);
        }
        SettingsBuildingResult settingsBuildingResult = settingsBuilder.build(request);
        Settings effectiveSettings = settingsBuildingResult.getEffectiveSettings();
        return effectiveSettings;
    }

    private static org.eclipse.aether.repository.Proxy convertFromMavenProxy(org.apache.maven.settings.Proxy proxy) {
        org.eclipse.aether.repository.Proxy result = null;
        if (proxy != null) {
            Authentication auth = new AuthenticationBuilder().addUsername(proxy.getUsername())
                .addPassword(proxy.getPassword()).build();
            result = new org.eclipse.aether.repository.Proxy(proxy.getProtocol(), proxy.getHost(), proxy.getPort(), auth);
        }
        return result;
    }

    public ResolvedMavenArtifact getArtifact(final Artifact artifact) throws ArtifactResolutionException {
        return getArtifact(artifact, null);
    }

    public ResolvedMavenArtifact getArtifact(final Artifact artifact, Long currentSnapshotTimestamp) throws ArtifactResolutionException {
        RepositorySystemSession session = getSession();
        ArtifactRequest artifactRequest = new ArtifactRequest();
        artifactRequest.setArtifact(artifact);
        List<RemoteRepository> enabledRepositoriesFromProfile = getEnabledRepositoriesFromProfile();
        artifactRequest.setRepositories(enabledRepositoriesFromProfile);
        File result;

        ArtifactResult artifactResult;
        try {
            artifactResult = repositorySystem.resolveArtifact(session, artifactRequest);
        } catch (ArtifactResolutionException e) {
            ArtifactResolutionException reportedException = withRemoteRepositoryFailures(artifact, e);
            // This is the single place where the full failure (including stack trace) is logged. Callers only propagate the message.
            logger.error("Error while resolving artifact {} from repositories {}", artifact, enabledRepositoriesFromProfile, reportedException);
            throw reportedException;
        }
        Artifact resolvedArtifact = artifactResult.getArtifact();
        if (resolvedArtifact != null) {
            result = resolvedArtifact.getFile();
            // 3. Get the latest metadata after download (same timestamp for all classifiers)
            SnapshotMetadata latestMetadata = fetchSnapshotMetadata(artifact, session, currentSnapshotTimestamp);
            return new ResolvedMavenArtifact(result, latestMetadata);
        } else {
            artifactResult.getExceptions().forEach(e -> logger.error("Error while resolving artifact " + artifact.toString(), e));
            throw new RuntimeException("The resolution of the artifact failed. See the logs for more details");
        }
    }

    /**
     * The resolver only reports its first failure in the exception message. For versions resolved through
     * maven-metadata.xml (LATEST, RELEASE, ranges and SNAPSHOTs), that is the miss in the local repository, which
     * hides remote repositories that could not be accessed (unknown host, connection refused, authentication...),
     * typically due to an incorrect settings.xml. When such failures occur, they are all reported in the message.
     *
     * @return a new exception listing the failures to access remote repositories, or the original exception if there are none
     */
    static ArtifactResolutionException withRemoteRepositoryFailures(Artifact artifact, ArtifactResolutionException e) {
        List<Exception> failures = new ArrayList<>();
        for (ArtifactResult result : e.getResults()) {
            for (Exception exception : result.getExceptions()) {
                failures.add(exception);
                if (exception instanceof VersionResolutionException versionResolutionException) {
                    VersionResult versionResult = versionResolutionException.getResult();
                    if (versionResult != null) {
                        failures.addAll(versionResult.getExceptions());
                    }
                }
            }
        }

        // Exceptions don't override equals(), so this set only drops the same instance reported twice
        Set<Exception> accessFailures = new LinkedHashSet<>();
        Set<String> accessFailureMessages = new LinkedHashSet<>();
        Set<String> notFoundMessages = new LinkedHashSet<>();
        for (Exception failure : failures) {
            if (!isFromRemoteRepository(failure)) {
                continue;
            }
            if (failure instanceof MetadataNotFoundException || failure instanceof ArtifactNotFoundException) {
                notFoundMessages.add(failure.getMessage());
            } else {
                accessFailures.add(failure);
                accessFailureMessages.add(failure.getMessage());
            }
        }

        if (accessFailures.isEmpty()) {
            return e;
        }

        StringBuilder message = new StringBuilder("Failed to resolve artifact ").append(artifact)
            .append(". Some remote repositories could not be accessed, please check the repositories configured in the Maven settings.xml: ")
            .append(String.join("; ", accessFailureMessages));
        if (!notFoundMessages.isEmpty()) {
            message.append(". Other repositories reported: ").append(String.join("; ", notFoundMessages));
        }

        Iterator<Exception> accessFailureIterator = accessFailures.iterator();
        ArtifactResolutionException reportedException = new ArtifactResolutionException(e.getResults(), message.toString(), accessFailureIterator.next());
        accessFailureIterator.forEachRemaining(reportedException::addSuppressed);
        return reportedException;
    }

    private static boolean isFromRemoteRepository(Exception failure) {
        if (failure instanceof MetadataTransferException metadataTransferException) {
            return metadataTransferException.getRepository() != null;
        } else if (failure instanceof ArtifactTransferException artifactTransferException) {
            return artifactTransferException.getRepository() != null;
        } else {
            return false;
        }
    }

    private static boolean isNewSnapshot(Long existingSnapshotTimestamp, long snapshotRemoteTimestamp) {
        return existingSnapshotTimestamp == null || snapshotRemoteTimestamp <= 0 || snapshotRemoteTimestamp > existingSnapshotTimestamp;
    }

    public SnapshotMetadata fetchSnapshotMetadata(Artifact artifact, Long existingSnapshotTimestamp) {
        RepositorySystemSession session = getSession();
        return fetchSnapshotMetadata(artifact, session, existingSnapshotTimestamp);
    }

    private SnapshotMetadata fetchSnapshotMetadata(Artifact artifact, RepositorySystemSession session, Long existingSnapshotTimestamp) {
        List<RemoteRepository> repositories = getEnabledRepositoriesFromProfile();

        for (RemoteRepository repository : repositories) {
            try {
                // Use the correct DefaultMetadata constructor
                Metadata metadata = new DefaultMetadata(
                    artifact.getGroupId(),
                    artifact.getArtifactId(),
                    artifact.getVersion(),
                    "maven-metadata.xml",
                    Metadata.Nature.RELEASE_OR_SNAPSHOT
                );

                MetadataRequest metadataRequest = new MetadataRequest();
                metadataRequest.setMetadata(metadata);
                metadataRequest.setRepository(repository); // Singular!

                List<MetadataResult> results = repositorySystem.resolveMetadata(
                    session, Collections.singletonList(metadataRequest));

                if (!results.isEmpty() && !results.get(0).isMissing()) {
                    File metadataFile = results.get(0).getMetadata().getFile();
                    if (metadataFile != null) {
                        return parseSnapshotMetadata(metadataFile, existingSnapshotTimestamp);
                    }
                }
            } catch (Exception e) {
                logger.warn("Failed to fetch metadata from repository {}: {}",
                    repository.getId(), e.getMessage());
            }
        }
        logger.warn("Failed to find metadata for artifact {}:{}:{}", artifact.getGroupId(), artifact.getArtifactId(), artifact.getVersion());
        return null;
    }

    /**
     * Parses maven-metadata.xml file to extract snapshot information
     *
     * @param metadataFile The maven-metadata.xml file
     * @return SnapshotMetadata object with parsed information
     */
    public static SnapshotMetadata parseSnapshotMetadata(File metadataFile, Long existingSnapshotTimestamp) {
        if (metadataFile == null || !metadataFile.exists()) {
            return null;
        }

        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            DocumentBuilder builder = factory.newDocumentBuilder();
            Document doc = builder.parse(metadataFile);

            XPathFactory xPathFactory = XPathFactory.newInstance();
            XPath xpath = xPathFactory.newXPath();

            // Extract lastUpdated - keeping as reference but lastUpdated is usually inaccurate, it better to use the Snapshot timestamp
            String timestamp = getTextContent(xpath, doc, "//versioning/lastUpdated");

            // Extract build number
            String buildNumberStr = getTextContent(xpath, doc, "//versioning/snapshot/buildNumber");
            int buildNumber = -1;
            if (buildNumberStr != null && !buildNumberStr.isEmpty()) {
                try {
                    buildNumber = Integer.parseInt(buildNumberStr);
                } catch (NumberFormatException e) {
                    logger.warn("Invalid build number in metadata: {}", buildNumberStr);
                }
            }


            long snapshotRemoteTimestamp = timestampToEpochMillis(timestamp);
            return new SnapshotMetadata(timestamp, snapshotRemoteTimestamp, buildNumber, isNewSnapshot(existingSnapshotTimestamp, snapshotRemoteTimestamp));

        } catch (Exception e) {
            logger.error("Failed to parse snapshot metadata from file: {}", metadataFile, e);
            return null;
        }
    }

    /**
     * Converts Maven timestamp format (yyyyMMdd.HHmmss) to epoch milliseconds
     */
    public static long timestampToEpochMillis(String mavenTimestamp) {
        if (mavenTimestamp == null || mavenTimestamp.trim().isEmpty() || mavenTimestamp.length() != 14) {
            return -1;
        }

        try {
            // Parse format: yyyyMMddHHmmss -> yyyy-MM-dd HH:mm:ss

            // Extract components
            int year = Integer.parseInt(mavenTimestamp.substring(0, 4));
            int month = Integer.parseInt(mavenTimestamp.substring(4, 6));
            int day = Integer.parseInt(mavenTimestamp.substring(6, 8));

            int hour = Integer.parseInt(mavenTimestamp.substring(8, 10));
            int minute = Integer.parseInt(mavenTimestamp.substring(10, 12));
            int second = Integer.parseInt(mavenTimestamp.substring(12, 14));

            // Create LocalDateTime and convert to epoch
            java.time.LocalDateTime dateTime = java.time.LocalDateTime.of(year, month, day, hour, minute, second);
            return dateTime.atZone(java.time.ZoneOffset.UTC).toInstant().toEpochMilli();

        } catch (Exception e) {
            // Return -1 if parsing fails
            return -1;
        }
    }


    /**
     * Helper method to extract text content from XML using XPath
     */
    private static String getTextContent(XPath xpath, Document doc, String expression) {
        try {
            Node node = (Node) xpath.evaluate(expression, doc, XPathConstants.NODE);
            return node != null ? node.getTextContent().trim() : null;
        } catch (Exception e) {
            logger.debug("XPath expression '{}' not found or invalid", expression);
            return null;
        }
    }

    private DefaultRepositorySystemSession getSession() {
        DefaultRepositorySystemSession session = MavenRepositorySystemUtils.newSession();
        session.setOffline(commandLineDefaults && settings.isOffline());
        // Force the update of SNAPSHOTS. This doesn't affect releases.
        session.setUpdatePolicy("always");

        Proxy activeProxy = settings.getActiveProxy();
        if (activeProxy != null) {
            DefaultProxySelector dps = new DefaultProxySelector();
            dps.add(convertFromMavenProxy(activeProxy), activeProxy.getNonProxyHosts());
            session.setProxySelector(dps);
        }

        final DefaultMirrorSelector mirrorSelector = createMirrorSelector(settings);
        final LazyAuthenticationSelector authSelector = createAuthSelector(settings, mirrorSelector);

        session.setMirrorSelector(mirrorSelector);
        session.setAuthenticationSelector(authSelector);

        LocalRepository localRepo = new LocalRepository(localRepository);
        session.setLocalRepositoryManager(repositorySystem.newLocalRepositoryManager(session, localRepo));

        return session;
    }

    private List<RemoteRepository> getEnabledRepositoriesFromProfile() {
        Set<RemoteRepository> settingsRepos = new HashSet<>();
        List<String> activeProfiles = settings.getActiveProfiles();

        // "Active by default" profiles must be added separately, since they are not recognized as active ones
        for (Profile profile : settings.getProfiles()) {
            Activation activation = profile.getActivation();
            if (activation != null && activation.isActiveByDefault()) {
                activeProfiles.add(profile.getId());
            }
        }

        Map<String, Profile> profiles = settings.getProfilesAsMap();

        // Collect all repositories declared in all active profiles
        for (String id : activeProfiles) {
            Profile profile = profiles.get(id);
            if (profile != null) {
                List<org.apache.maven.settings.Repository> repositories = profile.getRepositories();
                for (org.apache.maven.settings.Repository repository : repositories) {
                    settingsRepos.add(new RemoteRepository.Builder(repository.getId(), repository.getLayout(), repository
                        .getUrl()).build());
                }
            }
        }

        final DefaultMirrorSelector mirrorSelector = createMirrorSelector(settings);
        boolean centralDeclared = settingsRepos.stream().anyMatch(r -> MAVEN_CENTRAL_ID.equals(r.getId()));

        final List<RemoteRepository> mirrorsForSettingsRepos = new ArrayList<>();
        for (Iterator<RemoteRepository> iter = settingsRepos.iterator(); iter.hasNext(); ) {
            RemoteRepository settingsRepository = iter.next();
            RemoteRepository repoMirror = mirrorSelector.getMirror(settingsRepository);
            // If a mirror is available for a repository, then remove the repo, and use the mirror instead
            if (repoMirror != null) {
                iter.remove();
                mirrorsForSettingsRepos.add(repoMirror);
            }
        }
        // The Maven command line always knows Maven Central. A mirror declared for it replaces it as well
        if (commandLineDefaults && !centralDeclared) {
            RemoteRepository central = new RemoteRepository.Builder(MAVEN_CENTRAL_ID, "default", MAVEN_CENTRAL_URL).build();
            RemoteRepository centralMirror = mirrorSelector.getMirror(central);
            mirrorsForSettingsRepos.add(centralMirror != null ? centralMirror : central);
        }
        // We now have a collection of mirrors and un-mirrored repositories.
        settingsRepos.addAll(mirrorsForSettingsRepos);

        Set<RemoteRepository> enrichedRepos = new HashSet<>();
        LazyAuthenticationSelector authSelector = createAuthSelector(settings, mirrorSelector);
        for (RemoteRepository settingsRepo : settingsRepos) {
            // Obtain the Authentication for the repository or it's mirror
            Authentication auth = authSelector.getAuthentication(settingsRepo);
            // All RemoteRepositories (Mirrors and Repositories) constructed so far lack Authentication info.
            // Use the settings repo as the prototype and create an enriched repo with the Authentication.
            enrichedRepos.add(new RemoteRepository.Builder(settingsRepo).setAuthentication(auth).build());
        }
        return new ArrayList<>(enrichedRepos);
    }

    private LazyAuthenticationSelector createAuthSelector(final Settings settings,
                                                          final DefaultMirrorSelector mirrorSelector) {
        LazyAuthenticationSelector authSelector = new LazyAuthenticationSelector(mirrorSelector);
        for (Server server : settings.getServers()) {
            authSelector.add(
                server.getId(),
                new AuthenticationBuilder().addUsername(server.getUsername()).addPassword(server.getPassword())
                    .addPrivateKey(server.getPrivateKey(), server.getPassphrase()).build());
        }
        return authSelector;
    }

    private DefaultMirrorSelector createMirrorSelector(Settings settings) {
        final DefaultMirrorSelector mirrorSelector = new DefaultMirrorSelector();
        final List<Mirror> mirrors = settings.getMirrors();
        if (mirrors != null) {
            for (Mirror mirror : mirrors) {
                mirrorSelector.add(mirror.getId(), mirror.getUrl(), mirror.getLayout(), false, mirror.getMirrorOf(),
                    mirror.getMirrorOfLayouts());
            }
        }
        return mirrorSelector;
    }

    public void enableAutomaticCleanup(Duration maxAge, Duration cleanupFrequency) {
        if (maxAge == null || cleanupFrequency == null) {
            throw new IllegalArgumentException("maxAge and cleanupFrequency cannot be null");
        }

        if (maxAge.isNegative() || maxAge.isZero()) {
            throw new IllegalArgumentException("maxAge must be positive");
        }

        if (cleanupFrequency.isNegative() || cleanupFrequency.isZero()) {
            throw new IllegalArgumentException("cleanupFrequency must be positive");
        }

        MavenCacheCleanupScheduler.getInstance().registerRepository(localRepository, maxAge, cleanupFrequency);
        this.cleanupEnabled = true;
    }

    public void disableAutomaticCleanup() {
        if (cleanupEnabled) {
            MavenCacheCleanupScheduler.getInstance().unregisterRepository(localRepository);
            this.cleanupEnabled = false;
            logger.info("Disabled automatic cleanup for repository: {}", localRepository.getAbsolutePath());
        }
    }

    public boolean isCleanupEnabled() {
        return cleanupEnabled;
    }

    public File getLocalRepository() {
        return localRepository;
    }
}
