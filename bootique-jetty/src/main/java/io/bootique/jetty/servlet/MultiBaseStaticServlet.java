/*
 * Licensed to ObjectStyle LLC under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ObjectStyle LLC licenses
 * this file to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package io.bootique.jetty.servlet;

import io.bootique.resource.FolderResourceFactory;
import jakarta.servlet.ServletConfig;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * @since 2.0
 */
public class MultiBaseStaticServlet extends HttpServlet {

    private static final Logger LOGGER = LoggerFactory.getLogger(MultiBaseStaticServlet.class);

    static final String PATH_INFO_ONLY_PARAMETER = "pathInfoOnly";

    /**
     * The current Jetty name of the static folder parameter.
     */
    static final String BASE_RESOURCE_PARAMETER = "baseResource";

    /**
     * A deprecated Jetty name of the static folder parameter, still supported by Bootique as an alias of
     * {@link #BASE_RESOURCE_PARAMETER}.
     */
    // TDOO: remove once Jetty removes it
    static final String RESOURCE_BASE_PARAMETER = "resourceBase";

    private final FolderResourceFactory baseResource;
    // capturing this as a String instead of boolean to allow Jetty apply its own string to boolean parsing
    private final String pathInfoOnly;

    private DoGetProcessor doGetProcessor;
    private List<StaticServlet> delegates;

    /**
     * @since 3.0
     */
    public MultiBaseStaticServlet(FolderResourceFactory baseResource, String pathInfoOnly) {
        this.baseResource = baseResource;
        this.pathInfoOnly = pathInfoOnly;
    }

    // overriding methods overridden in the Jetty DefaultServlet to proxy them properly

    @Override
    public void init(ServletConfig config) throws ServletException {
        super.init(config);

        this.delegates = createDelegates(config);
        this.doGetProcessor = delegates.size() == 1
                ? new DoGetOne(delegates.get(0))
                : new DoGetMany(delegates.toArray(new StaticServlet[0]));
    }

    @Override
    public void destroy() {
        for (HttpServlet ds : delegates) {
            ds.destroy();
        }
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        doGetProcessor.doGet(req, resp);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        doGet(req, resp);
    }

    @Override
    protected void doOptions(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        resp.setHeader("Allow", "GET,HEAD,POST,OPTIONS");
    }

    @Override
    protected void doTrace(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        resp.sendError(HttpServletResponse.SC_METHOD_NOT_ALLOWED);
    }

    /**
     * Creates and initializes delegate servlets, one per resolved base URL.
     */
    protected List<StaticServlet> createDelegates(ServletConfig config) throws ServletException {

        String pathInfoOnly = resolvePathInfoOnly();
        Collection<URL> baseResources = resolveBaseResources();

        // "classpath:" URLs can point to multiple locations. Map them to multiple delegated servlets
        List<StaticServlet> delegates = new ArrayList<>(baseResources.size());
        for (URL baseUrl : baseResources) {
            delegates.add(createDelegate(config, baseUrl.toExternalForm(), pathInfoOnly));
        }

        if (delegates.isEmpty()) {
            return Collections.singletonList(createDelegate(config, null, pathInfoOnly));
        } else if (delegates.size() > 1) {
            LOGGER.info("Found multiple base URLs for resource base '{}': {}", baseResource, baseResources);
        }

        return delegates;
    }

    protected StaticServlet createDelegate(ServletConfig config, String baseResource, String pathInfoOnly) throws ServletException {

        // copy the parent servlet parameters, replacing the user-provided resource base (under either name) with the
        // one resolved by us, and passing it to Jetty under the non-deprecated "baseResource" name only
        Map<String, String> params = new HashMap<>();
        Enumeration<String> names = config.getInitParameterNames();
        while (names.hasMoreElements()) {
            String name = names.nextElement();
            params.put(name, config.getInitParameter(name));
        }

        params.remove(RESOURCE_BASE_PARAMETER);
        params.remove(BASE_RESOURCE_PARAMETER);
        params.remove(PATH_INFO_ONLY_PARAMETER);

        if (baseResource != null) {
            params.put(BASE_RESOURCE_PARAMETER, baseResource);
        }

        if (pathInfoOnly != null) {
            params.put(PATH_INFO_ONLY_PARAMETER, pathInfoOnly);
        }

        StaticServlet delegate = new StaticServlet();
        delegate.init(new StaticServletConfig(config.getServletName(), config.getServletContext(), params));
        return delegate;
    }

