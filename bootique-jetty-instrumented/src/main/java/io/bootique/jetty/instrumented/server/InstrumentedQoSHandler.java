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

import com.codahale.metrics.Gauge;
import com.codahale.metrics.MetricRegistry;
import org.eclipse.jetty.server.Handler;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.server.handler.QoSHandler;
import org.eclipse.jetty.util.Callback;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * A QoSHandler that reports request concurrency metrics in the virtual threads mode. Uses the same metric names as
 * {@link InstrumentedQueuedThreadPool} in the platform threads mode, as in the virtual threads mode the request
 * concurrency is limited by this handler instead of the thread pool.
 *
 * @since 4.0
 */
public class InstrumentedQoSHandler extends QoSHandler {

    private final MetricRegistry metricRegistry;
    private final ActiveRequestCounter counter;

    public InstrumentedQoSHandler(Handler handler, MetricRegistry metricRegistry) {
        this(new ActiveRequestCounter(handler), metricRegistry);
    }

    private InstrumentedQoSHandler(ActiveRequestCounter counter, MetricRegistry metricRegistry) {

        // the counter is placed directly inside QoSHandler, so it only sees the requests that got a permit,
        // and not the suspended ones
        super(counter);
        this.counter = counter;
        this.metricRegistry = metricRegistry;
    }

    /**
     * @return the number of requests currently being processed (i.e., that are not suspended).
     */
    public int getActiveRequestCount() {
        return counter.active.get();
    }

    /**
     * @return a ratio of the requests being processed to the max number of concurrent requests.
     */
    public double getUtilizationRate() {
        int max = getMaxRequestCount();
        return max > 0 ? (double) getActiveRequestCount() / max : 0.;
    }

    @Override
    protected void doStart() throws Exception {
        super.doStart();

        metricRegistry.register(InstrumentedQueuedThreadPool.sizeMetric(), (Gauge<Integer>) this::getActiveRequestCount);
        metricRegistry.register(InstrumentedQueuedThreadPool.queuedRequestsMetric(), (Gauge<Integer>) this::getSuspendedRequestCount);
        metricRegistry.register(InstrumentedQueuedThreadPool.utilizationMetric(), (Gauge<Double>) this::getUtilizationRate);
    }

    static class ActiveRequestCounter extends Handler.Wrapper {

        final AtomicInteger active;

        ActiveRequestCounter(Handler handler) {
            super(handler);
            this.active = new AtomicInteger();
        }

        @Override
        public boolean handle(Request request, Response response, Callback callback) throws Exception {
            active.incrementAndGet();

            // completion listener is invoked regardless of whether the request was handled, failed or threw
            Request.addCompletionListener(request, x -> active.decrementAndGet());
            return super.handle(request, response, callback);
        }
    }
}
