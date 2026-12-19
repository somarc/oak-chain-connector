package com.oakchain.connector.console;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Array;
import java.math.BigInteger;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.sling.api.resource.Resource;
import org.apache.sling.api.resource.ValueMap;

/**
 * Turns genesis nodes into {@link Block}s. Child order is not stored, so children and
 * properties are read in natural name order ({@code step-2} before {@code step-10}).
 */
final class GenesisReader {

    static final int MAX_DEPTH = 8;
    static final int MAX_BLOCKS = 500;
    static final Comparator<String> NATURAL = GenesisReader::compareNatural;

    private static final Pattern SEQUENCE = Pattern.compile("(.+)-(\\d+)");
    private static final Pattern ROUTE = Pattern.compile("(GET|HEAD|POST|PUT|PATCH|DELETE|OPTIONS) (/\\S*): (.+)", Pattern.DOTALL);
    private static final Pattern MONO = Pattern.compile("/\\S*|(0x)?[0-9a-fA-F]{32,}");
    private static final Pattern CHUNK = Pattern.compile("\\d+|\\D+");
    private static final Set<String> NOT_RECORD_FIELDS = Set.of("jcr:primaryType", "jcr:mixinTypes");

    private int blocks;
    private boolean truncated;

    /** A top-level section with its nested nodes. */
    Block section(Resource node, String flag) {
        List<Block> descendants = new ArrayList<>();
        walk(node, 1, descendants);
        return block(node, 0, flag, descendants, Set.of());
    }

    /** A name listed in {@code sections} that has no node. */
    Block missing(String name) {
        return new Block(name, name, null, "h2", "missing", List.of(), List.of(), List.of(), null, null, null, List.of());
    }

    /** The node's own properties, except {@code skip}; its description is shown elsewhere. */
    Block properties(Resource node, Set<String> skip) {
        Block b = block(node, 0, null, List.of(), skip);
        return new Block(b.name(), b.title(), null, b.heading(), null, b.values(), b.sequences(), b.routes(), b.fields(),
            b.example(), b.file(), List.of());
    }

    boolean truncated() {
        return truncated;
    }

    List<Resource> children(Resource parent) {
        List<Resource> children = new ArrayList<>();
        parent.getChildren().forEach(children::add);
        children.sort(Comparator.comparing(Resource::getName, NATURAL));
        return children;
    }

    private void walk(Resource parent, int depth, List<Block> sink) {
        if (isFile(parent)) {
            return;
        }
        for (Resource child : children(parent)) {
            if (isFields(child) || "example".equals(child.getName())) {
                continue;
            }
            if (depth > MAX_DEPTH || ++blocks > MAX_BLOCKS) {
                truncated = true;
                return;
            }
            sink.add(block(child, depth, null, List.of(), Set.of()));
            walk(child, depth + 1, sink);
        }
    }

    private Block block(Resource node, int depth, String flag, List<Block> descendants, Set<String> skip) {
        ValueMap props = node.getValueMap();
        String title = props.get("jcr:title", node.getName());
        String description = props.get("jcr:description", String.class);
        String heading = "h" + Math.min(6, depth + 2);
        if (isFile(node)) {
            Resource content = node.getChild("jcr:content");
            String mimeType = content == null ? null : content.getValueMap().get("jcr:mimeType", String.class);
            Block.FileRef file = new Block.FileRef(node.getPath(), mimeType, mimeType != null && mimeType.startsWith("image/"));
            return new Block(node.getName(), title, description, heading, flag, List.of(), List.of(), List.of(), null, null, file,
                descendants);
        }

        List<Block.Entry> values = new ArrayList<>();
        Map<String, List<String>> sequences = new LinkedHashMap<>();
        List<Block.Route> routes = new ArrayList<>();
        for (Block.Entry entry : entries(props, name -> !name.startsWith("jcr:") && !skip.contains(name))) {
            Matcher sequence = SEQUENCE.matcher(entry.name());
            Matcher route = ROUTE.matcher(entry.text());
            if (entry.items().isEmpty() && route.matches()) {
                routes.add(new Block.Route(route.group(1), route.group(2), route.group(3)));
            } else if (entry.items().isEmpty() && sequence.matches()) {
                sequences.computeIfAbsent(sequence.group(1), prefix -> new ArrayList<>()).add(entry.text());
            } else {
                values.add(entry);
            }
        }

        List<Block.Field> fields = null;
        List<Block.Entry> example = null;
        Resource fieldsNode = node.getChild("fields");
        if (fieldsNode != null && isFields(fieldsNode)) {
            fields = new ArrayList<>();
            for (Resource field : children(fieldsNode)) {
                ValueMap f = field.getValueMap();
                fields.add(new Block.Field(field.getName(), f.get("type", ""), f.get("required", false),
                    f.get("description", String.class), items(f.get("allowedValues"))));
            }
            fields.sort(Comparator.comparing((Block.Field f) -> !f.required()).thenComparing(Block.Field::name, NATURAL));
        }
        Resource exampleNode = node.getChild("example");
        if (exampleNode != null) {
            example = entries(exampleNode.getValueMap(), name -> !NOT_RECORD_FIELDS.contains(name));
        }

        List<Block.Sequence> sequenceList = new ArrayList<>();
        sequences.forEach((prefix, items) -> sequenceList.add(new Block.Sequence(prefix, items)));
        return new Block(node.getName(), title, description, heading, flag, values, sequenceList, routes, fields, example, null,
            descendants);
    }

