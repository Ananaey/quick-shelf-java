package quickshelf;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static quickshelf.TestRunner.check;
import static quickshelf.TestRunner.equal;

public class SettingsTest {
    public static void main(String[] args) throws IOException {
        Path dir = Files.createTempDirectory("settings-test");
        Path file = dir.resolve("nested").resolve("settings.properties");

        equal("a missing file means auto", "auto", Settings.load(file).themePreference());
        equal("in-memory settings start as auto", "auto", Settings.inMemory().themePreference());

        Settings settings = Settings.load(file);
        settings.setThemePreference("light");
        equal("a change is visible straight away", "light", settings.themePreference());
        check("nothing is written until save", !Files.exists(file));

        settings.save();
        check("save creates the folder and file", Files.exists(file));
        equal("a saved choice survives a reload", "light", Settings.load(file).themePreference());
        check("no temp file left behind", !Files.exists(file.resolveSibling("settings.properties.tmp")));

        settings.setThemePreference("dark");
        settings.save();
        equal("saving again overwrites", "dark", Settings.load(file).themePreference());

        settings.setThemePreference("  LIGHT ");
        equal("case and spaces are ignored", "light", settings.themePreference());
        settings.setThemePreference("neon");
        equal("an unknown choice becomes auto", "auto", settings.themePreference());
        settings.setThemePreference(null);
        equal("null becomes auto", "auto", settings.themePreference());

        Files.write(file, "theme=purple\n".getBytes(StandardCharsets.UTF_8));
        equal("a bad value in the file means auto", "auto", Settings.load(file).themePreference());
        Files.write(file, "# just a comment\nother=1\n".getBytes(StandardCharsets.UTF_8));
        equal("a file without the key means auto", "auto", Settings.load(file).themePreference());
        Files.write(file, "theme=dar\\uZZZZ\n".getBytes(StandardCharsets.UTF_8));
        equal("a damaged file means auto", "auto", Settings.load(file).themePreference());
        Files.write(file, new byte[] {(byte) 0xC3, (byte) 0x28, (byte) 0xFF});
        equal("a file that is not text means auto", "auto", Settings.load(file).themePreference());

        Settings memory = Settings.inMemory();
        memory.setThemePreference("dark");
        memory.save(); // must do nothing, and not fail
        equal("in-memory settings keep the value", "dark", memory.themePreference());

        // ---- panel width ----
        Path widthFile = dir.resolve("width").resolve("settings.properties");
        Settings w = Settings.load(widthFile);
        equal("the default width", 320, w.panelWidth());
        w.setPanelWidth(450);
        equal("a chosen width", 450, w.panelWidth());
        w.setPanelWidth(10);
        equal("too narrow is raised to the minimum", 240, w.panelWidth());
        w.setPanelWidth(99999);
        equal("too wide is cut to the maximum", 640, w.panelWidth());
        w.setPanelWidth(410);
        w.setThemePreference("light");
        w.save();
        Settings again = Settings.load(widthFile);
        equal("the width survives a reload", 410, again.panelWidth());
        equal("and the theme next to it", "light", again.themePreference());
        again.setPanelWidth(500);
        again.save();
        equal("changing the width keeps the theme", "light", Settings.load(widthFile).themePreference());

        Files.write(widthFile, "width=banana\ntheme=dark\n".getBytes(StandardCharsets.UTF_8));
        equal("text that is not a number means the default", 320, Settings.load(widthFile).panelWidth());
        equal("and does not disturb the theme", "dark", Settings.load(widthFile).themePreference());
        Files.write(widthFile, "width=  520  \n".getBytes(StandardCharsets.UTF_8));
        equal("spaces around the number are fine", 520, Settings.load(widthFile).panelWidth());
        Files.write(widthFile, "width=-40\n".getBytes(StandardCharsets.UTF_8));
        equal("a negative number is raised to the minimum", 240, Settings.load(widthFile).panelWidth());
        Files.write(widthFile, "width=12345678901234567890\n".getBytes(StandardCharsets.UTF_8));
        equal("a number too big to read means the default", 320, Settings.load(widthFile).panelWidth());
        Files.write(widthFile, "width=\n".getBytes(StandardCharsets.UTF_8));
        equal("an empty value means the default", 320, Settings.load(widthFile).panelWidth());
        Settings memoryWidth = Settings.inMemory();
        memoryWidth.setPanelWidth(480);
        memoryWidth.save();
        equal("in-memory settings keep the width without writing", 480, memoryWidth.panelWidth());

        equal("default file name", "settings.properties", Settings.defaultPath().getFileName().toString());
        equal("it sits next to the shelf file", ShelfStorage.defaultPath().getParent(), Settings.defaultPath().getParent());

        // ---- close after opening ----
        java.nio.file.Path closeFile = java.nio.file.Files.createTempDirectory("qs-close").resolve("settings.properties");
        Settings fresh = Settings.load(closeFile);
        TestRunner.check("close after opening is off to begin with", !fresh.closeAfterOpening());
        fresh.setCloseAfterOpening(true);
        fresh.save();
        TestRunner.check("turning it on is remembered", Settings.load(closeFile).closeAfterOpening());
        fresh.setCloseAfterOpening(false);
        fresh.save();
        TestRunner.check("and so is turning it off", !Settings.load(closeFile).closeAfterOpening());
        java.nio.file.Files.writeString(closeFile, "closeAfterOpening=maybe\n");
        TestRunner.check("nonsense counts as off", !Settings.load(closeFile).closeAfterOpening());
        java.nio.file.Files.writeString(closeFile, "closeAfterOpening= TRUE \n");
        TestRunner.check("case and spaces do not matter", Settings.load(closeFile).closeAfterOpening());

        TestRunner.finish();
    }
}
