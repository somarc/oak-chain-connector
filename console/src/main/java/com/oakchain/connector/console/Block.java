package com.oakchain.connector.console;

import java.util.List;

/**
 * One node of the genesis tree as the console renders it.
 *
 * <p>A top-level section carries its nested nodes, flattened in reading order, in
 * {@code descendants}; {@code heading} is the element for its title ({@code h2} for a section,
 * deeper for nested nodes). {@code flag} is {@code missing} for a name listed in
 * {@code sections} without a node, {@code unlisted} for a node {@code sections} leaves out,
 * and {@code null} otherwise.
 */
public record Block(String name, String title, String description, String heading, String flag,
                    List<Entry> values, List<Sequence> sequences, List<Route> routes,
                    List<Field> fields, List<Entry> example, FileRef file, List<Block> descendants) {

    /** A property. {@code kind} is {@code text}, {@code mono} (a path or digest), {@code code} (a command) or {@code list}. */
    public record Entry(String name, String kind, String text, List<String> items) { }

    /** Numbered keys sharing a prefix ({@code step-1}, {@code step-2}, ...), in number order. */
    public record Sequence(String prefix, List<String> items) { }

    /** A value that reads {@code METHOD /path: purpose}. */
    public record Route(String method, String path, String purpose) { }

    /** One child of a shape's {@code fields} node. */
    public record Field(String name, String type, boolean required, String description, List<String> allowedValues) { }

    /** An {@code nt:file} node. */
    public record FileRef(String path, String mimeType, boolean image) { }
}
