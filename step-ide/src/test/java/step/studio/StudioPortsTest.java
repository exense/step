package step.studio;

import ch.exense.commons.app.Configuration;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class StudioPortsTest {

    @Test
    public void aBundledStudioUsesAFreePort() {
        Configuration configuration = new Configuration();
        StudioPorts.apply(configuration, true, () -> 12345);

        assertEquals("12345", configuration.getProperty("port"));
        assertEquals("http://localhost:12345/", configuration.getProperty("controller.url"));
        assertEquals("0", configuration.getProperty("grid.port"));
    }

    @Test
    public void inDevelopmentModeTheBackendUsesTheDevelopmentPort() {
        Configuration configuration = new Configuration();
        StudioPorts.apply(configuration, false, () -> {
            throw new AssertionError("No free port is needed in development mode");
        });

        assertEquals("8083", configuration.getProperty("port"));
        assertEquals("http://localhost:8083/", configuration.getProperty("controller.url"));
        assertEquals("0", configuration.getProperty("grid.port"));
    }

    @Test
    public void theConfiguredPortsAreKept() {
        Configuration configuration = new Configuration();
        configuration.putProperty("port", "9000");
        configuration.putProperty("grid.port", "9001");
        StudioPorts.apply(configuration, true, () -> 12345);

        assertEquals("9000", configuration.getProperty("port"));
        assertEquals("http://localhost:9000/", configuration.getProperty("controller.url"));
        assertEquals("9001", configuration.getProperty("grid.port"));

        Configuration withUrl = new Configuration();
        withUrl.putProperty("controller.url", "http://studio.example:8080/");
        StudioPorts.apply(withUrl, true, () -> 12345);
        assertEquals("http://studio.example:8080/", withUrl.getProperty("controller.url"));
    }

    @Test
    public void theFreePortIsAValidPort() {
        int port = StudioPorts.findFreePort();
        assertTrue(port > 0 && port <= 65535);
    }
}
