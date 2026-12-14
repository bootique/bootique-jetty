/**
 * Licensed to ObjectStyle LLC under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ObjectStyle LLC licenses
 * this file to you under the Apache License, Version 2.0 (the
 * “License”); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 * <p>
 * http://www.apache.org/licenses/LICENSE-2.0
 * <p>
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * “AS IS” BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

package io.bootique.jetty.instrumented.server;

import com.codahale.metrics.MetricRegistry;
import io.bootique.annotation.BQConfig;
import io.bootique.annotation.BQConfigProperty;
import io.bootique.jetty.MappedFilter;
import io.bootique.jetty.MappedListener;
import io.bootique.jetty.MappedServlet;
import io.bootique.jetty.instrumented.healthcheck.JettyHealthChecks;
import io.bootique.jetty.instrumented.healthcheck.JettyHealthChecksFactory;
import io.bootique.jetty.request.RequestMDCItem;
import io.bootique.jetty.server.ServerFactory;
import io.bootique.jetty.server.ServletContextHandlerExtender;
import io.bootique.shutdown.ShutdownManager;
import jakarta.inject.Inject;
import jakarta.servlet.Filter;
import jakarta.servlet.Servlet;
import org.eclipse.jetty.server.Handler;
import org.eclipse.jetty.server.handler.QoSHandler;
import org.eclipse.jetty.util.thread.QueuedThreadPool;

import java.util.EventListener;
import java.util.Map;
import java.util.Set;

@BQConfig
public class InstrumentedServerFactory extends ServerFactory {

    private final MetricRegistry metricRegistry;

    private JettyHealthChecksFactory health;

    @Inject
    public InstrumentedServerFactory(
            Set<Servlet> diServlets,
            Set<MappedServlet> mappedServlets,
            Set<Filter> diFilters,
            Set<MappedFilter> mappedFilters,
            Set<EventListener> listeners,
            Set<MappedListener> mappedListeners,
            Set<ServletContextHandlerExtender> contextHandlerExtenders,
            Map<String, RequestMDCItem> mdcItems,
            ShutdownManager shutdownManager,
            MetricRegistry metricRegistry) {

        super(
                diServlets,
                mappedServlets,
                diFilters,
                mappedFilters,
                listeners,
                mappedListeners,
                contextHandlerExtenders,
                mdcItems,
                shutdownManager);

        this.metricRegistry = metricRegistry;
    }

    @BQConfigProperty("Configures Jetty healthcheck thresholds")
    public void setHealth(JettyHealthChecksFactory health) {
        this.health = health;
    }

    // in the virtual threads mode, the metrics are reported by the QoSHandler, as the thread pool no longer processes
    // requests. So only the platform threads pool is instrumented
    @Override
    protected QueuedThreadPool createPlatformThreadPool() {
        QueuedThreadPool threadPool = new InstrumentedQueuedThreadPool(
                maxThreads,
                minThreads,
                idleThreadTimeout,
                metricRegistry);

        threadPool.setName(THREAD_POOL_NAME);
        return threadPool;
    }

    @Override
    protected QoSHandler createQoSHandler(Handler handler) {
        QoSHandler qosHandler = new InstrumentedQoSHandler(handler, metricRegistry);
        qosHandler.setMaxRequestCount(resolveMaxRequestCount());
        qosHandler.setMaxSuspendedRequestCount(maxSuspendedRequestCount);
        return qosHandler;
    }

    public JettyHealthChecks createHealthChecks(MetricRegistry metricRegistry) {
        return getHealth().createHealthCheckGroup(metricRegistry);
    }

    JettyHealthChecksFactory getHealth() {
        return health != null ? health : new JettyHealthChecksFactory();
    }
}