    private static List<Block.Entry> entries(ValueMap props, Predicate<String> include) {
        List<String> names = new ArrayList<>(props.keySet());
        names.sort(NATURAL);
        List<Block.Entry> entries = new ArrayList<>();
        for (String name : names) {
            if (!include.test(name)) {
                continue;
            }
            Object value = props.get(name);
            if (value instanceof InputStream stream) {
                closeQuietly(stream);
            } else if (value != null) {
                entries.add(entry(name, value));
            }
        }
        return entries;
    }

    static Block.Entry entry(String name, Object value) {
        if (value.getClass().isArray()) {
            List<String> items = items(value);
            return new Block.Entry(name, "list", String.join(", ", items), items);
        }
        String text = text(value);
        String kind = text.startsWith("curl ") ? "code" : MONO.matcher(text).matches() ? "mono" : "text";
        return new Block.Entry(name, kind, text, List.of());
    }

    private static List<String> items(Object array) {
        if (array == null || !array.getClass().isArray()) {
            return List.of();
        }
        List<String> items = new ArrayList<>();
        for (int i = 0; i < Array.getLength(array); i++) {
            items.add(text(Array.get(array, i)));
        }
        return items;
    }

    private static String text(Object value) {
        return value instanceof Calendar calendar
            ? DateTimeFormatter.ISO_INSTANT.format(calendar.toInstant())
            : String.valueOf(value);
    }

    private static boolean isFile(Resource node) {
        return "nt:file".equals(node.getValueMap().get("jcr:primaryType", String.class));
    }

    /** A {@code fields} node whose every child declares a {@code type}: a shape's field table. */
    private static boolean isFields(Resource node) {
        if (!"fields".equals(node.getName())) {
            return false;
        }
        boolean any = false;
        for (Resource field : node.getChildren()) {
            if (!field.getValueMap().containsKey("type")) {
                return false;
            }
            any = true;
        }
        return any;
    }

    static int compareNatural(String a, String b) {
        List<String> x = chunks(a);
        List<String> y = chunks(b);
        for (int i = 0; i < Math.min(x.size(), y.size()); i++) {
            String p = x.get(i);
            String q = y.get(i);
            int c = isDigits(p) && isDigits(q) ? new BigInteger(p).compareTo(new BigInteger(q)) : p.compareToIgnoreCase(q);
            if (c != 0) {
                return c;
            }
        }
        int c = Integer.compare(x.size(), y.size());
        return c != 0 ? c : a.compareTo(b);
    }

    private static List<String> chunks(String s) {
        List<String> chunks = new ArrayList<>();
        Matcher m = CHUNK.matcher(s);
        while (m.find()) {
            chunks.add(m.group());
        }
        return chunks;
    }

    private static boolean isDigits(String chunk) {
        char first = chunk.charAt(0);
        return first >= '0' && first <= '9';
    }

    private static void closeQuietly(InputStream stream) {
        try {
            stream.close();
        } catch (IOException ignored) {
            // a binary property is skipped, not rendered
        }
    }
}
