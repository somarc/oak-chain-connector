package com.oakchain.connector.console;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.lang.reflect.Proxy;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

import org.apache.sling.api.SlingHttpServletRequest;
import org.apache.sling.api.request.RequestPathInfo;
import org.apache.sling.api.resource.PersistenceException;
import org.apache.sling.api.resource.Resource;
import org.apache.sling.api.resource.ResourceResolver;
import org.apache.sling.api.resource.ResourceUtil;
import org.apache.sling.api.resource.ResourceWrapper;
import org.apache.sling.testing.resourceresolver.MockResourceResolverFactory;
import org.junit.Before;
import org.junit.Test;

public class GenesisConsoleTest {

    private static final String GENESIS = GenesisConsole.GENESIS_PATH;

    private ResourceResolver resolver;
    private Resource component;

    @Before
    public void setUp() throws Exception {
        resolver = new MockResourceResolverFactory().getResourceResolver(null);
        component = node("/apps/oak-chain-connector/content/genesis/content");
    }

    @Test
    public void rendersSectionsInTheOrderGenesisLists() throws Exception {
        genesis240();
        GenesisConsole console = new GenesisConsole(component, null);

        assertEquals("ready", console.getState());
        assertTrue(console.isOrdered());
        assertEquals(List.of("protocol", "shapes", "api", "getting-started", "bold-bets", "binaries", "do-it-live.jpeg", "ghost",
            "extra"), console.getSections().stream().map(Block::name).toList());
        assertEquals("missing", section(console, "ghost").flag());
        assertEquals("unlisted", section(console, "extra").flag());
        assertNull(section(console, "protocol").flag());
        assertEquals("h2", section(console, "protocol").heading());
        assertFalse(console.isTruncated());
    }

    @Test
    public void showsMottoSealAndImage() throws Exception {
        genesis240();
        GenesisConsole console = new GenesisConsole(component, null);

        assertEquals("DO IT LIVE!", console.getMessage());
        assertEquals("Oak Chain - Shared Content, Verifiable Commitment", console.getTitle());
        assertEquals("Oak Chain turns enterprise content into shared, verifiable state.", console.getDescription());
        assertEquals("Billions of dollars of enterprise content ride these rails.", console.getTagline());
        assertEquals("Trust the data, not the operator.", console.getEthos());
        assertEquals("Make content verifiable.", console.getNorthStar());
        assertEquals("2.4.0", console.getVersion());
        assertEquals(List.of("version", "networkName", "integrityDigest", "genesisValidator", "genesisDate"),
            console.getSeal().stream().map(Block.Entry::name).toList());
        assertEquals("mono", console.getSeal().get(2).kind());

        Block.FileRef image = console.getImage();
        assertEquals(GENESIS + "/do-it-live.jpeg", image.path());
        assertEquals("image/jpeg", image.mimeType());
        assertTrue(image.image());
        assertEquals(image, section(console, "do-it-live.jpeg").file());

        Block properties = console.getProperties();
        assertNull(properties.description());
        List<String> names = properties.values().stream().map(Block.Entry::name).toList();
        assertEquals(List.of("genesisTimestamp", "startHere"), names);
        assertEquals("1797537600000", properties.values().get(0).text());
    }

    @Test
    public void readsNumberedKeysAndChildrenInNumberOrder() throws Exception {
        genesis240();
        GenesisConsole console = new GenesisConsole(component, null);

        Block bets = section(console, "bold-bets");
        assertEquals("Bold Bets", bets.title());
        assertEquals(1, bets.sequences().size());
        assertEquals("bet", bets.sequences().get(0).prefix());
        assertEquals(List.of("one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven"),
            bets.sequences().get(0).items());

        Block gettingStarted = section(console, "getting-started");
        assertEquals(List.of("1-prerequisites", "6-read-wallet", "10-later"),
            gettingStarted.descendants().stream().map(Block::name).toList());
        Block prerequisites = gettingStarted.descendants().get(0);
        assertEquals("Prerequisites", prerequisites.title());
        assertEquals("h3", prerequisites.heading());
        assertEquals(List.of("A validator URL", "The cluster's API token"), prerequisites.sequences().get(0).items());
        assertEquals("code", prerequisites.values().get(0).kind());
    }

