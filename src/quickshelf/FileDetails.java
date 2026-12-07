package quickshelf;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Objects;

/**
 * What the tooltip says about a file or folder besides its path: what it is, how big it is and
 * when it last changed. Plain Java, no Swing.
 *
 * <p>A folder shows no size: adding up everything inside it can take minutes.
 */
final class FileDetails {
    /** Stands for "not looked up yet, or could not be read". */
    static final FileDetails UNKNOWN = new FileDetails(false, -1, -1);

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.ENGLISH);
    private static final int LONGEST_EXTENSION = 8;

    final boolean folder;
    final long size;
    final long modifiedMillis;

    FileDetails(boolean folder, long size, long modifiedMillis) {
        this.folder = folder;
        this.size = size;
        this.modifiedMillis = modifiedMillis;
    }

    /** Asks the file system. May be slow (a network drive), so call it off the screen thread. */
    static FileDetails read(Path path) throws IOException {
        BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class);
        return new FileDetails(attributes.isDirectory(), attributes.size(), attributes.lastModifiedTime().toMillis());
    }

    /** One line such as "PDF file, 1.2 MB, changed 5 Dec 2026, 14:03". */
    String describe(Path path, ZoneId zone) {
        StringBuilder text = new StringBuilder(kind(path));
        if (!folder) {
            text.append(", ").append(size(size));
        }
        text.append(", changed ").append(WHEN.format(Instant.ofEpochMilli(modifiedMillis).atZone(zone)));
        return text.toString();
    }

    private String kind(Path path) {
        if (folder) {
            return "Folder";
        }
        Path fileName = path.getFileName();
        String name = fileName == null ? "" : fileName.toString();
        int dot = name.lastIndexOf('.');
        // A leading dot (".gitignore") is part of the name, not an extension.
        if (dot > 0) {
            String extension = name.substring(dot + 1);
            if (!extension.isEmpty() && extension.length() <= LONGEST_EXTENSION
                    && extension.chars().allMatch(Character::isLetterOrDigit)) {
                return extension.toUpperCase(Locale.ROOT) + " file";
            }
        }
        return "File";
    }

    /** "0 bytes", "1 byte", "512 bytes", "1.5 KB", "34 KB", "2.0 GB" (1 KB is 1024 bytes). */
    static String size(long bytes) {
        if (bytes < 1024) {
            return bytes == 1 ? "1 byte" : bytes + " bytes";
        }
        String[] units = {"KB", "MB", "GB", "TB"};
        double value = bytes / 1024.0;
        int unit = 0;
        // 1023.7 KB would print as "1024 KB", so it counts as the next unit already.
        while (value >= 1023.5 && unit < units.length - 1) {
            value /= 1024;
            unit++;
        }
        // One decimal for small numbers (9.5 MB), none once it would only be noise (34 MB).
        return String.format(Locale.ROOT, value < 9.95 ? "%.1f %s" : "%.0f %s", value, units[unit]);
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof FileDetails)) {
            return false;
        }
        FileDetails that = (FileDetails) other;
        return folder == that.folder && size == that.size && modifiedMillis == that.modifiedMillis;
    }

    @Override
    public int hashCode() {
        return Objects.hash(folder, size, modifiedMillis);
    }
}
