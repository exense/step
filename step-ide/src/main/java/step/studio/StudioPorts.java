package step.studio;

import ch.exense.commons.app.Configuration;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.util.Objects;
import java.util.function.IntSupplier;

/**
 * Chooses the ports of the Studio backend, so that it can run next to a central Step instance and next to other
 * Studios. The ports configured in studio.properties are kept.
 */
public final class StudioPorts {

    /**
     * The port of the Studio backend when its UI is not bundled. The proxies of the frontend development server of
     * the Studio target it. A central Step instance uses 8080.
     */
    public static final int DEVELOPMENT_BACKEND_PORT = 8083;

    /**
     * The port of the frontend development server of the Studio. A central Step instance uses 4201.
     */
    public static final int DEVELOPMENT_FRONTEND_PORT = 4202;

    static final String PORT = "port";
    static final String CONTROLLER_URL = "controller.url";
    static final String GRID_PORT = "grid.port";

    private StudioPorts() {
    }

    /**
     * Sets the ports the configuration does not set.
     * <ul>
     *     <li>Backend: a free port if the UI is bundled, {@link #DEVELOPMENT_BACKEND_PORT} otherwise. It is chosen
     *     before the start, because the plugins read {@code controller.url} while they start, before the port is
     *     bound.</li>
     *     <li>{@code controller.url}: the local URL of the backend port.</li>
     *     <li>Grid: a port chosen by the system. The local agents read the port the grid actually listens on.</li>
     * </ul>
     *
     * @param uiBundled whether the UI is served by the backend, see {@link LocalStudioModel#isStudioUiBundled()}
     * @param freePort  gives a free port
     */
    public static void apply(Configuration configuration, boolean uiBundled, IntSupplier freePort) {
        Objects.requireNonNull(configuration, "configuration must not be null");
        Objects.requireNonNull(freePort, "freePort must not be null");
        if (configuration.getProperty(PORT) == null) {
            int port = uiBundled ? freePort.getAsInt() : DEVELOPMENT_BACKEND_PORT;
            configuration.putProperty(PORT, Integer.toString(port));
        }
        if (configuration.getProperty(CONTROLLER_URL) == null) {
            configuration.putProperty(CONTROLLER_URL, "http://localhost:" + configuration.getPropertyAsInteger(PORT) + "/");
        }
        if (configuration.getProperty(GRID_PORT) == null) {
            configuration.putProperty(GRID_PORT, "0");
        }
    }

    /**
     * @return a port that is free at the time of the call. Another process may take it before the backend binds it:
     * the start then fails with "address already in use".
     */
    public static int findFreePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException("Unable to find a free port for the Studio backend", e);
        }
    }
}