    @Test
    public void splitsRoutesFromOtherValues() throws Exception {
        genesis240();
        Block discovery = section(new GenesisConsole(component, null), "api").descendants().get(0);

        assertEquals("discovery", discovery.name());
        assertEquals(2, discovery.routes().size());
        Block.Route health = discovery.routes().get(0);
        assertEquals("GET", health.method());
        assertEquals("/health", health.path());
        assertEquals("Liveness, quorum, and the latest head", health.purpose());
        assertEquals("POST", discovery.routes().get(1).method());
        assertEquals(List.of("note"), discovery.values().stream().map(Block.Entry::name).toList());
        assertEquals("text", discovery.values().get(0).kind());
    }

    @Test
    public void rendersShapesAsFieldAndExampleTables() throws Exception {
        genesis240();
        Block shapes = section(new GenesisConsole(component, null), "shapes");

        assertEquals(List.of("claim", "today"), shapes.descendants().stream().map(Block::name).toList());
        Block claim = shapes.descendants().get(0);
        assertEquals(List.of("locale", "statement", "about"), claim.fields().stream().map(Block.Field::name).toList());
        Block.Field locale = claim.fields().get(0);
        assertTrue(locale.required());
        assertEquals("String", locale.type());
        assertEquals(List.of("en-US", "de-DE"), locale.allowedValues());
        assertFalse(claim.fields().get(2).required());
        assertEquals(List.of(), claim.fields().get(2).allowedValues());

        Map<String, Block.Entry> example = new HashMap<>();
        claim.example().forEach(entry -> example.put(entry.name(), entry));
        assertEquals(List.of("contentType", "effectiveFrom", "jcr:title", "jurisdictions"),
            claim.example().stream().map(Block.Entry::name).toList());
        assertEquals("2026-01-01T00:00:00Z", example.get("effectiveFrom").text());
        assertEquals("list", example.get("jurisdictions").kind());
        assertEquals(List.of("US", "CA"), example.get("jurisdictions").items());
        assertEquals("US, CA", example.get("jurisdictions").text());
        assertEquals("mono", claim.values().get(0).kind());

        assertNull(shapes.descendants().get(1).fields());
        assertNull(shapes.descendants().get(1).example());
    }

    @Test
    public void fallsBackToChildNamesForGenesisWithoutSections() throws Exception {
        node(GENESIS, "message", "DO IT LIVE!", "version", "2.3.0", "chainId", "oak-blockchain-aem");
        node(GENESIS + "/protocol", "version", "2.3.0");
        node(GENESIS + "/about", "jcr:title", "About OakChain");
        imageFile();
        GenesisConsole console = new GenesisConsole(component, null);

        assertEquals("ready", console.getState());
        assertFalse(console.isOrdered());
        assertEquals("2.3.0", console.getVersion());
        assertEquals(List.of("about", "do-it-live.jpeg", "protocol"), console.getSections().stream().map(Block::name).toList());
        assertEquals("protocol", section(console, "protocol").title());
        assertEquals("About OakChain", section(console, "about").title());
        assertTrue(console.getSections().stream().allMatch(block -> block.flag() == null));
        assertEquals(GENESIS + "/do-it-live.jpeg", console.getImage().path());
        assertEquals(List.of("version", "chainId"), console.getSeal().stream().map(Block.Entry::name).toList());
        assertEquals(List.of(), console.getProperties().values());
    }

    @Test
    public void reportsAnAbsentMount() {
        GenesisConsole console = new GenesisConsole(component, null);

        assertEquals("mount-absent", console.getState());
        assertEquals("/oak-chain", console.getMountPath());
        assertEquals(GENESIS, console.getGenesisPath());
        assertEquals(List.of(), console.getSections());
        assertNull(console.getMessage());
        assertNull(console.getImage());
    }

    @Test
    public void reportsMissingGenesisUnderAServedMount() throws Exception {
        node("/oak-chain/00");
        assertEquals("genesis-missing", new GenesisConsole(component, null).getState());
    }

