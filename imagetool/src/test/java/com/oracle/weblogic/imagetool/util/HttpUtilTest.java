// Copyright (c) 2026, Oracle and/or its affiliates.
// Licensed under the Universal Permissive License v 1.0 as shown at https://oss.oracle.com/licenses/upl.

package com.oracle.weblogic.imagetool.util;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;

import com.oracle.weblogic.imagetool.settings.ConfigManager;
import org.apache.hc.client5.http.HttpRequestRetryStrategy;
import org.apache.hc.core5.http.message.BasicClassicHttpRequest;
import org.apache.hc.core5.http.message.BasicHttpResponse;
import org.apache.hc.core5.http.protocol.HttpCoreContext;
import org.apache.hc.core5.util.TimeValue;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
class HttpUtilTest {
    @Test
    void retainConfiguredRetryLimitsAndIntervals(@TempDir Path tempDir) throws Exception {
        TestSetup.setup(tempDir);
        Path settings = tempDir.resolve("settings.yaml");
        Files.write(settings, Arrays.asList("aruRetryMax: 3", "aruRetryInterval: 7"), StandardOpenOption.APPEND);
        ConfigManager.getInstance(settings);
        Method factory = HttpUtil.class.getDeclaredMethod("retryHandler");
        factory.setAccessible(true);
        HttpRequestRetryStrategy strategy = (HttpRequestRetryStrategy) factory.invoke(null);
        BasicClassicHttpRequest request = new BasicClassicHttpRequest("GET", "/patch");
        HttpCoreContext context = HttpCoreContext.create();
        IOException failure = new IOException("simulated failure");

        assertTrue(strategy.retryRequest(request, failure, 1, context));
        assertFalse(strategy.retryRequest(request, failure, 4, context));
        assertFalse(strategy.retryRequest(request, new InterruptedIOException(), 1, context));
        assertEquals(TimeValue.ofSeconds(2), strategy.getRetryInterval(request, failure, 1, context));
        assertEquals(TimeValue.ofSeconds(7), strategy.getRetryInterval(request, failure, 5, context));
        assertEquals(TimeValue.ofSeconds(7), strategy.getRetryInterval(new BasicHttpResponse(503), 5, context));
    }
}
