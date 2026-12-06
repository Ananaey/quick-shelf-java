package quickshelf;

import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Saves the shelf as plain text: one path per line, UTF-8, lines starting with # are comments.
 * A pinned item has "[pinned] " in front of its path. A display name the user gave an item follows
 * the path after a tab. Older files without any marker load as unpinned and unnamed. No libraries
 * needed, and the file is easy to read or fix by hand.
 */
public final class ShelfStorage {
    static final String HEADER = "# Quick Shelf - one path per line, [pinned] in front for pinned items";
    static final String PINNED_MARKER = "[pinned]";
    /** Far more than any real shelf; stops a huge file from being read into memory by mistake. */
    static final long MAX_IMPORT_BYTES = 5L * 1024 * 1024;

    /** One saved line: a path, whether it is pinned, and the display name the user gave it (or ""). */
    public static final class Entry {
        public final Path path;
        public final boolean pinned;
        public final String label;

        public Entry(Path path, boolean pinned) {
            this(path, pinned, "");
        }

        public Entry(Path path, boolean pinned, String label) {
            this.path = path;
            this.pinned = pinned;
            this.label = ShelfItem.cleanLabel(label);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Entry && ((Entry) other).path.equals(path)
                    && ((Entry) other).pinned == pinned && ((Entry) other).label.equals(label);
        }

        @Override
        public int hashCode() {
            return (path.hashCode() * 31 + (pinned ? 1 : 0)) * 31 + label.hashCode();
        }

        /** The line as it is written to the file: [pinned] path, then a tab and the name if there is one. */
        @Override
        public String toString() {
            return (pinned ? PINNED_MARKER + " " : "") + path + (label.isEmpty() ? "" : "\t" + label);
        }
    }

    private final Path file;

    public ShelfStorage(Path file) {
        this.file = file;
    }

    /** Windows: %APPDATA%\QuickShelf\shelf.txt. Elsewhere: ~/.config/QuickShelf/shelf.txt. */
    public static Path defaultPath() {
        String appData = System.getenv("APPDATA");
        Path base = appData != null && !appData.isBlank()
                ? Path.of(appData)
                : Path.of(System.getProperty("user.home"), ".config");
        return base.resolve("QuickShelf").resolve("shelf.txt");
    }

    public Path getFile() {
        return file;
    }

    /** Just the paths, in order (pinned markers are read but ignored). */
    public List<Path> load() {
        List<Path> paths = new ArrayList<>();
        for (Entry entry : loadEntries()) {
            paths.add(entry.path);
        }
        return paths;
    }

    /**
     * Returns the saved lines in order. A missing file gives an empty shelf. A file that cannot be
     * read as text is renamed to shelf.txt.bad (so nothing is lost) and the shelf starts empty.
     * Blank lines, comments and lines that are not valid paths are skipped.
     */
    public List<Entry> loadEntries() {
        List<String> lines;
        try {
            lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (NoSuchFileException e) {
            return new ArrayList<>();
        } catch (CharacterCodingException e) {
            keepAsBad();
            return new ArrayList<>();
        } catch (IOException e) {
            return new ArrayList<>();
        }
        return parse(lines);
    }

    /**
     * Reads a shelf file somebody chose (an export), without touching it: unlike
     * {@link #loadEntries()} a file that is not text is not renamed, the problem is reported.
     * Throws if the file is missing, unreadable, not text, or larger than {@code MAX_IMPORT_BYTES}.
     */
    public static List<Entry> readFile(Path file) throws IOException {
        if (Files.size(file) > MAX_IMPORT_BYTES) {
            throw new IOException("the file is too large to be a shelf");
        }
        return parse(Files.readAllLines(file, StandardCharsets.UTF_8));
    }

    private static List<Entry> parse(List<String> lines) {
        List<Entry> entries = new ArrayList<>();
        for (String line : lines) {
            String text = line.strip();
            if (text.isEmpty() || text.startsWith("#")) {
                continue;
            }
            boolean pinned = text.startsWith(PINNED_MARKER);
            if (pinned) {
                text = text.substring(PINNED_MARKER.length()).strip();
            }
            // After the path, a tab and then the display name the user gave the item.
            String label = "";
            int tab = text.indexOf('\t');
            if (tab >= 0) {
                label = text.substring(tab + 1);
                text = text.substring(0, tab).strip();
            }
            if (text.isEmpty()) {
                continue; // a marker with no path: an empty path would mean the current folder
            }
            try {
                entries.add(new Entry(Path.of(text), pinned, label));
            } catch (InvalidPathException e) {
                // skip a damaged line, keep the rest
            }
        }
        return entries;
    }

    /** Saves paths, none of them pinned. */
    public void save(List<Path> paths) throws IOException {
        List<Entry> entries = new ArrayList<>();
        for (Path path : paths) {
            entries.add(new Entry(path, false));
        }
        saveEntries(entries);
    }

    /** Writes a temp file first and then replaces, so a crash cannot leave a half-written shelf. */
    public void saveEntries(List<Entry> entries) throws IOException {
        Path folder = file.toAbsolutePath().getParent();
        Files.createDirectories(folder);
        List<String> lines = new ArrayList<>();
        lines.add(HEADER);
        for (Entry entry : entries) {
            lines.add(entry.toString());
        }
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.write(temp, lines, StandardCharsets.UTF_8);
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
    }

    private void keepAsBad() {
        try {
            Files.move(file, file.resolveSibling(file.getFileName() + ".bad"), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            // nothing more we can do; the next save will overwrite it
        }
    }
}
