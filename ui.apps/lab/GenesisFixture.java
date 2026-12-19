import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.jackrabbit.oak.api.PropertyState;
import org.apache.jackrabbit.oak.api.Type;
import org.apache.jackrabbit.oak.plugins.memory.MemoryNodeStore;
import org.apache.jackrabbit.oak.segment.consensus.genesis.CanonicalGenesisContent;
import org.apache.jackrabbit.oak.spi.commit.CommitInfo;
import org.apache.jackrabbit.oak.spi.commit.EmptyHook;
import org.apache.jackrabbit.oak.spi.state.ChildNodeEntry;
import org.apache.jackrabbit.oak.spi.state.NodeBuilder;
import org.apache.jackrabbit.oak.spi.state.NodeState;

/**
 * Authors genesis with the validator's own CanonicalGenesisContent on an in-memory store, verifies it
 * as a validator does, and writes the genesis node as Sling POST import JSON. nt:file nodes are left
 * out: their bytes are uploaded separately.
 *
 * usage: java -cp <classes>:<oak-segment-consensus standalone jar> GenesisFixture.java <out.json> <timestamp-millis>
 */
public class GenesisFixture {

    public static void main(String[] args) throws Exception {
        MemoryNodeStore store = new MemoryNodeStore();
        CanonicalGenesisContent genesis = new CanonicalGenesisContent(store, null);
        NodeBuilder root = store.getRoot().builder();
        genesis.populate(root, Long.parseLong(args[1]), "http://localhost:8090");
        store.merge(root, EmptyHook.INSTANCE, CommitInfo.EMPTY);
        genesis.verifyExisting();

        NodeState node = CanonicalGenesisContent.getGenesisNode(store.getRoot());
        StringBuilder json = new StringBuilder();
        write(node, json);
        Files.writeString(Path.of(args[0]), json);
        System.out.println(node.getString("version") + " " + node.getString("integrityDigest") + " -> " + args[0]);
    }

    private static void write(NodeState node, StringBuilder out) {
        out.append('{');
        String sep = "";
        for (PropertyState property : node.getProperties()) {
            if (property.getType().tag() == Type.BINARY.tag()) {
                continue;
            }
            out.append(sep).append(quote(property.getName())).append(':');
            if (property.isArray()) {
                out.append('[');
                for (int i = 0; i < property.count(); i++) {
                    out.append(i == 0 ? "" : ",").append(value(property, i));
                }
                out.append(']');
            } else {
                out.append(value(property, 0));
            }
            sep = ",";
        }
        for (ChildNodeEntry child : node.getChildNodeEntries()) {
            PropertyState type = child.getNodeState().getProperty("jcr:primaryType");
            if (type != null && "nt:file".equals(type.getValue(Type.NAME))) {
                continue;
            }
            out.append(sep).append(quote(child.getName())).append(':');
            write(child.getNodeState(), out);
            sep = ",";
        }
        out.append('}');
    }

    private static String value(PropertyState property, int index) {
        int tag = property.getType().tag();
        if (tag == Type.LONG.tag() || tag == Type.BOOLEAN.tag() || tag == Type.DOUBLE.tag()) {
            return property.getValue(Type.STRING, index);
        }
        return quote(property.getValue(Type.STRING, index));
    }

    private static String quote(String s) {
        StringBuilder out = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> out.append(c < 0x20 ? String.format("\\u%04x", (int) c) : String.valueOf(c));
            }
        }
        return out.append('"').toString();
    }
}
