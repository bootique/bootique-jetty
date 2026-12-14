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

package io.bootique.jetty.instrumented.healthcheck;

import io.bootique.BQRuntime;
import io.bootique.jetty.instrumented.unit.AssertExtras;
import io.bootique.jetty.instrumented.unit.ThreadPoolTester;
import io.bootique.junit.BQTest;
import io.bootique.junit.BQTestFactory;
import io.bootique.junit.BQTestTool;
import io.bootique.metrics.health.HealthCheckOutcome;
import io.bootique.metrics.health.HealthCheckRegistry;
import io.bootique.metrics.health.HealthCheckStatus;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

@BQTest
public class ThreadPoolChecksIT {

    @BQTestTool
    final BQTestFactory testFactory = new BQTestFactory().autoLoadModules();

    @Test
    @Deprecated(forRemoval = true)
    public void platform_utilization_2() throws InterruptedException {

        new ThreadPoolTester(testFactory)
                .sendRequests(2)
                .unblockAfterInProgressRequests(2)
                .afterStartup(r -> testUtilizationCheck(r, HealthCheckStatus.OK))
                .afterRequestsFrozen(r -> testUtilizationCheck(r, HealthCheckStatus.WARNING))
                .run("classpath:platform-health8.yml");
    }

    @Test
    @Deprecated(forRemoval = true)
    public void platform_utilization_3() throws InterruptedException {

        new ThreadPoolTester(testFactory)
                .sendRequests(3)
                .unblockAfterInProgressRequests(3)
                .afterStartup(r -> testUtilizationCheck(r, HealthCheckStatus.OK))
                .afterRequestsFrozen(r -> testUtilizationCheck(r, HealthCheckStatus.CRITICAL))
                .run("classpath:platform-health8.yml");
    }

    @Test
    public void utilization_2() throws InterruptedException {

        new ThreadPoolTester(testFactory)
                .sendRequests(2)
                .unblockAfterInProgressRequests(2)
                .afterStartup(r -> testUtilizationCheck(r, HealthCheckStatus.OK))
                .afterRequestsFrozen(r -> testUtilizationCheck(r, HealthCheckStatus.WARNING))
                .run("classpath:health4.yml");
    }

    @Test
    public void utilization_3() throws InterruptedException {

        new ThreadPoolTester(testFactory)
                .sendRequests(3)
                .unblockAfterInProgressRequests(3)
                .afterStartup(r -> testUtilizationCheck(r, HealthCheckStatus.OK))
                .afterRequestsFrozen(r -> testUtilizationCheck(r, HealthCheckStatus.CRITICAL))
                .run("classpath:health4.yml");
    }

    @Test
    @Deprecated(forRemoval = true)
    public void platform_queuedRequests_5() throws InterruptedException {

        new ThreadPoolTester(testFactory)
                .sendRequests(5)
                .unblockAfterInProgressRequests(3)
                .afterStartup(r -> testQueuedCheck(r, HealthCheckStatus.OK))

                // queued requests are not measured in the platform threads mode, and success is returned regardless of state
                .afterRequestsFrozen(r -> testQueuedCheck(r, HealthCheckStatus.OK))
                .run("classpath:platform-health8.yml");
    }

    @Test
    public void queuedRequests_2() throws InterruptedException {

        // 4 requests are processed, and the remaining 2 are suspended by the QoSHandler
        new ThreadPoolTester(testFactory)
                .sendRequests(6)
                .unblockAfterInProgressRequests(4)
                .afterStartup(r -> testQueuedCheck(r, HealthCheckStatus.OK))
                .afterRequestsFrozen(r -> testQueuedCheck(r, HealthCheckStatus.WARNING))
                .run("classpath:health4.yml");
    }

    @Test
    public void queuedRequests_3() throws InterruptedException {

        // 4 requests are processed, and the remaining 3 are suspended by the QoSHandler
        new ThreadPoolTester(testFactory)
                .sendRequests(7)
                .unblockAfterInProgressRequests(4)
                .afterStartup(r -> testQueuedCheck(r, HealthCheckStatus.OK))
                .afterRequestsFrozen(r -> testQueuedCheck(r, HealthCheckStatus.CRITICAL))
                .run("classpath:health4.yml");
    }

    private void testUtilizationCheck(BQRuntime runtime, HealthCheckStatus expectedStatus) {
        HealthCheckRegistry registry = runtime.getInstance(HealthCheckRegistry.class);

        AssertExtras.assertWithRetry(() -> {
            HealthCheckOutcome result = registry.runHealthCheck(JettyHealthChecksFactory.POOL_UTILIZATION_CHECK);
            assertEquals(expectedStatus, result.getStatus(), result.toString());
        });
    }

    private void testQueuedCheck(BQRuntime runtime, HealthCheckStatus expectedStatus) {
        HealthCheckRegistry registry = runtime.getInstance(HealthCheckRegistry.class);

        AssertExtras.assertWithRetry(() -> {
            HealthCheckOutcome result = registry.runHealthCheck(JettyHealthChecksFactory.QUEUED_REQUESTS_CHECK);
            assertEquals(expectedStatus, result.getStatus(), result.toString());
        });
    }
}