    @Test
    public void reportsMissingGenesisOutsideTheMount() {
        GenesisConsole console = new GenesisConsole(component, "/content/fixtures/genesis");
        assertEquals("genesis-missing", console.getState());
        assertEquals("/content/fixtures/genesis", console.getGenesisPath());
    }

    @Test
    public void componentPropertiesLocateGenesis() throws Exception {
        Resource configured = node("/apps/configured", "genesisPath", "/chain-b/genesis", "mountPath", "/chain-b");
        assertEquals("mount-absent", new GenesisConsole(configured, null).getState());
        node("/chain-b/genesis", "message", "B");
        assertEquals("B", new GenesisConsole(configured, "").getMessage());
    }

    @Test
    public void reportsAnUnreadableGenesis() {
        ResourceResolver failing = (ResourceResolver) Proxy.newProxyInstance(getClass().getClassLoader(),
            new Class<?>[] {ResourceResolver.class}, (proxy, method, args) -> {
                throw new IllegalStateException("segment not found");
            });
        Resource broken = new ResourceWrapper(component) {
            @Override
            public ResourceResolver getResourceResolver() {
                return failing;
            }
        };
        GenesisConsole console = new GenesisConsole(broken, null);

        assertEquals("unreadable", console.getState());
        assertEquals("java.lang.IllegalStateException: segment not found", console.getError());
    }

    @Test
    public void cutsTreesBeyondTheDepthLimit() throws Exception {
        StringBuilder path = new StringBuilder(GENESIS + "/deep");
        for (int i = 0; i <= GenesisReader.MAX_DEPTH + 1; i++) {
            path.append("/level-").append(i);
        }
        node(path.toString());
        GenesisConsole console = new GenesisConsole(component, null);

        assertTrue(console.isTruncated());
        assertEquals(GenesisReader.MAX_DEPTH, section(console, "deep").descendants().size());
    }

    @Test
    public void adaptsFromTheRequest() throws Exception {
        node("/content/fixtures/genesis", "message", "from the suffix");
        RequestPathInfo pathInfo = (RequestPathInfo) Proxy.newProxyInstance(getClass().getClassLoader(),
            new Class<?>[] {RequestPathInfo.class}, (proxy, method, args) ->
                "getSuffix".equals(method.getName()) ? "/content/fixtures/genesis" : null);
        SlingHttpServletRequest request = (SlingHttpServletRequest) Proxy.newProxyInstance(getClass().getClassLoader(),
            new Class<?>[] {SlingHttpServletRequest.class}, (proxy, method, args) -> switch (method.getName()) {
                case "getResource" -> component;
                case "getRequestPathInfo" -> pathInfo;
                default -> null;
            });

        assertEquals("from the suffix", new GenesisConsole(request).getMessage());
    }

    @Test
    public void comparesNamesNaturally() {
        assertTrue(GenesisReader.compareNatural("step-2", "step-10") < 0);
        assertTrue(GenesisReader.compareNatural("GET_health", "GET_health_local") < 0);
        assertTrue(GenesisReader.compareNatural("about", "Binaries") < 0);
        assertTrue(GenesisReader.compareNatural("x1", "x01") > 0);
        assertEquals(0, GenesisReader.compareNatural("same-1", "same-1"));
    }

