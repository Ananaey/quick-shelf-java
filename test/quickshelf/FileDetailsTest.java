package quickshelf;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.ZoneOffset;

import static quickshelf.TestRunner.check;
import static quickshelf.TestRunner.equal;

public class FileDetailsTest {
    public static void main(String[] args) throws IOException {
        // ---- sizes ----
        equal("empty", "0 bytes", FileDetails.size(0));
        equal("one byte is singular", "1 byte", FileDetails.size(1));
        equal("under a kilobyte", "1023 bytes", FileDetails.size(1023));
        equal("exactly a kilobyte", "1.0 KB", FileDetails.size(1024));
        equal("one and a half", "1.5 KB", FileDetails.size(1536));
        equal("no decimal from ten up", "34 KB", FileDetails.size(34 * 1024));
        equal("just under ten never prints as 10.0", "10 KB", FileDetails.size(10_200));
        equal("almost a megabyte rolls over", "1.0 MB", FileDetails.size(1024 * 1024 - 1));
        equal("megabytes", "5.6 MB", FileDetails.size(5_872_026));
        equal("gigabytes", "2.0 GB", FileDetails.size(2L * 1024 * 1024 * 1024));
        equal("terabytes", "3.0 TB", FileDetails.size(3L * 1024 * 1024 * 1024 * 1024));
        equal("beyond terabytes stays in TB", "5120 TB", FileDetails.size(5L * 1024 * 1024 * 1024 * 1024 * 1024));

        // ---- the one-line description ----
        long when = Instant.parse("2026-12-05T14:03:59Z").toEpochMilli();
        FileDetails file = new FileDetails(false, 1536, when);
        equal("a file", "PDF file, 1.5 KB, changed 5 Dec 2026, 14:03", file.describe(Path.of("a", "report.pdf"), ZoneOffset.UTC));
        equal("the time is shown in the given zone", "PDF file, 1.5 KB, changed 5 Dec 2026, 19:33",
                file.describe(Path.of("report.pdf"), ZoneOffset.ofHoursMinutes(5, 30)));
        check("only the last extension counts", file.describe(Path.of("backup.tar.gz"), ZoneOffset.UTC).startsWith("GZ file,"));
        check("no extension", file.describe(Path.of("Makefile"), ZoneOffset.UTC).startsWith("File,"));
        check("a leading dot is not an extension", file.describe(Path.of(".gitignore"), ZoneOffset.UTC).startsWith("File,"));
        check("a trailing dot is not either", file.describe(Path.of("odd."), ZoneOffset.UTC).startsWith("File,"));
        check("a long tail after a dot is just part of the name",
                file.describe(Path.of("notes.from the meeting"), ZoneOffset.UTC).startsWith("File,"));
        equal("a folder shows no size", "Folder, changed 5 Dec 2026, 14:03",
                new FileDetails(true, 4096, when).describe(Path.of("work.old"), ZoneOffset.UTC));

        // ---- reading the real file system ----
        Path dir = Files.createTempDirectory("file-details-test");
        Path real = Files.write(dir.resolve("real.bin"), new byte[2000]);
        Files.setLastModifiedTime(real, FileTime.fromMillis(when));
        FileDetails read = FileDetails.read(real);
        check("a file is not a folder", !read.folder);
        equal("its size", 2000L, read.size);
        equal("its time", "BIN file, 2.0 KB, changed 5 Dec 2026, 14:03", read.describe(real, ZoneOffset.UTC));
        check("a folder is a folder", FileDetails.read(dir).folder);
        equal("the same file reads as equal (so nothing is announced twice)", read, FileDetails.read(real));
        check("and a changed one does not", !read.equals(new FileDetails(false, 2001, read.modifiedMillis)));
        boolean threw = false;
        try {
            FileDetails.read(dir.resolve("nothing"));
        } catch (IOException e) {
            threw = true;
        }
        check("a missing file cannot be read", threw);

        TestRunner.finish();
    }
}
