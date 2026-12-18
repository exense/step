/*******************************************************************************
 * Copyright (C) 2020, exense GmbH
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
package step.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.client.Client;
import jakarta.ws.rs.client.ClientBuilder;
import jakarta.ws.rs.client.Entity;
import jakarta.ws.rs.client.Invocation.Builder;
import jakarta.ws.rs.client.WebTarget;
import jakarta.ws.rs.core.*;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.glassfish.jersey.apache5.connector.Apache5ClientProperties;
import org.glassfish.jersey.apache5.connector.Apache5ConnectorProvider;
import org.glassfish.jersey.client.ClientConfig;
import org.glassfish.jersey.client.ClientProperties;
import org.glassfish.jersey.client.RequestEntityProcessing;
import org.glassfish.jersey.client.oauth2.OAuth2ClientSupport;
import org.glassfish.jersey.jackson.JacksonFeature;
import org.glassfish.jersey.media.multipart.MultiPartFeature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import step.client.credentials.ControllerCredentials;
import step.client.credentials.SyspropCredendialsBuilder;
import step.controller.multitenancy.Constants;
import step.core.auth.Credentials;
import step.core.deployment.JacksonMapperProvider;

import java.io.Closeable;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

public class AbstractRemoteClient implements Closeable {

    private static final ObjectMapper ERROR_MAPPER = new ObjectMapper();

    private static final Logger logger = LoggerFactory.getLogger(AbstractRemoteClient.class);

    private static final int CONNECT_TIMEOUT_SECONDS = 10;
    private static final int READ_TIMEOUT_SECONDS = 30;
    private static final int MAX_CONNECTIONS_TOTAL = 100;
    private static final int MAX_CONNECTIONS_PER_ROUTE = 20;

    protected Client client;

    protected AdditionalHeaders headers = new AdditionalHeaders();

    protected ControllerCredentials credentials;

    protected RemoteClientConfiguration configuration;

    /**
     * @deprecated Prefer {@link #AbstractRemoteClient(RemoteClientConfiguration)}, which also
     * carries the tenant so it (and any nested client) is scoped to the correct project.
     * This constructor is kept for backward compatibility and creates a tenant-less configuration.
     */
    @Deprecated
    public AbstractRemoteClient(ControllerCredentials credentials) {
        this(new RemoteClientConfiguration(credentials));
    }

    public AbstractRemoteClient(RemoteClientConfiguration configuration) {
        this.configuration = Objects.requireNonNull(configuration, "configuration must not be null");
        this.credentials = Objects.requireNonNull(configuration.getCredentials(), "credentials must not be null");
        createClient();
        if (credentials.getToken() != null) {
            Feature feature = OAuth2ClientSupport.feature(credentials.getToken());
            client.register(feature);
        }
        // EE only: scope all requests to the configured tenant. In OS context the tenant is null
        // and no header is sent.
        String tenant = configuration.getTenant();
        if (tenant != null && !tenant.isEmpty()) {
            headers.addProjectName(tenant);
        }
        if (credentials.getUsername() != null && !credentials.getUsername().trim().isEmpty()) {
            login();
        }
    }

    // Default = Sysprop for build (credentials and, in EE context, the tenant)
    public AbstractRemoteClient() {
        this(SyspropCredendialsBuilder.buildConfiguration());
    }

    private void createClient() {
        ClientConfig config = new ClientConfig();
        config.connectorProvider(new Apache5ConnectorProvider());
        config.property(Apache5ClientProperties.CONNECTION_MANAGER,
            PoolingHttpClientConnectionManagerBuilder.create()
                .setMaxConnTotal(MAX_CONNECTIONS_TOTAL)
                .setMaxConnPerRoute(MAX_CONNECTIONS_PER_ROUTE)
                .build());
        // Buffered processing is required for correct Content-Length header handling, especially with multipart requests
        config.property(ClientProperties.REQUEST_ENTITY_PROCESSING, RequestEntityProcessing.BUFFERED);
        client = ClientBuilder.newBuilder()
            .withConfig(config)
            .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build();
        client.register(JacksonMapperProvider.class);
        client.register(MultiPartFeature.class);
        client.register(JacksonFeature.class);
    }

    private void login() {
        Credentials c = new Credentials();
        c.setUsername(credentials.getUsername());
        c.setPassword(credentials.getPassword());
        Entity<Credentials> entity = Entity.entity(c, MediaType.APPLICATION_JSON);
        logger.info("Logging into:" + credentials.getServerUrl() + " with user " + credentials.getUsername());
        client.target(credentials.getServerUrl() + "/rest/access/login").request().post(entity).close();
    }

    public Builder requestBuilder(String path) {
        return requestBuilder(path, null);
    }

    public Builder requestBuilder(String path, Map<String, String> queryParams) {
        WebTarget target = client.target(credentials.getServerUrl() + path);
        if (queryParams != null) {
            for (String key : queryParams.keySet()) {
                target = target.queryParam(key, queryParams.get(key));
            }
        }
        Builder b = target.request();
        b.accept(MediaType.APPLICATION_JSON);
        b.accept(MediaType.TEXT_PLAIN);
        if (!headers.getAllHeaders().isEmpty()) {
            b.headers(headers.getAllHeaders());
        }
        return b;
    }

    /**
     * The error returned by the controller services. Other fields, e.g. {@code errorDetails}, are ignored.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ControllerServiceExceptionContent {
        public String errorName;
        public String errorMessage;
    }

    public static class ControllerServiceException extends RuntimeException {
        public String errorName;
        public String errorMessage;

        public ControllerServiceException(ControllerServiceExceptionContent content) {
            super(content.errorMessage);
            this.errorName = content.errorName;
            this.errorMessage = content.errorMessage;
        }
    }

    public <T> T executeRequest(Supplier<T> provider) throws ControllerClientException, ControllerServiceException {
        try {
            T r = provider.get();
            // Todo: not sure if this path still makes sense. It seems that a WebApplicationException is always thrown in case of error
            if (r instanceof Response) {
                Response response = (Response) r;
                if (!(response.getStatus() == 204 || response.getStatus() == 200)) {
                    String error = response.readEntity(String.class);
                    throw new ControllerClientException("Error while calling controller " +
                        credentials.getServerUrl() + ". The server returned following error: " + error);
                } else {
                    return r;
                }
            } else {
                return r;
            }
        } catch (WebApplicationException e) {
            String body = readBody(e.getResponse());
            ControllerServiceExceptionContent content = parseControllerServiceException(body);
            if (content != null) {
                throw new ControllerServiceException(content);
            }
            // For a 401, the body is empty: the error message is the one of the exception
            String errorMessage = (body == null || body.isEmpty()) ? e.getMessage() : body;
            throw new ControllerClientException("Error while calling controller " +
                credentials.getServerUrl() + ". The server returned following error: " + errorMessage, e);
        }
    }

    private static String readBody(Response response) {
        try {
            return response.readEntity(String.class);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * @param body the body of an error response, possibly {@code null}
     * @return the error of a controller service, {@code null} if the body is not one
     */
    static ControllerServiceExceptionContent parseControllerServiceException(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            ControllerServiceExceptionContent content = ERROR_MAPPER.readValue(body, ControllerServiceExceptionContent.class);
            return (content != null && content.errorMessage != null) ? content : null;
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    public RemoteClientConfiguration getConfiguration() {
        return configuration;
    }

    public AdditionalHeaders getHeaders() {
        return headers;
    }

    public void setHeaders(AdditionalHeaders headers) {
        this.headers = headers;
    }

    @Override
    public void close() throws IOException {
        if (client != null) {
            client.close();
        }
    }

    protected UnsupportedOperationException notImplemented() {
        return new UnsupportedOperationException("This method is currently not implemented");
    }

    public static class AdditionalHeaders {
        private MultivaluedMap<String, Object> map = new MultivaluedHashMap<>();

        public AdditionalHeaders addProjectName(String projectName) {
            return addCustomHeader(Constants.TENANT_HEADER, projectName);
        }

        public AdditionalHeaders addCustomHeader(String name, Object value) {
            map.add(name, value);
            return this;
        }

        public List<Object> getHeaders(String key) {
            return map.get(key);
        }

        public boolean removeHeader(String key) {
            return map.remove(key) != null;
        }

        public MultivaluedMap<String, Object> getAllHeaders() {
            return map;
        }
    }
}
