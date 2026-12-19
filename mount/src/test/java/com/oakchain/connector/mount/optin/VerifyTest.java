package com.oakchain.connector.mount.optin;

import static org.junit.Assert.assertEquals;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Map;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.oakchain.connector.mount.optin.OptInPlan.Check;
import com.oakchain.connector.mount.optin.OptInPlan.Status;
import com.sun.net.httpserver.HttpServer;

public class VerifyTest {

    private static final String BOOT = """
            18.12.2026 22:03:20.100 *INFO* [FelixStartLevel] org.apache.sling.commons.log.logback.internal.Activator LogbackManager initialized at bundle startup
            18.12.2026 22:03:40.200 *INFO* [FelixStartLevel] org.apache.jackrabbit.oak.composite.CompositeNodeStoreService Registering the composite node store
            18.12.2026 22:04:00.942 *INFO* [oak-chain-mount-oak-chain] com.oakchain.connector.mount.LazyRemoteNodeStore Oak Chain mount 'oak-chain': connected to http://localhost:18090
            """;
    private static final String METATYPE_ERROR = "18.12.2026 22:04:39.715 *ERROR* [FelixLogListener] "
            + "LogService.org.apache.felix.metatype Missing element AD in element OCD\n";

    @Rule
    public final TemporaryFolder tmp = new TemporaryFolder();

    private HttpServer aem;
    private Path errorLog;

    @Before
    public void startAem() throws IOException {
        Path logs = Files.createDirectories(tmp.getRoot().toPath().resolve("crx-quickstart/logs"));
        errorLog = Files.writeString(logs.resolve("error.log"), BOOT);
        String configurations = "PID = " + OptInPlan.REVISION_CLEANUP_PID + "\n  role = " + OptInPlan.GLOBAL_ROLE + "\n\n";
        Map<String, String> pages = Map.of(
                "/libs/granite/core/content/login.html", "<html/>",
                "/system/console/bundles.json",
                "{\"s\":[1,1,0,0,0],\"data\":[{\"symbolicName\":\"com.oakchain.connector.mount\",\"state\":\"Active\"}]}",
                "/oak-chain.json", "{}",
                "/system/console/status-Configurations.txt", configurations);
        aem = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        aem.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            if (path.equals("/system/console/status-Configurations.txt")) {
                // As on AEM 6.5 LTS: the first configuration status read makes Felix log a stock bundle's bad metatype.
                Files.writeString(errorLog, METATYPE_ERROR, StandardOpenOption.APPEND);
            }
            String page = pages.get(path);
            byte[] body = (page == null ? "" : page).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(page == null ? 404 : 200, body.length == 0 ? -1 : body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        aem.start();
    }

    @After
    public void stopAem() {
        aem.stop(0);
    }

    @Test
    public void countsErrorLinesThatVerifyItselfCauses() throws Exception {
        List<Check> checks = new Verify("http://127.0.0.1:" + aem.getAddress().getPort(), "admin:admin")
                .run(new AemHome(tmp.getRoot().toPath()), true, "/oak-chain", 30, false);

        assertEquals(Status.PASS, check(checks, "Revision Clean Up role").status());
        Check errors = check(checks, "ERROR lines this boot");
        assertEquals(Status.INFO, errors.status());
        assertEquals("1", errors.detail());
        assertEquals("ERROR lines this boot", checks.get(checks.size() - 1).name());
    }

    private static Check check(List<Check> checks, String name) {
        return checks.stream().filter(c -> c.name().equals(name)).findFirst().orElseThrow();
    }
}
