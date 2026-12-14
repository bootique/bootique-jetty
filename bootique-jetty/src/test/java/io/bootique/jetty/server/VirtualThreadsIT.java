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

package io.bootique.jetty.server;

import io.bootique.BQRuntime;
import io.bootique.jetty.JettyModule;
import io.bootique.junit.BQTest;
import io.bootique.junit.BQTestFactory;
import io.bootique.junit.BQTestTool;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.ws.rs.client.ClientBuilder;
import jakarta.ws.rs.client.WebTarget;
import jakarta.ws.rs.core.Response;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.handler.QoSHandler;
import org.eclipse.jetty.util.thread.QueuedThreadPool;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@BQTest
public class VirtualThreadsIT {

    @BQTestTool
    final BQTestFactory testFactory = new BQTestFactory();

    private final WebTarget target = ClientBuilder.newClient().target("http://localhost:8080/");

    @Test
    public void virtualByDefault() {
        BQRuntime runtime = testFactory.app("-s")
                .autoLoadModules()
                .module(b -> JettyModule.extend(b).addServlet(ThreadServlet.class))
                .createRuntime();
        runtime.run();

        Response r = target.path("thread").request().get();
        assertEquals(200, r.getStatus());
        assertTrue(r.readEntity(String.class).matches("virtual bootique-http-\\d+"));

        Server server = runtime.getInstance(Server.class);
        QueuedThreadPool pool = (QueuedThreadPool) server.getThreadPool();
        assertNotNull(pool.getVirtualThreadsExecutor());
        assertEquals("bootique-http-platform", pool.getName());
        assertEquals(200, pool.getMaxThreads());
        assertEquals(4, pool.getMinThreads());

        QoSHandler qos = assertInstanceOf(QoSHandler.class, server.getHandler());
        assertEquals(200, qos.getMaxRequestCount());
        assertEquals(1024, qos.getMaxSuspendedRequestCount());
    }

    @Test
    @Deprecated(forRemoval = true)
    public void platform() {
        BQRuntime runtime = testFactory.app("-s", "-c", "classpath:io/bootique/jetty/server/VirtualThreadsIT_platform.yml")
                .autoLoadModules()
                .module(b -> JettyModule.extend(b).addServlet(ThreadServlet.class))
                .createRuntime();
        runtime.run();

        Response r = target.path("thread").request().get();
        assertEquals(200, r.getStatus());
        assertTrue(r.readEntity(String.class).matches("platform bootique-http-\\d+"));

        Server server = runtime.getInstance(Server.class);
        QueuedThreadPool pool = (QueuedThreadPool) server.getThreadPool();
        assertNull(pool.getVirtualThreadsExecutor());
        assertEquals("bootique-http", pool.getName());
        assertEquals(30, pool.getMaxThreads());
        assertEquals(3, pool.getMinThreads());
        assertFalse(server.getHandler() instanceof QoSHandler);
    }

    @Test
    public void maxThreadsAsMaxRequestCount() {
        BQRuntime runtime = testFactory.app("-s", "-c", "classpath:io/bootique/jetty/server/VirtualThreadsIT_maxThreads.yml")
                .autoLoadModules()
                .createRuntime();
        runtime.run();

        Server server = runtime.getInstance(Server.class);

        // "maxThreads" does not affect the platform pool in the virtual threads mode
        assertEquals(200, ((QueuedThreadPool) server.getThreadPool()).getMaxThreads());
        assertEquals(30, assertInstanceOf(QoSHandler.class, server.getHandler()).getMaxRequestCount());
    }

    @Test
    public void maxRequestCountOverridesMaxThreads() {
        BQRuntime runtime = testFactory.app("-s", "-c", "classpath:io/bootique/jetty/server/VirtualThreadsIT_maxRequestCount.yml")
                .autoLoadModules()
                .createRuntime();
        runtime.run();

        Server server = runtime.getInstance(Server.class);
        assertEquals(7, assertInstanceOf(QoSHandler.class, server.getHandler()).getMaxRequestCount());
    }

    @Test
    public void suspendAndReject() throws Exception {

        BlockingServlet.reset();

        BQRuntime runtime = testFactory.app("-s", "-c", "classpath:io/bootique/jetty/server/VirtualThreadsIT_limits.yml")
                .autoLoadModules()
                .module(b -> JettyModule.extend(b).addServlet(BlockingServlet.class))
                .createRuntime();
        runtime.run();

        QoSHandler qos = (QoSHandler) runtime.getInstance(Server.class).getHandler();
        ExecutorService clients = Executors.newCachedThreadPool();

        try {
            // 1. occupies the only request slot
            Future<Response> r1 = clients.submit(() -> target.path("block").request().get());
            assertTrue(BlockingServlet.entered.await(5, TimeUnit.SECONDS), "First request didn't arrive");

            // 2. takes the only place in the queue
            Future<Response> r2 = clients.submit(() -> target.path("block").request().get());
            long deadline = System.currentTimeMillis() + 5000;
            while (qos.getSuspendedRequestCount() < 1) {
                assertTrue(System.currentTimeMillis() < deadline, "Second request wasn't suspended");
                Thread.onSpinWait();
            }

            // 3. is rejected right away, as both the slot and the queue are full
            Response r3 = target.path("block").request().get();
            assertEquals(503, r3.getStatus());

            BlockingServlet.release.countDown();
            assertEquals(200, r1.get(5, TimeUnit.SECONDS).getStatus());
            assertEquals(200, r2.get(5, TimeUnit.SECONDS).getStatus());
        } finally {
            BlockingServlet.release.countDown();
            clients.shutdownNow();
        }
    }

    @WebServlet(urlPatterns = "/thread")
    static class ThreadServlet extends HttpServlet {

        @Override
        protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
            resp.setContentType("text/plain");
            Thread t = Thread.currentThread();
            resp.getWriter().print((t.isVirtual() ? "virtual " : "platform ") + t.getName());
        }
    }

    @WebServlet(urlPatterns = "/block")
    static class BlockingServlet extends HttpServlet {

        static CountDownLatch entered;
        static CountDownLatch release;

        static void reset() {
            entered = new CountDownLatch(1);
            release = new CountDownLatch(1);
        }

        @Override
        protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
            entered.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }

            resp.setContentType("text/plain");
            resp.getWriter().print("done");
        }
    }
}
