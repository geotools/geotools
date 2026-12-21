/*
 *    GeoTools - The Open Source Java GIS Toolkit
 *    http://geotools.org
 *
 *    (C) 2018, Open Source Geospatial Foundation (OSGeo)
 *
 *    This library is free software; you can redistribute it and/or
 *    modify it under the terms of the GNU Lesser General Public
 *    License as published by the Free Software Foundation;
 *    version 2.1 of the License.
 *
 *    This library is distributed in the hope that it will be useful,
 *    but WITHOUT ANY WARRANTY; without even the implied warranty of
 *    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 *    Lesser General Public License for more details.
 */
package org.geotools.http;

import java.io.InputStream;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.logging.Logger;
import org.apache.commons.io.IOUtils;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpStatus;
import org.eclipse.jetty.server.Connector;
import org.eclipse.jetty.server.Handler;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.util.Callback;
import org.eclipse.jetty.util.thread.QueuedThreadPool;
import org.geotools.util.URLs;
import org.geotools.util.logging.Logging;

/** Static HTTP server that return pre-configure static resources. */
final class HttpStaticServer {

    private static final Logger LOGGER = Logging.getLogger(HttpStaticServer.class);

    private static final String LOOPBACK = InetAddress.getLoopbackAddress().getHostAddress();

    private final Map<String, String> resources = new HashMap<>();

    private final ServerConnector connector;
    private final Server server;

    HttpStaticServer() {
        server = new Server(new QueuedThreadPool(7));
        connector = new ServerConnector(server);
        // loopback only: URLs built from the host name or a public address may not route back to this machine
        connector.setHost(LOOPBACK);
        connector.setPort(0);
        server.setConnectors(new Connector[] {connector});
        server.setHandler(new Handler.Abstract() {
            @Override
            public boolean handle(Request request, Response response, Callback callback) throws Exception {
                try {
                    String path = request.getHttpURI().getPath();
                    for (Map.Entry<String, String> resource : resources.entrySet()) {
                        String expected = "/" + resource.getKey();
                        if (path != null && path.equalsIgnoreCase(expected)) {
                            // Found the resource: set headers and status on the Response
                            response.getHeaders().put(HttpHeader.CONTENT_TYPE, "text/xml");
                            response.setStatus(HttpStatus.OK_200);

                            // Write the resource body to the response OutputStream
                            byte[] bytes = resource.getValue().getBytes(StandardCharsets.UTF_8);
                            ByteBuffer buffer = ByteBuffer.wrap(bytes);
                            response.write(true, buffer, callback);
                            return true;
                        }
                    }

                    // Not found: you can return false to let a downstream DefaultHandler send 404,
                    // or set it yourself and return true. This mirrors your Jetty 9 behavior:
                    response.setStatus(404);
                    callback.succeeded();
                    return true;
                } catch (Exception e) {
                    // Signal failure via the callback in Jetty 10
                    callback.failed(e);
                    return true; // we took ownership of the request
                }
            }
        });
    }

    /**
     * Adds a static resource that should be published by the static HTTP server. The resource will be read from the
     * classpath and it will be available at: http://{host}:{port}/{resourceName} Placeholders {host} and {port} will be
     * replace with this server values.
     */
    void putResource(String resourceName, String resourcePath) {
        try (InputStream input = this.getClass().getResourceAsStream(resourcePath)) {
            if (input == null) {
                // we could not find the resource int he classpath
                throw new RuntimeException(
                        "Resource '%s' with path '%s' not found.".formatted(resourceName, resourcePath));
            }
            // read the resource from the classpath
            String resource = IOUtils.toString(input, StandardCharsets.UTF_8);
            // substitute host and port place holders
            String relativePath = URLs.urlToFile(
                            URLs.getParentUrl(this.getClass().getResource(resourcePath)))
                    .getPath();
            resource = resource.replace("{relative}", relativePath);
            resource = resource.replace("{host}", LOOPBACK);
            resource = resource.replace("{port}", String.valueOf(getPort()));
            // register the resource
            resources.put(resourceName, resource);
            LOGGER.info("Resource %s added.".formatted(buildUrl(resourceName)));
        } catch (Exception exception) {
            throw new RuntimeException(
                    "Error registering resource '%s' with path '%s'.".formatted(resourceName, resourcePath), exception);
        }
    }

    /** Starts the static HTTP server. */
    void start() {
        try {
            server.start();
            LOGGER.info("HTTP static server started '%s:%d'.".formatted(LOOPBACK, getPort()));
        } catch (Exception exception) {
            throw new RuntimeException("Error starting the HTTP server.", exception);
        }
    }

    /** Stops the static HTTP server. */
    void stop() {
        try {
            server.stop();
            LOGGER.info("HTTP static server stopped.");
        } catch (Exception exception) {
            throw new RuntimeException("Error stopping the HTTP server.", exception);
        }
    }

    /**
     * Gets the port on which the static HTTP static server is listen on. This method will throw an exception if invoked
     * before the server was start or after the server has been stopped.
     */
    int getPort() {
        int port = connector.getLocalPort();
        if (port < 0) {
            // no port was allocated yet, -1 server not started or -2 server stopped
            throw new RuntimeException("Server not started or stopped.");
        }
        return port;
    }

    /**
     * Helper method that build the URL that can be used to request from this HTTP static server the static resource
     * associated with the provided resource name.
     */
    String buildUrl(String resourceName) {
        return "http://%s:%d/%s".formatted(LOOPBACK, getPort(), resourceName);
    }

    /** Helper method to let the HTTP static server run in the background, this useful for debugging. */
    void join() {
        try {
            server.join();
        } catch (InterruptedException exception) {
            // we are done, closing time
            LOGGER.info("HTTP static server stop.");
            Thread.currentThread().interrupt();
        }
    }
}
