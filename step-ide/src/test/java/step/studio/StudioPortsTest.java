package step.studio;

import ch.exense.commons.app.Configuration;
import org.junit.Test;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.HashSet;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class StudioPortsTest {

    @Test
    public void aBundledStudioUsesThePreferredPortIfItIsFree() {
        Configuration configuration = new Configuration();
        StudioPorts.apply(configuration, true, List.of(), port -> true, () -> {
            throw new AssertionError("No free port is needed when the preferred port is free");
        });

        assertEquals("8080", configuration.getProperty("port"));
        assertEquals("http://localhost:8080/", configuration.getProperty("controller.url"));
        assertEquals("0", configuration.getProperty("grid.port"));
    }

    @Test
    public void aBundledStudioUsesAFreePortIfThePreferredPortIsTaken() {
        Configuration configuration = new Configuration();
        StudioPorts.apply(configuration, true, List.of(), port -> false, () -> 12345);

        assertEquals("12345", configuration.getProperty("port"));
        assertEquals("http://localhost:12345/", configuration.getProperty("controller.url"));
        assertEquals("0", configuration.getProperty("grid.port"));
    }

    @Test
    public void aBundledStudioReusesTheRememberedPortIfItIsFree() {
        Configuration configuration = new Configuration();
        OptionalInt chosen = StudioPorts.apply(configuration, true, List.of(12345), port -> port == 12345, () -> {
            throw new AssertionError("No free port is needed when the remembered port is free");
        });

        assertEquals(OptionalInt.of(12345), chosen);
        assertEquals("12345", configuration.getProperty("port"));
        assertEquals("http://localhost:12345/", configuration.getProperty("controller.url"));
    }

    @Test
    public void aBundledStudioFallsBackToThePreferredPortIfTheRememberedPortIsTaken() {
        Configuration configuration = new Configuration();
        OptionalInt chosen = StudioPorts.apply(configuration, true, List.of(12345), port -> port == 8080, () -> 23456);

        assertEquals(OptionalInt.of(8080), chosen);
        assertEquals("8080", configuration.getProperty("port"));

        Configuration bothTaken = new Configuration();
        assertEquals(OptionalInt.of(23456), StudioPorts.apply(bothTaken, true, List.of(12345), port -> false, () -> 23456));
        assertEquals("23456", bothTaken.getProperty("port"));
    }

    @Test
    public void severalStudiosStartedInTheSameOrderGetTheirPortsBack() {
        List<Integer> rememberedPorts = List.of(8080, 12345);
        Set<Integer> takenPorts = new HashSet<>();

        // The first Studio gets the first remembered port, the second Studio the next free one
        OptionalInt first = StudioPorts.apply(new Configuration(), true, rememberedPorts, port -> !takenPorts.contains(port), () -> 23456);
        takenPorts.add(first.getAsInt());
        OptionalInt second = StudioPorts.apply(new Configuration(), true, rememberedPorts, port -> !takenPorts.contains(port), () -> 23456);

        assertEquals(OptionalInt.of(8080), first);
        assertEquals(OptionalInt.of(12345), second);
    }

    @Test
    public void inDevelopmentModeTheBackendUsesTheDevelopmentPort() {
        Configuration configuration = new Configuration();
        OptionalInt chosen = StudioPorts.apply(configuration, false, List.of(9999), port -> {
            throw new AssertionError("The preferred port is not used in development mode");
        }, () -> {
            throw new AssertionError("No free port is needed in development mode");
        });

        // The development port is not remembered
        assertEquals(OptionalInt.empty(), chosen);
        assertEquals("8083", configuration.getProperty("port"));
        assertEquals("http://localhost:8083/", configuration.getProperty("controller.url"));
        assertEquals("0", configuration.getProperty("grid.port"));
    }

    @Test
    public void theConfiguredPortsAreKept() {
        Configuration configuration = new Configuration();
        configuration.putProperty("port", "9000");
        configuration.putProperty("grid.port", "9001");
        // A configured port is not remembered
        assertEquals(OptionalInt.empty(), StudioPorts.apply(configuration, true, List.of(12345), port -> true, () -> 23456));

        assertEquals("9000", configuration.getProperty("port"));
        assertEquals("http://localhost:9000/", configuration.getProperty("controller.url"));
        assertEquals("9001", configuration.getProperty("grid.port"));

        Configuration withUrl = new Configuration();
        withUrl.putProperty("controller.url", "http://studio.example:8080/");
        StudioPorts.apply(withUrl, true, List.of(), port -> true, () -> 12345);
        assertEquals("http://studio.example:8080/", withUrl.getProperty("controller.url"));
    }

    @Test
    public void aBoundPortIsNotFree() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            assertFalse(StudioPorts.isPortFree(socket.getLocalPort()));
        }
        int port = StudioPorts.findFreePort();
        assertTrue(port > 0 && port <= 65535);
    }
}