    /** A 2.4.0-shaped genesis, written in an order unlike the one it is read in. */
    private void genesis240() throws Exception {
        node(GENESIS,
            "message", "DO IT LIVE!",
            "jcr:title", "Oak Chain - Shared Content, Verifiable Commitment",
            "jcr:description", "Oak Chain turns enterprise content into shared, verifiable state.",
            "tagline", "Billions of dollars of enterprise content ride these rails.",
            "ethos", "Trust the data, not the operator.",
            "northStar", "Make content verifiable.",
            "version", "2.4.0",
            "networkName", "oak-blockchain-aem",
            "integrityDigest", "4f7d0c1e5b2a39687d1e0f4c3b2a1908f7e6d5c4b3a291807f6e5d4c3b2a1908",
            "genesisValidator", "http://localhost:8090",
            "genesisDate", "2026-12-18T20:00:00Z",
            "genesisTimestamp", 1797537600000L,
            "startHere", "Read protocol first.",
            "jcr:created", utc(2026, Calendar.DECEMBER, 18),
            "sections", new String[] {"protocol", "shapes", "api", "getting-started", "bold-bets", "binaries", "do-it-live.jpeg",
                "ghost", "protocol"});
        node(GENESIS + "/extra");
        imageFile();
        node(GENESIS + "/bold-bets", "jcr:title", "Bold Bets", "bet-10", "ten", "bet-2", "two", "bet-11", "eleven", "bet-1", "one",
            "bet-3", "three", "bet-4", "four", "bet-5", "five", "bet-6", "six", "bet-7", "seven", "bet-8", "eight", "bet-9", "nine");
        node(GENESIS + "/getting-started", "jcr:title", "Getting Started with Oak Chain");
        node(GENESIS + "/getting-started/6-read-wallet", "jcr:title", "Read Wallet-Centric State");
        node(GENESIS + "/getting-started/10-later");
        node(GENESIS + "/getting-started/1-prerequisites", "jcr:title", "Prerequisites", "item-2", "The cluster's API token",
            "curl-health", "curl http://VALIDATOR:8090/health", "item-1", "A validator URL");
        node(GENESIS + "/api", "jcr:title", "API Reference");
        node(GENESIS + "/api/discovery", "note", "Use /v1/index as route truth.",
            "POST_v1_register_client", "POST /v1/register-client: Register a wallet before its first write",
            "GET_health", "GET /health: Liveness, quorum, and the latest head");
        node(GENESIS + "/shapes", "jcr:title", "Content Shapes", "jcr:description", "What wallets write below /content.");
        node(GENESIS + "/shapes/today", "jcr:title", "What the Validator Does Today");
        node(GENESIS + "/shapes/claim", "jcr:title", "Claim", "examplePath", "/oak-chain/74/2d/35/0x742d/acme/content/claims/x");
        node(GENESIS + "/shapes/claim/fields/statement", "type", "String", "required", true, "description", "Exact wording.");
        node(GENESIS + "/shapes/claim/fields/about", "type", "String", "required", false, "description", "What it is about.");
        node(GENESIS + "/shapes/claim/fields/locale", "type", "String", "required", true, "description", "BCP 47 tag.",
            "allowedValues", new String[] {"en-US", "de-DE"});
        node(GENESIS + "/shapes/claim/example", "jcr:primaryType", "nt:unstructured", "contentType", "claim", "jcr:title", "Recycled bottle",
            "jurisdictions", new String[] {"US", "CA"}, "effectiveFrom", utc(2026, Calendar.JANUARY, 1));
        node(GENESIS + "/protocol", "jcr:title", "Protocol", "signingDomain", "integrityDigest salts the EIP-712 domain.");
        node(GENESIS + "/binaries", "genesisImageSha256", "ed06f9cbf0fe878013ccb266170e6b3ba676933a6f065675cc0115c840bf1442");
    }

    private void imageFile() throws PersistenceException {
        node(GENESIS + "/do-it-live.jpeg", "jcr:primaryType", "nt:file");
        node(GENESIS + "/do-it-live.jpeg/jcr:content", "jcr:primaryType", "oak:Resource", "jcr:mimeType", "image/jpeg");
    }

    private static Block section(GenesisConsole console, String name) {
        return console.getSections().stream().filter(block -> block.name().equals(name)).findFirst().orElseThrow();
    }

    private Resource node(String path, Object... properties) throws PersistenceException {
        Map<String, Object> props = new HashMap<>();
        props.put("jcr:primaryType", "nt:unstructured");
        for (int i = 0; i < properties.length; i += 2) {
            props.put((String) properties[i], properties[i + 1]);
        }
        Resource resource = ResourceUtil.getOrCreateResource(resolver, path, props, null, false);
        resolver.commit();
        return resource;
    }

    private static Calendar utc(int year, int month, int day) {
        Calendar calendar = new GregorianCalendar(TimeZone.getTimeZone("UTC"));
        calendar.clear();
        calendar.set(year, month, day);
        return calendar;
    }
}
