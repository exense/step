package step.studio;

import ch.exense.commons.app.Configuration;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.function.IntPredicate;
import java.util.function.IntSupplier;

/**
 * Chooses the ports of the Studio backend, so that it can run next to a central Step instance and next to other
 * Studios. The ports configured in studio.properties are kept.
 */
public final class StudioPorts {

    /**
     * The port tried after the remembered ones when the UI is bundled. A stable port keeps the origin of the UI, and
     * with it the storage of the browser.
     */
    public static final int PREFERRED_BACKEND_PORT = 8080;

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
     *     <li>Backend: if the UI is bundled, the first free port among the remembered ones and
     *     {@link #PREFERRED_BACKEND_PORT}, otherwise a free port. The remembered ports are tried in the order they
     *     were first used, so that each of several Studios started in the same order gets the same port back, and
     *     with it its storage in the browser. In development mode,
     *     {@link #DEVELOPMENT_BACKEND_PORT}. It is chosen before the start, because the plugins read
     *     {@code controller.url} while they start, before the port is bound.</li>
     *     <li>{@code controller.url}: the local URL of the backend port.</li>
     *     <li>Grid: a port chosen by the system. The local agents read the port the grid actually listens on.</li>
     * </ul>
     *
     * @param uiBundled      whether the UI is served by the backend, see {@link LocalStudioModel#isStudioUiBundled()}
     * @param rememberedPorts the ports chosen at the previous starts, in the order they were first used, see
     *                        {@link StudioUserState#getPorts()}
     * @param isPortFree     tells whether a port is free
     * @param freePort       gives a free port
     * @return the port chosen for a bundled UI, to remember it. Empty if the port is configured or in development mode
     */
    public static OptionalInt apply(Configuration configuration, boolean uiBundled, List<Integer> rememberedPorts,
                                    IntPredicate isPortFree, IntSupplier freePort) {
        Objects.requireNonNull(configuration, "configuration must not be null");
        Objects.requireNonNull(rememberedPorts, "rememberedPorts must not be null");
        Objects.requireNonNull(isPortFree, "isPortFree must not be null");
        Objects.requireNonNull(freePort, "freePort must not be null");
        OptionalInt chosenPort = OptionalInt.empty();
        if (configuration.getProperty(PORT) == null) {
            int port;
            if (!uiBundled) {
                port = DEVELOPMENT_BACKEND_PORT;
            } else {
                List<Integer> candidates = new ArrayList<>(rememberedPorts);
                if (!candidates.contains(PREFERRED_BACKEND_PORT)) {
                    candidates.add(PREFERRED_BACKEND_PORT);
                }
                port = candidates.stream().filter(isPortFree::test).findFirst().orElseGet(freePort::getAsInt);
                chosenPort = OptionalInt.of(port);
            }
            configuration.putProperty(PORT, Integer.toString(port));
        }
        if (configuration.getProperty(CONTROLLER_URL) == null) {
            configuration.putProperty(CONTROLLER_URL, "http://localhost:" + configuration.getPropertyAsInteger(PORT) + "/");
        }
        if (configuration.getProperty(GRID_PORT) == null) {
            configuration.putProperty(GRID_PORT, "0");
        }
        return chosenPort;
    }

    /**
     * @return whether the port is free at the time of the call
     */
    public static boolean isPortFree(int port) {
        try (ServerSocket socket = new ServerSocket(port)) {
            return true;
        } catch (IOException e) {
            return false;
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
