package com.oakchain.connector.console;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import org.apache.sling.api.SlingHttpServletRequest;
import org.apache.sling.api.resource.Resource;
import org.apache.sling.api.resource.ResourceResolver;
import org.apache.sling.api.resource.ValueMap;
import org.apache.sling.models.annotations.Model;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The genesis node the Oak Chain mount serves, as the Tools console shows it. Reads with the
 * user's own session and writes nothing.
 *
 * <p>The component's {@code genesisPath} and {@code mountPath} properties locate genesis; a
 * request suffix overrides {@code genesisPath}. {@link #getState()} is {@code ready},
 * {@code mount-absent} (the mount path is not served yet: the mount is not enabled or its
 * validator has not answered), {@code genesis-missing} or {@code unreadable} (reading failed,
 * for example on an uncached segment while the validator is down).
 *
 * <p>Sections follow the genesis {@code sections} property. Genesis before 2.4.0 has none: its
 * children are shown in name order, titled by name where they carry no {@code jcr:title}.
 */
@Model(adaptables = SlingHttpServletRequest.class)
public class GenesisConsole {

    static final String MOUNT_PATH = "/oak-chain";
    static final String GENESIS_PATH = MOUNT_PATH + "/00/00/00/0x0000000000000000000000000000000000000000/content/genesis";

    private static final Logger LOG = LoggerFactory.getLogger(GenesisConsole.class);
    /** chainId is what genesis called the network before 2.4.0 renamed it networkName. */
    private static final List<String> SEAL = List.of("version", "networkName", "chainId", "integrityDigest", "genesisValidator",
        "genesisDate");
    private static final Set<String> SHOWN_ELSEWHERE = Set.of("message", "tagline", "ethos", "northStar", "sections",
        "version", "networkName", "chainId", "integrityDigest", "genesisValidator", "genesisDate");

    private final String mountPath;
    private final String genesisPath;
    private String state;
    private String error;
    private ValueMap genesis = ValueMap.EMPTY;
    private List<Block.Entry> seal = List.of();
    private Block properties;
    private List<Block> sections = List.of();
    private Block.FileRef image;
    private boolean ordered;
    private boolean truncated;

    public GenesisConsole(SlingHttpServletRequest request) {
        this(request.getResource(), request.getRequestPathInfo().getSuffix());
    }

    GenesisConsole(Resource component, String suffix) {
        ValueMap config = component.getValueMap();
        mountPath = config.get("mountPath", MOUNT_PATH);
        genesisPath = suffix == null || suffix.isEmpty() ? config.get("genesisPath", GENESIS_PATH) : suffix;
        ResourceResolver resolver = component.getResourceResolver();
        try {
            Resource node = resolver.getResource(genesisPath);
            if (node == null) {
                boolean underMount = genesisPath.startsWith(mountPath + "/");
                state = underMount && resolver.getResource(mountPath) == null ? "mount-absent" : "genesis-missing";
                return;
            }
            read(node);
            state = "ready";
        } catch (RuntimeException e) {
            LOG.warn("Cannot read the Oak Chain genesis at {}: {}", genesisPath, e.toString());
            state = "unreadable";
            error = e.toString();
        }
    }

    private void read(Resource node) {
        GenesisReader reader = new GenesisReader();
        genesis = node.getValueMap();
        seal = SEAL.stream().filter(genesis::containsKey).map(name -> GenesisReader.entry(name, genesis.get(name))).toList();
        properties = reader.properties(node, SHOWN_ELSEWHERE);

        String[] order = genesis.get("sections", String[].class);
        ordered = order != null;
        List<Block> list = new ArrayList<>();
        Set<String> listed = new HashSet<>();
        for (String name : ordered ? order : new String[0]) {
            if (listed.add(name)) {
                Resource child = name.contains("/") ? null : node.getChild(name);
                list.add(child == null ? reader.missing(name) : reader.section(child, null));
            }
        }
        for (Resource child : reader.children(node)) {
            if (!listed.contains(child.getName())) {
                list.add(reader.section(child, ordered ? "unlisted" : null));
            }
        }
        sections = list;
        image = list.stream().map(Block::file).filter(Objects::nonNull).filter(Block.FileRef::image).findFirst().orElse(null);
        truncated = reader.truncated();
    }

    public String getState() {
        return state;
    }

    public String getError() {
        return error;
    }

    public String getMountPath() {
        return mountPath;
    }

    public String getGenesisPath() {
        return genesisPath;
    }

    public String getMessage() {
        return genesis.get("message", String.class);
    }

    public String getTitle() {
        return genesis.get("jcr:title", String.class);
    }

    public String getDescription() {
        return genesis.get("jcr:description", String.class);
    }

    public String getTagline() {
        return genesis.get("tagline", String.class);
    }

    public String getEthos() {
        return genesis.get("ethos", String.class);
    }

    public String getNorthStar() {
        return genesis.get("northStar", String.class);
    }

    public String getVersion() {
        return genesis.get("version", String.class);
    }

    /** version, networkName (chainId before 2.4.0), integrityDigest, genesisValidator and genesisDate, where present. */
    public List<Block.Entry> getSeal() {
        return seal;
    }

    /** The genesis node's remaining properties. */
    public Block getProperties() {
        return properties;
    }

    public List<Block> getSections() {
        return sections;
    }

    /** The first image file among the sections, shown as the page's image. */
    public Block.FileRef getImage() {
        return image;
    }

    /** True when genesis lists its sections; false for genesis before 2.4.0. */
    public boolean isOrdered() {
        return ordered;
    }

    /** True when the tree exceeded the console's depth or size limit and was cut. */
    public boolean isTruncated() {
        return truncated;
    }
}
