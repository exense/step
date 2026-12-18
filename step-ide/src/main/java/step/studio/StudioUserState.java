package step.studio;

import ch.exense.commons.app.Configuration;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * The state the Studio keeps for the user between runs: the automation packages opened recently and the ports of the
 * previous starts. It is kept in a file rather than in the browser, whose storage depends on the port of the Studio.
 * The file is read at each request, so that several Studios share it.
 */
public class StudioUserState {

    /**
     * The environment variable with the path of the state file. It takes precedence over {@link #STATE_FILE_PROPERTY}.
     */
    public static final String STATE_FILE_ENVIRONMENT_VARIABLE = "STEP_STUDIO_STATE";
    /**
     * The property of studio.properties with the path of the state file.
     */
    public static final String STATE_FILE_PROPERTY = "studio.state.file";

    static final int MAX_RECENT_AUTOMATION_PACKAGES = 10;
    /**
     * The number of ports remembered: one per Studio running at the same time
     */
    static final int MAX_PORTS = 5;

    private static final Logger logger = LoggerFactory.getLogger(StudioUserState.class);

    private final Path file;
    private final ObjectMapper mapper = new ObjectMapper().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    /**
     * An automation package opened recently.
     *
     * @param directory the absolute path of its directory
     * @param name      its name, possibly {@code null}
     */
    public record RecentAutomationPackage(String directory, String name) {
    }

    /**
     * The content of the state file.
     *
     * @param ports    the ports the Studio backend chose at its previous starts, in the order they were first used.
     *                 {@code null} if none was saved
     * @param lastPort the single port saved by older versions, only read when there is no {@code ports}
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record State(List<RecentAutomationPackage> recentAutomationPackages, List<Integer> ports, Integer lastPort) {
    }

    public StudioUserState(Path file) {
        this.file = Objects.requireNonNull(file, "file must not be null").toAbsolutePath().normalize();
    }

    /**
     * @param environment gives the value of an environment variable, e.g. {@code System::getenv}
     * @return the state file: the one of {@link #STATE_FILE_ENVIRONMENT_VARIABLE}, otherwise the one of
     * {@link #STATE_FILE_PROPERTY}, otherwise {@code .step/studio-state.json} in the home directory of the user
     */
    public static Path resolveFile(Configuration configuration, Function<String, String> environment) {
        Objects.requireNonNull(configuration, "configuration must not be null");
        Objects.requireNonNull(environment, "environment must not be null");
        String location = stripQuotes(environment.apply(STATE_FILE_ENVIRONMENT_VARIABLE));
        if (location == null) {
            location = stripQuotes(configuration.getProperty(STATE_FILE_PROPERTY));
        }
        if (location == null) {
            return Path.of(System.getProperty("user.home"), ".step", "studio-state.json");
        } else {
            return Path.of(location);
        }
    }

    public Path getFile() {
        return file;
    }

    /**
     * @return the automation packages opened recently, the last one first. Empty if the file is missing or cannot be
     * read
     */
    public List<RecentAutomationPackage> getRecentAutomationPackages() {
        return readState().recentAutomationPackages();
    }

    /**
     * @return the ports the Studio backend chose at its previous starts, in the order they were first used. Empty if
     * none was saved
     */
    public List<Integer> getPorts() {
        return readState().ports();
    }

    /**
     * Adds the port the Studio backend chose after the remembered ones, to try it again at the next starts. A port
     * already remembered keeps its place. Once {@link #MAX_PORTS} ports are remembered, no other one is added. If the
     * file cannot be written, a warning is logged and the Studio goes on without it.
     */
    public void rememberPort(int port) {
        State state = readState();
        if (state.ports().contains(port) || state.ports().size() >= MAX_PORTS) {
            return;
        }
        List<Integer> ports = new ArrayList<>(state.ports());
        ports.add(port);
        writeOrWarn(new State(state.recentAutomationPackages(), ports, null), "The port of the Studio is not saved.");
    }

    /**
     * @return the directory containing the automation package opened last, if it still exists
     */
    public Optional<Path> getLastDirectory() {
        return getRecentAutomationPackages().stream()
            .map(recent -> Path.of(recent.directory()).getParent())
            .filter(Objects::nonNull)
            .findFirst()
            .filter(Files::isDirectory);
    }

    /**
     * Puts an automation package first in the recently opened ones. If the file cannot be written, a warning is logged
     * and the Studio goes on without it.
     *
     * @param name the name of the automation package, possibly {@code null}
     */
    public void addRecentAutomationPackage(Path directory, String name) {
        Objects.requireNonNull(directory, "directory must not be null");
        String absoluteDirectory = directory.toAbsolutePath().normalize().toString();
        State state = readState();
        List<RecentAutomationPackage> recent = new ArrayList<>(state.recentAutomationPackages());
        recent.removeIf(automationPackage -> absoluteDirectory.equals(automationPackage.directory()));
        recent.add(0, new RecentAutomationPackage(absoluteDirectory, name));
        if (recent.size() > MAX_RECENT_AUTOMATION_PACKAGES) {
            recent = recent.subList(0, MAX_RECENT_AUTOMATION_PACKAGES);
        }
        writeOrWarn(new State(recent, state.ports(), null), "The recently opened automation packages are not saved.");
    }

    /**
     * @return the content of the file, with the single port of older versions as the first port. Empty if the file is
     * missing or cannot be read
     */
    private State readState() {
        if (Files.isRegularFile(file)) {
            try {
                State state = mapper.readValue(file.toFile(), State.class);
                List<RecentAutomationPackage> recent = state.recentAutomationPackages() == null ? List.of()
                    : List.copyOf(state.recentAutomationPackages());
                List<Integer> ports;
                if (state.ports() != null) {
                    ports = state.ports().stream().filter(Objects::nonNull).toList();
                } else {
                    ports = state.lastPort() == null ? List.of() : List.of(state.lastPort());
                }
                return new State(recent, ports, null);
            } catch (IOException e) {
                logger.warn("Unable to read the Studio state file {}. It is ignored.", file, e);
            }
        }
        return new State(List.of(), List.of(), null);
    }

    private void writeOrWarn(State state, String consequence) {
        try {
            write(state);
        } catch (IOException e) {
            logger.warn("Unable to write the Studio state file {}. {} Set the environment variable {} to the path of a"
                + " writable file.", file, consequence, STATE_FILE_ENVIRONMENT_VARIABLE, e);
        }
    }

    private void write(State state) throws IOException {
        Path directory = file.getParent();
        Files.createDirectories(directory);
        // Written next to the file and moved into place, so that the file is never left half written
        Path temporaryFile = Files.createTempFile(directory, file.getFileName().toString(), ".tmp");
        try {
            mapper.writerWithDefaultPrettyPrinter().writeValue(temporaryFile.toFile(), state);
            try {
                Files.move(temporaryFile, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporaryFile, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporaryFile);
        }
    }

    /**
     * @return the value without one pair of surrounding quotes, as environment variables often have them on Windows.
     * {@code null} if the value is {@code null} or blank
     */
    private static String stripQuotes(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            trimmed = trimmed.substring(1, trimmed.length() - 1).trim();
        }
        return trimmed.isEmpty() ? null : trimmed;
    }
}