    protected Collection<URL> resolveBaseResources() {
        FolderResourceFactory baseResource = resolveBaseResource();
        try {
            return baseResource != null ? baseResource.getUrls() : Collections.emptyList();
        } catch (IllegalArgumentException e) {

            // log, but allow to start
            // TODO: why are we so lenient here, should we throw?

            LOGGER.warn("Static servlet resource base folder '{}' does not exist", baseResource.getResourceId());
            return Collections.emptyList();
        }
    }

    protected FolderResourceFactory resolveBaseResource() {
        // this.baseResource is allowed to be null; also it can be overridden by the servlet parameter, either the
        // current Jetty "baseResource" or the deprecated "resourceBase"
        String paramBaseResource = getInitParameter(BASE_RESOURCE_PARAMETER);
        String deprecatedParamBaseResource = getInitParameter(RESOURCE_BASE_PARAMETER);

        if (deprecatedParamBaseResource != null) {
            if (paramBaseResource == null) {
                LOGGER.warn("Servlet '{}': deprecated '{}' parameter is used. Use '{}' instead",
                        getServletName(), RESOURCE_BASE_PARAMETER, BASE_RESOURCE_PARAMETER);
                paramBaseResource = deprecatedParamBaseResource;
            } else {
                LOGGER.warn("Servlet '{}': deprecated '{}' parameter is ignored, as '{}' is also set",
                        getServletName(), RESOURCE_BASE_PARAMETER, BASE_RESOURCE_PARAMETER);
            }
        }

        return paramBaseResource != null ? new FolderResourceFactory(paramBaseResource) : this.baseResource;
    }

    protected String resolvePathInfoOnly() {
        String paramValue = getInitParameter(PATH_INFO_ONLY_PARAMETER);
        return paramValue != null ? paramValue : this.pathInfoOnly;
    }

    /**
     * A ServletConfig for a delegate StaticServlet.
     */
    static class StaticServletConfig implements ServletConfig {

        private final String servletName;
        private final ServletContext servletContext;
        private final Map<String, String> params;

        StaticServletConfig(String servletName, ServletContext servletContext, Map<String, String> params) {
            this.servletName = servletName;
            this.servletContext = servletContext;
            this.params = params;
        }

        @Override
        public String getServletName() {
            return servletName;
        }

        @Override
        public ServletContext getServletContext() {
            return servletContext;
        }

        @Override
        public String getInitParameter(String name) {
            return params.get(name);
        }

        @Override
        public Enumeration<String> getInitParameterNames() {
            return Collections.enumeration(params.keySet());
        }
    }

    @FunctionalInterface
    interface DoGetProcessor {
        void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException;
    }

    static class DoGetOne implements DoGetProcessor {

        private final StaticServlet delegate;

        DoGetOne(StaticServlet delegate) {
            this.delegate = delegate;
        }

        @Override
        public void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
            delegate.doGet(req, resp);
        }
    }

    static class DoGetMany implements DoGetProcessor {

        private final StaticServlet[] delegates;

        public DoGetMany(StaticServlet[] delegates) {
            this.delegates = delegates;
        }

        @Override
        public void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {

            for (int i = 0; i < delegates.length; i++) {

                if (i > 0) {
                    resp.reset();
                }

                delegates[i].doGet(req, resp);

                // first successfully found resource wins ...
                if (resp.getStatus() != HttpServletResponse.SC_NOT_FOUND) {
                    return;
                }
            }

        }
    }
}
