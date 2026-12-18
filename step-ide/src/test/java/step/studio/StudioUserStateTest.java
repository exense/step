package step.studio;

import ch.exense.commons.app.Configuration;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class StudioUserStateTest {

    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void theLastOpenedAutomationPackageComesFirst() throws IOException {
        Path workspace = temporaryFolder.newFolder("workspace").toPath();
        Path first = Files.createDirectory(workspace.resolve("first"));
        Path second = Files.createDirectory(workspace.resolve("second"));
        StudioUserState state = new StudioUserState(workspace.resolve(".step/studio-state.json"));

        state.addRecentAutomationPackage(first, "First");
        state.addRecentAutomationPackage(second, "Second");
        state.addRecentAutomationPackage(first, "First renamed");

        // Read by another instance, as another Studio would
        List<StudioUserState.RecentAutomationPackage> recent = new StudioUserState(state.getFile()).getRecentAutomationPackages();
        assertEquals(List.of(
            new StudioUserState.RecentAutomationPackage(first.toAbsolutePath().toString(), "First renamed"),
            new StudioUserState.RecentAutomationPackage(second.toAbsolutePath().toString(), "Second")), recent);
        assertEquals(Optional.of(workspace.toAbsolutePath()), state.getLastDirectory());
    }

    @Test
    public void onlyTheLastTenAutomationPackagesAreKept() throws IOException {
        Path workspace = temporaryFolder.newFolder("workspace").toPath();
        StudioUserState state = new StudioUserState(workspace.resolve("state.json"));

        IntStream.range(0, 12).forEach(i -> state.addRecentAutomationPackage(workspace.resolve("ap" + i), "AP " + i));

        List<String> names = state.getRecentAutomationPackages().stream()
            .map(StudioUserState.RecentAutomationPackage::name)
            .collect(Collectors.toList());
        assertEquals(List.of("AP 11", "AP 10", "AP 9", "AP 8", "AP 7", "AP 6", "AP 5", "AP 4", "AP 3", "AP 2"), names);
    }

    @Test
    public void aMissingOrCorruptFileGivesNoRecentAutomationPackage() throws IOException {
        Path workspace = temporaryFolder.newFolder("workspace").toPath();
        StudioUserState missing = new StudioUserState(workspace.resolve("missing.json"));
        assertTrue(missing.getRecentAutomationPackages().isEmpty());
        assertEquals(Optional.empty(), missing.getLastDirectory());

        Path corruptFile = Files.writeString(workspace.resolve("corrupt.json"), "{ not json");
        assertTrue(new StudioUserState(corruptFile).getRecentAutomationPackages().isEmpty());
    }

    @Test
    public void thePortsAndTheRecentAutomationPackagesKeepEachOther() throws IOException {
        Path workspace = temporaryFolder.newFolder("workspace").toPath();
        StudioUserState state = new StudioUserState(workspace.resolve("state.json"));
        assertEquals(List.of(), state.getPorts());

        state.addRecentAutomationPackage(workspace.resolve("ap"), "AP");
        state.rememberPort(12345);
        state.addRecentAutomationPackage(workspace.resolve("other"), "Other");

        assertEquals(List.of(12345), state.getPorts());
        assertEquals(List.of("Other", "AP"), state.getRecentAutomationPackages().stream()
            .map(StudioUserState.RecentAutomationPackage::name)
            .collect(Collectors.toList()));
    }

    @Test
    public void thePortsKeepTheOrderTheyWereFirstUsedIn() throws IOException {
        StudioUserState state = new StudioUserState(temporaryFolder.newFolder("workspace").toPath().resolve("state.json"));

        state.rememberPort(8080);
        state.rememberPort(12345);
        state.rememberPort(8080);
        IntStream.range(0, StudioUserState.MAX_PORTS).forEach(i -> state.rememberPort(20000 + i));

        assertEquals(List.of(8080, 12345, 20000, 20001, 20002), state.getPorts());
    }

    @Test
    public void theSinglePortOfAnOlderVersionIsTheFirstPort() throws IOException {
        Path file = Files.writeString(temporaryFolder.newFolder("workspace").toPath().resolve("state.json"),
            "{\"recentAutomationPackages\": [], \"lastPort\": 12345}");
        StudioUserState state = new StudioUserState(file);

        state.rememberPort(8080);

        assertEquals(List.of(12345, 8080), state.getPorts());
        assertTrue(Files.readString(file), !Files.readString(file).contains("lastPort"));
    }

    @Test
    public void aDeletedDirectoryIsNotTheLastDirectory() throws IOException {
        Path workspace = temporaryFolder.newFolder("workspace").toPath();
        StudioUserState state = new StudioUserState(workspace.resolve("state.json"));

        state.addRecentAutomationPackage(workspace.resolve("deleted/ap"), "AP");

        assertEquals(Optional.empty(), state.getLastDirectory());
    }

    @Test
    public void anUnwritableFileOnlyLosesTheHistory() throws IOException {
        // The parent of the state file is a regular file: the directory cannot be created
        Path blocker = temporaryFolder.newFile("blocker").toPath();
        StudioUserState state = new StudioUserState(blocker.resolve("state.json"));

        state.addRecentAutomationPackage(temporaryFolder.getRoot().toPath(), "AP");

        assertTrue(state.getRecentAutomationPackages().isEmpty());
    }

    @Test
    public void theEnvironmentVariableTakesPrecedenceOverTheProperty() {
        Configuration configuration = new Configuration();
        configuration.putProperty(StudioUserState.STATE_FILE_PROPERTY, "/from/property.json");

        assertEquals(Path.of("/from/environment.json"),
            StudioUserState.resolveFile(configuration, Map.of(StudioUserState.STATE_FILE_ENVIRONMENT_VARIABLE, "\"/from/environment.json\"")::get));
        assertEquals(Path.of("/from/property.json"), StudioUserState.resolveFile(configuration, Map.<String, String>of()::get));
        assertEquals(Path.of(System.getProperty("user.home"), ".step", "studio-state.json"),
            StudioUserState.resolveFile(new Configuration(), Map.<String, String>of()::get));
    }
}
