package quickshelf;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static quickshelf.TestRunner.check;
import static quickshelf.TestRunner.equal;

/** Uses the real list and drop handler, but never opens a window, so it runs without a display. */
public class ShelfViewTest {
    /** Waits for something that happens on another thread. */
    private static boolean waitFor(java.util.function.BooleanSupplier condition, long millis) throws InterruptedException {
        long deadline = System.currentTimeMillis() + millis;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(20);
        }
        return condition.getAsBoolean();
    }

    /** The text of each menu entry, with " (off)" after the ones that are greyed out. */
    private static List<String> menuLabels(javax.swing.JPopupMenu menu) {
        List<String> labels = new ArrayList<>();
        for (java.awt.Component part : menu.getComponents()) {
            if (part instanceof javax.swing.JMenuItem) {
                javax.swing.JMenuItem entry = (javax.swing.JMenuItem) part;
                labels.add(entry.getText() + (entry.isEnabled() ? "" : " (off)"));
            }
        }
        return labels;
    }

    /** Clicks the menu entry with exactly this text. */
    private static void clickMenuItem(javax.swing.JPopupMenu menu, String text) {
        for (java.awt.Component part : menu.getComponents()) {
            if (part instanceof javax.swing.JMenuItem && ((javax.swing.JMenuItem) part).getText().equals(text)) {
                ((javax.swing.JMenuItem) part).doClick(0);
                return;
            }
        }
        throw new IllegalStateException("no menu entry called " + text);
    }

    /** Paints the list off screen and looks for any pixel that differs from the corner. */
    private static boolean paintsSomething(ShelfView view) {
        java.awt.image.BufferedImage picture = render(view, 300, 200);
        int background = picture.getRGB(0, 0);
        for (int y = 0; y < picture.getHeight(); y++) {
            for (int x = 0; x < picture.getWidth(); x++) {
                if (picture.getRGB(x, y) != background) {
                    return true;
                }
            }
        }
        return false;
    }

    private static java.awt.image.BufferedImage render(ShelfView view, int width, int height) {
        view.setSize(width, height);
        view.doLayout();
        view.getViewport().doLayout();
        java.awt.image.BufferedImage picture =
                new java.awt.image.BufferedImage(width, height, java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = picture.createGraphics();
        view.keyTarget().paint(g);
        g.dispose();
        return picture;
    }

    private static List<String> names(ShelfView view) {
        return names(view.items());
    }

    private static List<String> names(List<ShelfItem> items) {
        List<String> result = new ArrayList<>();
        items.forEach(item -> result.add(item.getName()));
        return result;
    }

    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("shelf-view-test");
        File a = Files.createFile(dir.resolve("alpha.txt")).toFile();
        File b = Files.createFile(dir.resolve("beta.txt")).toFile();
        File folder = Files.createDirectory(dir.resolve("docs")).toFile();
        File missing = dir.resolve("gone.txt").toFile();

        Path store = dir.resolve("store").resolve("shelf.txt");
        ShelfView view = new ShelfView(store);
        equal("starts empty", 0, view.items().size());

        equal("first drop adds three", 3, view.addFiles(Arrays.asList(a, b, folder)));
        equal("items keep drop order", List.of("alpha.txt", "beta.txt", "docs"), names(view));

        equal("dropping the same files again adds none", 0, view.addFiles(Arrays.asList(a, b)));
        equal("missing files are ignored", 0, view.addFiles(List.of(missing)));
        equal("null entries are ignored", 0, view.addFiles(Arrays.asList((File) null)));
        equal("list unchanged by rejected drops", 3, view.items().size());

        File c = Files.createFile(dir.resolve("gamma.txt")).toFile();
        equal("a mixed drop adds only the new file", 1, view.addFiles(Arrays.asList(a, c, missing)));
        equal("four items now", 4, view.items().size());
        equal("new item goes to the end", "gamma.txt", names(view).get(3));

        check("folder is recognised", view.items().get(2).isDirectory());

        check("drop works on the whole view, not only the rows",
                view.getTransferHandler() != null
                        && view.getViewport().getTransferHandler() != null
                        && view.getViewport().getView() instanceof javax.swing.JComponent
                        && ((javax.swing.JComponent) view.getViewport().getView()).getTransferHandler() != null);

        // ---- open, move, remove ----
        List<File> launched = new ArrayList<>();
        view.setOpener(new PathOpener(launched::add));

        check("open at a valid row", view.openAt(0));
        equal("opened the first item", a.toPath().toAbsolutePath().normalize(), launched.get(0).toPath());
        check("open at a bad row is false", !view.openAt(99) && !view.openAt(-1));

        Files.delete(c.toPath());
        check("opening a deleted file returns false", !view.openAt(3));
        equal("deleted file never launched", 1, launched.size());
        equal("deleted file stays on the shelf", 4, view.items().size());

        // order is now alpha, beta, docs, gamma
        equal("move down returns the new index", 1, view.moveItem(0, 1));
        equal("order after move down", List.of("beta.txt", "alpha.txt", "docs", "gamma.txt"), names(view));
        equal("move up returns the new index", 0, view.moveItem(1, -1));
        equal("order after move up", List.of("alpha.txt", "beta.txt", "docs", "gamma.txt"), names(view));
        equal("first item cannot move up", 0, view.moveItem(0, -1));
        equal("last item cannot move down", 3, view.moveItem(3, 1));
        equal("bad index is left alone", 99, view.moveItem(99, 1));
        equal("order unchanged by no-op moves", List.of("alpha.txt", "beta.txt", "docs", "gamma.txt"), names(view));

        check("remove a middle item", view.removeAt(1));
        equal("order after remove", List.of("alpha.txt", "docs", "gamma.txt"), names(view));
        check("remove at a bad index is false", !view.removeAt(9) && !view.removeAt(-1));
        check("remove the rest", view.removeAt(0) && view.removeAt(0) && view.removeAt(0));
        equal("shelf is empty again", 0, view.items().size());
        check("removing from an empty shelf is false", !view.removeAt(0));
        equal("a removed file can be added again", 1, view.addFiles(List.of(a)));

        // ---- saving between runs: a second view on the same file is a "restart" ----
        File d = Files.createFile(dir.resolve("delta.txt")).toFile();
        File e = Files.createFile(dir.resolve("epsilon.txt")).toFile();
        view.addFiles(Arrays.asList(d, e));
        view.moveItem(2, -1); // alpha, epsilon, delta
        equal("order before restart", List.of("alpha.txt", "epsilon.txt", "delta.txt"), names(view));

        ShelfView restarted = new ShelfView(store);
        equal("a restart restores the same items in the same order",
                List.of("alpha.txt", "epsilon.txt", "delta.txt"), names(restarted));

        restarted.removeAt(1);
        equal("a removal is saved", List.of("alpha.txt", "delta.txt"), names(new ShelfView(store)));

        Files.delete(d.toPath());
        ShelfView afterDelete = new ShelfView(store);
        equal("a file deleted while closed stays listed", List.of("alpha.txt", "delta.txt"), names(afterDelete));
        check("and shows as missing", !afterDelete.items().get(1).exists());

        equal("a drop with only duplicates saves nothing new", 0, afterDelete.addFiles(List.of(a)));
        equal("no duplicate rows after reload", 2, new ShelfView(store).items().size());

        ShelfView unsaved = new ShelfView(dir.resolve("never-saved").resolve("shelf.txt"));
        equal("a fresh location starts empty", 0, unsaved.items().size());

        // ---- search ----
        Path store2 = dir.resolve("search-store").resolve("shelf.txt");
        ShelfView s = new ShelfView(store2);
        File finalReport = Files.createFile(dir.resolve("report-final.txt")).toFile();
        File budget = Files.createFile(dir.resolve("budget.txt")).toFile();
        File draftReport = Files.createFile(dir.resolve("report-draft.txt")).toFile();
        s.addFiles(Arrays.asList(finalReport, budget, draftReport));
        equal("no search shows everything", 3, s.visibleItems().size());

        s.setQuery("report");
        equal("search keeps only matches", 2, s.visibleItems().size());
        equal("search keeps their order", "report-final.txt", s.visibleItems().get(0).getName());
        equal("search never changes the full shelf", 3, s.items().size());
        equal("search never changes what is saved", 3, new ShelfView(store2).items().size());
        check("searching is reported", s.isSearching());

        s.setQuery("zzz");
        equal("a search with no matches shows nothing", 0, s.visibleItems().size());
        check("actions on an empty result are safe", !s.openAt(0) && !s.removeAt(0) && s.moveItem(0, 1) == 0);
        s.setQuery("   ");
        equal("a blank search shows everything again", 3, s.visibleItems().size());
        check("a blank search is not searching", !s.isSearching());
        s.setQuery(null);
        equal("a null search is treated as blank", 3, s.visibleItems().size());

        s.setQuery("draft");
        equal("one match", List.of("report-draft.txt"), names(s.visibleItems()));
        equal("moving is blocked while searching", 0, s.moveItem(0, 1));
        equal("blocked move changes nothing", List.of("report-final.txt", "budget.txt", "report-draft.txt"),
                names(s.items()));

        List<File> opened2 = new ArrayList<>();
        s.setOpener(new PathOpener(opened2::add));
        check("open acts on the displayed row", s.openAt(0));
        equal("it opened the matching file, not the first on the shelf",
                draftReport.toPath().toAbsolutePath().normalize(), opened2.get(0).toPath());

        check("remove acts on the displayed row", s.removeAt(0));
        equal("the right item was removed", List.of("report-final.txt", "budget.txt"), names(s.items()));
        equal("the removal is saved", 2, new ShelfView(store2).items().size());
        equal("the search still applies after a removal", 0, s.visibleItems().size());

        s.setQuery("budget");
        File extra = Files.createFile(dir.resolve("extra.txt")).toFile();
        equal("a drop while searching still adds", 1, s.addFiles(List.of(extra)));
        equal("the new item is on the shelf", 3, s.items().size());
        equal("but is hidden because it does not match", List.of("budget.txt"), names(s.visibleItems()));
        s.setQuery("");
        equal("clearing the search reveals it", 3, s.visibleItems().size());

        // moving works again once the search is cleared
        equal("move works when not searching", 1, s.moveItem(0, 1));
        equal("order after the move", List.of("budget.txt", "report-final.txt", "extra.txt"), names(s.items()));

        s.setTheme(Theme.LIGHT);
        s.setTheme(Theme.DARK);
        equal("switching theme keeps the items", 3, s.items().size());

        // ---- pinning ----  (shelf is now: budget, report-final, extra)
        Path store3 = dir.resolve("pin-store").resolve("shelf.txt");
        ShelfView p = new ShelfView(store3);
        File one = Files.createFile(dir.resolve("one.txt")).toFile();
        File two = Files.createFile(dir.resolve("two.txt")).toFile();
        File three = Files.createFile(dir.resolve("three.txt")).toFile();
        File four = Files.createFile(dir.resolve("four.txt")).toFile();
        p.addFiles(Arrays.asList(one, two, three, four));
        equal("nothing is pinned at first", List.of("one.txt", "two.txt", "three.txt", "four.txt"), names(p));
        check("row 2 is not pinned", !p.isPinnedAt(2));

        check("pinning works", p.togglePinAt(2));
        equal("a pinned item goes to the top", List.of("three.txt", "one.txt", "two.txt", "four.txt"), names(p));
        check("it is pinned", p.isPinnedAt(0));
        check("the others are not", !p.isPinnedAt(1) && !p.isPinnedAt(3));

        check("pin a second one", p.togglePinAt(3));
        equal("the second pin goes after the first",
                List.of("three.txt", "four.txt", "one.txt", "two.txt"), names(p));

        equal("a pinned item cannot move down past the pinned group", 1, p.moveItem(1, 1));
        equal("a pinned item can move up inside its group", 0, p.moveItem(1, -1));
        equal("the order after moving", List.of("four.txt", "three.txt", "one.txt", "two.txt"), names(p));
        equal("an unpinned item cannot move up into the pinned group", 2, p.moveItem(2, -1));
        equal("an unpinned item can move down inside its group", 3, p.moveItem(2, 1));
        equal("the order after that", List.of("four.txt", "three.txt", "two.txt", "one.txt"), names(p));

        equal("pins are saved: a restart keeps the pinned items first and in order",
                List.of("four.txt", "three.txt", "two.txt", "one.txt"), names(new ShelfView(store3)));
        ShelfView reloaded = new ShelfView(store3);
        check("and still pinned after a restart", reloaded.isPinnedAt(0) && reloaded.isPinnedAt(1) && !reloaded.isPinnedAt(2));

        check("unpin the first pinned item", p.togglePinAt(0));
        equal("an unpinned item goes to the top of the unpinned group",
                List.of("three.txt", "four.txt", "two.txt", "one.txt"), names(p));
        check("and is no longer pinned", !p.isPinnedAt(1) && p.isPinnedAt(0));

        // pinning from a search result acts on the item that is displayed
        p.setQuery("one");
        equal("search shows one row", List.of("one.txt"), names(p.visibleItems()));
        check("pin the displayed row", p.togglePinAt(0));
        p.setQuery("");
        equal("the searched item was the one pinned", List.of("three.txt", "one.txt", "four.txt", "two.txt"), names(p));
        check("pin on a bad row is false", !p.togglePinAt(9) && !p.togglePinAt(-1) && !p.isPinnedAt(9));

        // a hand-edited file with a pinned item listed late is tidied on load
        Path store4 = dir.resolve("hand-edited").resolve("shelf.txt");
        Files.createDirectories(store4.getParent());
        Files.write(store4, ("# edited\n" + one + "\n[pinned] " + two + "\n" + three + "\n")
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        ShelfView tidy = new ShelfView(store4);
        equal("pinned items come first after loading", List.of("two.txt", "one.txt", "three.txt"), names(tidy));
        equal("an item removed while pinned is gone", true, tidy.removeAt(0));
        equal("the rest is intact", List.of("one.txt", "three.txt"), names(tidy));

        // ---- dragging out and copying the path ----
        ShelfView out = new ShelfView(dir.resolve("drag-store").resolve("shelf.txt"));
        File keep = Files.createFile(dir.resolve("keep.txt")).toFile();
        File vanish = Files.createFile(dir.resolve("vanish.txt")).toFile();
        out.addFiles(Arrays.asList(keep, vanish));

        equal("dragging out is switched on whenever there is a display",
                !java.awt.GraphicsEnvironment.isHeadless(), out.isDragEnabled());
        equal("dragging out only copies, it can never move a file", java.awt.dnd.DnDConstants.ACTION_COPY, ShelfView.DRAG_ACTIONS);

        java.awt.datatransfer.Transferable data = out.exportItemAt(0);
        check("a normal item can be dragged out", data != null);
        equal("it is handed over as a file list", true,
                data.isDataFlavorSupported(java.awt.datatransfer.DataFlavor.javaFileListFlavor));
        @SuppressWarnings("unchecked")
        List<File> handedOver = (List<File>) data.getTransferData(java.awt.datatransfer.DataFlavor.javaFileListFlavor);
        equal("exactly one file is handed over", 1, handedOver.size());
        equal("and it is the right one", keep.toPath().toAbsolutePath().normalize(), handedOver.get(0).toPath());

        check("a bad row cannot be dragged", out.exportItemAt(9) == null && out.exportItemAt(-1) == null);
        Files.delete(vanish.toPath());
        check("a file that no longer exists cannot be dragged", out.exportItemAt(1) == null);

        List<String> copied = new ArrayList<>();
        out.setClipboard(copied::add);
        check("copy path works", out.copyPathAt(0));
        equal("the full path is what gets copied",
                List.of(keep.toPath().toAbsolutePath().normalize().toString()), copied);
        check("copy path works for a file that is gone too", out.copyPathAt(1));
        equal("both were copied, one after the other", 2, copied.size());
        check("copy path on a bad row does nothing", !out.copyPathAt(9) && !out.copyPathAt(-1));
        equal("a bad row copied nothing", 2, copied.size());

        out.setQuery("keep");
        copied.clear();
        out.copyPathAt(0);
        check("copy path uses the displayed row while searching",
                copied.get(0).endsWith("keep.txt"));
        equal("a search that hides the other row also hides it from dragging", true, out.exportItemAt(1) == null);

        // ---- tidying up: sort, remove missing, undo ----
        Path tidyDir = Files.createDirectories(dir.resolve("tidy"));
        Path tidyStore = dir.resolve("tidy-store").resolve("shelf.txt");
        File t10 = Files.createFile(tidyDir.resolve("file10.txt")).toFile();
        File tFolder = Files.createDirectory(tidyDir.resolve("zdir")).toFile();
        File t2 = Files.createFile(tidyDir.resolve("file2.txt")).toFile();
        File tA = Files.createFile(tidyDir.resolve("a.txt")).toFile();
        ShelfView tidy2 = new ShelfView(tidyStore);

        equal("a menu on an empty shelf can only add, paste and import", List.of("Add files or folders...", "Paste from clipboard",
                "Sort A-Z (off)", "Folders first (off)", "No missing items (off)", "Undo (off)", "Export shelf... (off)", "Import shelf..."),
                menuLabels(tidy2.buildTidyMenu()));
        tidy2.addFiles(Arrays.asList(t10, tFolder, t2, tA));
        equal("added in this order", List.of("file10.txt", "zdir", "file2.txt", "a.txt"), names(tidy2));
        equal("the menu offers sorting once there is something to sort",
                List.of("Add files or folders...", "Paste from clipboard", "Sort A-Z", "Folders first", "No missing items (off)", "Undo (off)", "Export shelf...", "Import shelf..."),
                menuLabels(tidy2.buildTidyMenu()));

        check("sort A-Z changes the order", tidy2.sortByName());
        equal("numbers count by value and folders are sorted with the rest",
                List.of("a.txt", "file2.txt", "file10.txt", "zdir"), names(tidy2));
        equal("the new order was saved", List.of("a.txt", "file2.txt", "file10.txt", "zdir"),
                names(new ShelfView(tidyStore)));
        check("undo is now possible", tidy2.canUndo());
        check("and offered in the menu", menuLabels(tidy2.buildTidyMenu()).contains("Undo Sort A-Z"));
        check("sorting an already sorted shelf changes nothing", !tidy2.sortByName());
        check("and does not throw away the earlier undo", tidy2.canUndo());

        check("undo puts the old order back", tidy2.undo());
        equal("the original order is back", List.of("file10.txt", "zdir", "file2.txt", "a.txt"), names(tidy2));
        equal("and saved", List.of("file10.txt", "zdir", "file2.txt", "a.txt"), names(new ShelfView(tidyStore)));
        check("undo works once", !tidy2.canUndo() && !tidy2.undo());

        check("folders first", tidy2.sortFoldersFirst());
        equal("the folder moves up and the files follow A-Z",
                List.of("zdir", "a.txt", "file2.txt", "file10.txt"), names(tidy2));
        check("any other change makes the old undo stale", tidy2.canUndo());
        File tNew = Files.createFile(tidyDir.resolve("new.txt")).toFile();
        tidy2.addFiles(List.of(tNew));
        check("adding a file forgets the undo", !tidy2.canUndo());
        tidy2.sortByName();
        tidy2.togglePinAt(0); // pin a.txt
        check("so does pinning", !tidy2.canUndo());

        // pinned items stay on top when sorting
        tidy2.sortFoldersFirst();
        equal("pinned a.txt stays on top while the rest is sorted",
                List.of("a.txt", "zdir", "file2.txt", "file10.txt", "new.txt"), names(tidy2));
        check("and is still pinned", tidy2.isPinnedAt(0) && !tidy2.isPinnedAt(1));

        // missing items
        Files.delete(t10.toPath());
        Files.delete(tNew.toPath());
        // The count comes from the background lookups, never from asking the disk on the spot.
        check("the shelf notices two files are gone", waitFor(() -> tidy2.missingCount() == 2, 10000));
        check("the menu says how many", menuLabels(tidy2.buildTidyMenu()).contains("Remove 2 missing items"));
        equal("remove takes exactly those", 2, tidy2.removeMissing());
        equal("the rest is kept in order", List.of("a.txt", "zdir", "file2.txt"), names(tidy2));
        check("a clean-up can be undone", tidy2.canUndo());
        check("undo brings the missing items back", tidy2.undo());
        equal("they are back where they were", List.of("a.txt", "zdir", "file2.txt", "file10.txt", "new.txt"), names(tidy2));
        equal("removing again takes the same two", 2, tidy2.removeMissing());
        equal("and now nothing is missing", 0, tidy2.missingCount());
        equal("so a second clean-up removes nothing", 0, tidy2.removeMissing());
        check("the menu says there is nothing missing", menuLabels(tidy2.buildTidyMenu()).contains("No missing items (off)"));

        Files.delete(t2.toPath());
        check("a single missing item is not plural",
                waitFor(() -> menuLabels(tidy2.buildTidyMenu()).contains("Remove 1 missing item"), 10000));

        // clicking the menu entries runs the actions
        tidy2.undo(); // brings back file2, file10 and new, which are all missing by now
        equal("the shelf is back to five items", List.of("a.txt", "zdir", "file2.txt", "file10.txt", "new.txt"), names(tidy2));
        clickMenuItem(tidy2.buildTidyMenu(), "Sort A-Z");
        equal("clicking Sort A-Z in the menu sorts the shelf",
                List.of("a.txt", "file2.txt", "file10.txt", "new.txt", "zdir"), names(tidy2));
        check("and it can be undone", tidy2.canUndo());
        clickMenuItem(tidy2.buildTidyMenu(), "Undo Sort A-Z");
        equal("clicking Undo in the menu puts it back",
                List.of("a.txt", "zdir", "file2.txt", "file10.txt", "new.txt"), names(tidy2));
        check("and the undo is used up", !tidy2.canUndo());

        // while a search hides rows, none of it applies (three items are missing: file2, file10, new)
        check("all three are known to be gone", waitFor(() -> tidy2.missingCount() == 3, 10000));
        tidy2.setQuery("a.txt");
        check("sorting is off while searching", !tidy2.sortByName() && !tidy2.sortFoldersFirst());
        equal("so is removing missing items", 0, tidy2.removeMissing());
        equal("the menu says so (paste still works while searching)",
                List.of("Add files or folders...", "Paste from clipboard", "Sort A-Z (off)", "Folders first (off)", "Remove 3 missing items (off)", "Undo (off)", "Export shelf...", "Import shelf..."),
                menuLabels(tidy2.buildTidyMenu()));
        tidy2.setQuery("");

        // a one-item shelf has nothing to sort
        ShelfView single = new ShelfView(dir.resolve("single-store").resolve("shelf.txt"));
        single.addFiles(List.of(tA));
        check("one item cannot be sorted", menuLabels(single.buildTidyMenu()).contains("Sort A-Z (off)"));

        // ---- a file on a dead drive must never freeze the list ----
        Path slowDir = Files.createDirectories(dir.resolve("slow"));
        File slowFile = Files.createFile(slowDir.resolve("on-a-dead-drive.txt")).toFile();
        ShelfView slowView = new ShelfView(dir.resolve("slow-store").resolve("shelf.txt"));
        java.util.concurrent.CountDownLatch gate = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger statusLookups = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger iconLookups = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger repaints = new java.util.concurrent.atomic.AtomicInteger();
        AsyncCache<Path, Boolean> stuckStatus = new AsyncCache<>(path -> {
            statusLookups.incrementAndGet();
            gate.await(); // the drive does not answer until the gate opens
            return !Files.exists(path);
        }, Boolean.FALSE, System::currentTimeMillis, 3000, repaints::incrementAndGet);
        AsyncCache<Path, javax.swing.Icon> stuckIcons = new AsyncCache<>(path -> {
            iconLookups.incrementAndGet();
            gate.await();
            return null;
        }, new javax.swing.ImageIcon(), System::currentTimeMillis, 0, () -> { });
        slowView.setLookups(stuckStatus, stuckIcons);
        java.util.concurrent.atomic.AtomicInteger detailLookups = new java.util.concurrent.atomic.AtomicInteger();
        slowView.setDetailsLookup(new AsyncCache<>(path -> {
            detailLookups.incrementAndGet();
            gate.await();
            return FileDetails.read(path);
        }, FileDetails.UNKNOWN, System::currentTimeMillis, 3000, () -> { }));
        slowView.addFiles(List.of(slowFile));

        check("adding a file starts the lookups at once, without any painting",
                waitFor(() -> statusLookups.get() == 1 && iconLookups.get() == 1 && detailLookups.get() == 1, 5000));
        String plainPath = slowFile.toPath().toAbsolutePath().normalize().toString();
        long t0 = System.nanoTime();
        String whileStuck = slowView.tooltipAt(0);
        boolean missingWhileStuck = slowView.isMissingAt(0);
        long stuckMillis = (System.nanoTime() - t0) / 1_000_000;
        // A blocked read would wait for the gate, which stays shut until later, so a generous limit still tells them apart.
        check("the tooltip does not wait for the dead drive (" + stuckMillis + " ms)", stuckMillis < 3000);
        equal("until it answers, the row looks normal", plainPath, whileStuck);
        check("and is not shown as missing", !missingWhileStuck);
        long t1 = System.nanoTime();
        for (int i = 0; i < 2000; i++) {
            slowView.tooltipAt(0);
            slowView.isMissingAt(0);
        }
        long manyMillis = (System.nanoTime() - t1) / 1_000_000;
        check("2000 more reads while it is stuck are still instant (" + manyMillis + " ms)", manyMillis < 5000);
        equal("and start no extra lookups", 1, statusLookups.get());

        Files.delete(slowFile.toPath()); // the file is really gone by the time the drive answers
        gate.countDown();
        check("when the drive finally answers, the row shows as missing", waitFor(() -> slowView.isMissingAt(0), 5000));
        check("with the usual tooltip", slowView.tooltipAt(0).endsWith("(not found)"));
        // the value is visible a moment before the repaint is requested, so wait for that too
        check("and a repaint was requested", waitFor(() -> repaints.get() >= 1, 5000));

        // the real lookups: a file that disappears is noticed within a few seconds
        File realFile = Files.createFile(slowDir.resolve("real.txt")).toFile();
        ShelfView realView = new ShelfView(dir.resolve("real-store").resolve("shelf.txt"));
        realView.addFiles(List.of(realFile));
        check("a file that exists is not shown as missing", !realView.isMissingAt(0));
        Files.delete(realFile.toPath());
        check("once it is deleted the shelf notices on its own", waitFor(() -> realView.isMissingAt(0), 10000));
        check("and the tooltip says so", realView.tooltipAt(0).endsWith("(not found)"));

        // a saved item whose file is already gone is shown as missing without anyone looking at it
        File gone = Files.createFile(slowDir.resolve("gone-before-start.txt")).toFile();
        Path goneStore = dir.resolve("gone-store").resolve("shelf.txt");
        new ShelfView(goneStore).addFiles(List.of(gone));
        Files.delete(gone.toPath());
        ShelfView afterRestart = new ShelfView(goneStore);
        check("on start the lookups begin by themselves and find it missing", waitFor(() -> afterRestart.isMissingAt(0), 5000));
        check("bad rows give nothing", afterRestart.tooltipAt(9) == null && !afterRestart.isMissingAt(-1));

        // ---- pasting from the clipboard (a stand-in clipboard: the real one is never touched) ----
        Path pasteDir = Files.createDirectories(dir.resolve("paste"));
        File pa = Files.createFile(pasteDir.resolve("copied in explorer.txt")).toFile();
        File pb = Files.createFile(pasteDir.resolve("second.txt")).toFile();
        File pc = Files.createFile(pasteDir.resolve("as text.txt")).toFile();
        Path pasteStore = dir.resolve("paste-store").resolve("shelf.txt");
        ShelfView pv = new ShelfView(pasteStore);
        java.util.concurrent.atomic.AtomicReference<java.awt.datatransfer.Transferable> fakeClipboard =
                new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicInteger clipboardReads = new java.util.concurrent.atomic.AtomicInteger();
        pv.setClipboardSource(() -> {
            clipboardReads.incrementAndGet();
            return fakeClipboard.get();
        });

        pv.buildTidyMenu();
        equal("showing the menu does not read the clipboard", 0, clipboardReads.get());
        equal("an empty clipboard pastes nothing", 0, pv.pasteFromClipboard());
        equal("it was read once, when pasting", 1, clipboardReads.get());

        fakeClipboard.set(new FileTransferable(pa, pb));
        equal("files copied in Explorer are pasted", 2, pv.pasteFromClipboard());
        equal("in the order they were copied", List.of("copied in explorer.txt", "second.txt"), names(pv));
        equal("pasting the same files again adds nothing", 0, pv.pasteFromClipboard());
        equal("and they were saved", 2, new ShelfView(pasteStore).items().size());

        Path missingPath = pasteDir.resolve("never existed.txt");
        fakeClipboard.set(new java.awt.datatransfer.StringSelection(
                "\"" + pc.getAbsolutePath() + "\"\r\n\"" + missingPath + "\"\r\nsome words\r\n\r\n"));
        equal("Copy-as-path text pastes the paths that exist", 1, pv.pasteFromClipboard());
        equal("so only the real file was added", "as text.txt", names(pv).get(2));
        fakeClipboard.set(new java.awt.datatransfer.StringSelection("just a sentence, no paths"));
        equal("text without paths pastes nothing", 0, pv.pasteFromClipboard());
        equal("and the shelf is unchanged", 3, pv.items().size());

        // the keyboard and the menu both reach it
        javax.swing.Action ctrlV = pv.boundAction(java.awt.event.KeyEvent.VK_V, java.awt.event.InputEvent.CTRL_DOWN_MASK);
        check("Ctrl+V is bound in the list", ctrlV != null);
        check("plain V is not", pv.boundAction(java.awt.event.KeyEvent.VK_V) == null);
        File pd = Files.createFile(pasteDir.resolve("by keyboard.txt")).toFile();
        fakeClipboard.set(new FileTransferable(pd));
        ctrlV.actionPerformed(null);
        check("Ctrl+V pastes", names(pv).contains("by keyboard.txt"));
        File pe = Files.createFile(pasteDir.resolve("by menu.txt")).toFile();
        fakeClipboard.set(new FileTransferable(pe));
        clickMenuItem(pv.buildTidyMenu(), "Paste from clipboard");
        check("the menu entry pastes", names(pv).contains("by menu.txt"));

        // pasting while a search is active still adds, even if the new item is hidden by the search
        pv.setQuery("second");
        File pf = Files.createFile(pasteDir.resolve("hidden by search.txt")).toFile();
        fakeClipboard.set(new FileTransferable(pf));
        equal("a paste while searching still adds", 1, pv.pasteFromClipboard());
        equal("the search still shows only its match", List.of("second.txt"), names(pv.visibleItems()));
        pv.setQuery("");
        check("the pasted item is there once the search is cleared", names(pv).contains("hidden by search.txt"));
        check("a paste forgets an old tidy-up undo", !pv.canUndo());

        // a clipboard that is busy (another program holds it) is simply empty
        pv.setClipboardSource(() -> {
            throw new IllegalStateException("clipboard is in use");
        });
        boolean crashed = false;
        try {
            pv.pasteFromClipboard();
        } catch (RuntimeException problem) {
            crashed = true;
        }
        check("a clipboard that cannot be read does not crash", !crashed);

        // ---- renaming (a display name; the file itself is never touched) ----
        Path renameDir = Files.createDirectories(dir.resolve("rename"));
        File r1 = Files.createFile(renameDir.resolve("Q3_final_v7.xlsx")).toFile();
        File r2 = Files.createFile(renameDir.resolve("holiday.jpg")).toFile();
        File r3 = Files.createFile(renameDir.resolve("notes.txt")).toFile();
        Path renameStore = dir.resolve("rename-store").resolve("shelf.txt");
        ShelfView rv = new ShelfView(renameStore);
        rv.addFiles(Arrays.asList(r1, r2, r3));

        equal("at first rows show the file name", "Q3_final_v7.xlsx", rv.displayNameAt(0));
        check("a display name can be set", rv.setLabelAt(0, "Budget"));
        equal("the row shows it", "Budget", rv.displayNameAt(0));
        equal("the real file name is unchanged", "Q3_final_v7.xlsx", rv.items().get(0).getName());
        check("the file on disk is untouched", Files.exists(renameDir.resolve("Q3_final_v7.xlsx")));
        check("the same name again is not a change", !rv.setLabelAt(0, "Budget"));
        equal("the name is saved", "Budget", new ShelfView(renameStore).displayNameAt(0));
        equal("it comes back in the right row, with the right file", "Q3_final_v7.xlsx",
                new ShelfView(renameStore).items().get(0).getName());

        rv.setQuery("budget");
        equal("search finds it by its display name", 1, rv.visibleItems().size());
        rv.setQuery("q3_final");
        equal("and by its real file name", 1, rv.visibleItems().size());
        rv.setQuery("holiday");
        equal("other items are found as before", List.of("holiday.jpg"), names(rv.visibleItems()));
        rv.setQuery("");

        check("an empty name goes back to the file name", rv.setLabelAt(0, ""));
        equal("the row shows the file name again", "Q3_final_v7.xlsx", rv.displayNameAt(0));
        check("and nothing is left in the save file", new ShelfView(renameStore).items().get(0).getLabel().isEmpty());
        rv.setLabelAt(0, "Budget");

        // the question: it offers the current name, and cancelling changes nothing
        List<String> asked = new ArrayList<>();
        rv.setNamePrompt(current -> {
            asked.add(current);
            return "Holiday pics";
        });
        check("Rename asks, then applies the answer", rv.renameAt(1));
        equal("it offered the file name when there was no display name", "holiday.jpg", asked.get(0));
        equal("and the answer is shown", "Holiday pics", rv.displayNameAt(1));
        rv.setNamePrompt(current -> {
            asked.add(current);
            return null;
        });
        check("cancelling changes nothing", !rv.renameAt(1));
        equal("the name stays", "Holiday pics", rv.displayNameAt(1));
        equal("it offered the display name the second time", "Holiday pics", asked.get(1));
        rv.setNamePrompt(current -> "   ");
        check("an answer of only spaces clears the name", rv.renameAt(1));
        equal("back to the file name", "holiday.jpg", rv.displayNameAt(1));
        rv.setNamePrompt(current -> "x".repeat(300));
        rv.renameAt(1);
        equal("a very long answer is cut", ShelfItem.MAX_LABEL, rv.displayNameAt(1).length());
        rv.setNamePrompt(current -> "two\nlines\tand tab");
        rv.renameAt(1);
        equal("line breaks and tabs are tidied away", "two lines and tab", rv.displayNameAt(1));
        equal("so the save file still has one line per item", 3 + 1,
                Files.readAllLines(renameStore).size()); // the header comment plus three items
        equal("and it loads back the same", "two lines and tab", new ShelfView(renameStore).displayNameAt(1));
        check("bad rows are refused", !rv.renameAt(9) && !rv.renameAt(-1) && !rv.setLabelAt(9, "x")
                && !rv.setLabelAt(-1, "x") && rv.displayNameAt(9) == null && rv.displayNameAt(-1) == null);

        // F2 is bound to renaming the selected item. (The real key press is tested in the window
        // test; a key event sent to a list that is not on screen is dropped by Java's focus manager.)
        javax.swing.Action f2 = rv.boundAction(java.awt.event.KeyEvent.VK_F2);
        check("F2 is bound to an action", f2 != null);
        rv.setNamePrompt(current -> "Notes");
        rv.selectRows(2);
        f2.actionPerformed(null);
        equal("F2 renames the selected item", "Notes", rv.displayNameAt(2));
        rv.setNamePrompt(current -> "Everything");
        rv.selectRows(0, 1);
        f2.actionPerformed(null);
        check("F2 with several selected renames nothing", rv.displayNameAt(0).equals("Budget")
                && rv.displayNameAt(1).equals("two lines and tab"));
        check("renameSelected agrees", !rv.renameSelected());
        rv.clearSelectionForTest();
        check("F2 with nothing selected renames nothing", !rv.renameSelected());

        // names go along with pinning, sorting and undo
        rv.setLabelAt(0, "Zulu");   // so the names are NOT in A-Z order and a sort has work to do
        rv.setLabelAt(1, "Budget");
        rv.selectRows(2);
        rv.togglePinSelected(); // Notes is pinned and goes to the top
        equal("a pinned item keeps its name", "Notes", rv.displayNameAt(0));
        equal("before sorting", List.of("Notes", "Zulu", "Budget"),
                List.of(rv.displayNameAt(0), rv.displayNameAt(1), rv.displayNameAt(2)));
        check("sort A-Z changes the order", rv.sortByName());
        equal("sorted by the names shown, pinned first", List.of("Notes", "Budget", "Zulu"),
                List.of(rv.displayNameAt(0), rv.displayNameAt(1), rv.displayNameAt(2)));
        check("undo", rv.undo());
        equal("undo brings back the order with every name", List.of("Notes", "Zulu", "Budget"),
                List.of(rv.displayNameAt(0), rv.displayNameAt(1), rv.displayNameAt(2)));
        ShelfView restarted2 = new ShelfView(renameStore);
        equal("a restart keeps names and pins together", List.of("Notes", "Zulu", "Budget"),
                List.of(restarted2.displayNameAt(0), restarted2.displayNameAt(1), restarted2.displayNameAt(2)));
        check("and the pin", restarted2.isPinnedAt(0) && !restarted2.isPinnedAt(1));
        check("a used-up undo is gone", !rv.canUndo());
        check("sort A-Z again", rv.sortByName());
        check("so a tidy-up can be undone", rv.canUndo());
        rv.setLabelAt(1, "Brand new");
        check("but renaming afterwards makes that undo stale", !rv.canUndo());

        // a renamed item can be removed and added again, and then has no name
        ShelfItem r1Item = new ShelfItem(r1.toPath());
        int r1Row = rv.items().indexOf(r1Item);
        check("the item for the first file is on the shelf with a name", r1Row >= 0 && rv.items().get(r1Row).hasLabel());
        rv.selectRows(r1Row);
        rv.removeSelected();
        check("removed", !rv.items().contains(r1Item));
        equal("adding it again works", 1, rv.addFiles(List.of(r1)));
        ShelfItem addedAgain = rv.items().get(rv.items().size() - 1);
        equal("it is the same file", r1Item, addedAgain);
        check("and starts with its file name, not the old display name", !addedAgain.hasLabel());

        // ---- several items at once ----
        ShelfView multi = new ShelfView(dir.resolve("multi-store").resolve("shelf.txt"));
        List<File> made = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            made.add(Files.createFile(dir.resolve("m" + i + ".txt")).toFile());
        }
        multi.addFiles(made);
        List<File> launched3 = new ArrayList<>();
        multi.setOpener(new PathOpener(launched3::add));
        List<String> copied3 = new ArrayList<>();
        multi.setClipboard(copied3::add);

        equal("nothing is selected at first", 0, multi.selectedCount());
        equal("with nothing selected, open does nothing", 0, multi.openSelected());
        equal("with nothing selected, remove does nothing", 0, multi.removeSelected());
        equal("with nothing selected, copy does nothing", 0, multi.copyPathsOfSelected());
        check("with nothing selected, pin does nothing", !multi.togglePinSelected());
        check("with nothing selected, there is nothing to drag", multi.exportSelected() == null);
        equal("and nothing was changed", 5, multi.items().size());

        multi.selectRows(0, 2, 4);
        equal("three rows are selected", 3, multi.selectedCount());
        equal("open opens all three", 3, multi.openSelected());
        equal("in order", List.of("m1.txt", "m3.txt", "m5.txt"),
                List.of(launched3.get(0).getName(), launched3.get(1).getName(), launched3.get(2).getName()));

        equal("copy reports three paths", 3, multi.copyPathsOfSelected());
        equal("one clipboard entry", 1, copied3.size());
        equal("with one path per line", 3, copied3.get(0).split(System.lineSeparator()).length);
        check("the lines are the full paths of the selected items", copied3.get(0).startsWith(dir.toString())
                && copied3.get(0).contains("m3.txt") && !copied3.get(0).contains("m2.txt"));

        java.awt.datatransfer.Transferable dragged = multi.exportSelected();
        @SuppressWarnings("unchecked")
        List<File> draggedFiles = (List<File>) dragged.getTransferData(java.awt.datatransfer.DataFlavor.javaFileListFlavor);
        equal("dragging out hands over all three files", 3, draggedFiles.size());
        Files.delete(made.get(2).toPath());
        @SuppressWarnings("unchecked")
        List<File> afterDelete2 = (List<File>) multi.exportSelected()
                .getTransferData(java.awt.datatransfer.DataFlavor.javaFileListFlavor);
        equal("a file that is gone is left out of the drag", 2, afterDelete2.size());

        // pin several at once
        check("pin the selection", multi.togglePinSelected());
        equal("pinned items go first, in their order", List.of("m1.txt", "m3.txt", "m5.txt", "m2.txt", "m4.txt"), names(multi));
        check("all three are pinned", multi.isPinnedAt(0) && multi.isPinnedAt(1) && multi.isPinnedAt(2));
        check("the others are not", !multi.isPinnedAt(3) && !multi.isPinnedAt(4));
        equal("the three stay selected", 3, multi.selectedCount());
        check("unpin when all are pinned", multi.togglePinSelected());
        check("none are pinned now", !multi.isPinnedAt(0) && !multi.isPinnedAt(1) && !multi.isPinnedAt(2));
        equal("the order is kept", List.of("m1.txt", "m3.txt", "m5.txt", "m2.txt", "m4.txt"), names(multi));
        equal("still three selected", 3, multi.selectedCount());

        multi.selectRows(0, 3); // m1 and m2
        multi.togglePinSelected();
        equal("pinning two that were apart brings them together at the top",
                List.of("m1.txt", "m2.txt", "m3.txt", "m5.txt", "m4.txt"), names(multi));
        multi.selectRows(1, 2); // m2 is pinned, m3 is not
        multi.togglePinSelected();
        check("a mixed selection pins all of it", multi.isPinnedAt(0) && multi.isPinnedAt(1) && multi.isPinnedAt(2));
        check("and only that", !multi.isPinnedAt(3) && !multi.isPinnedAt(4));
        equal("pins were saved", true, new ShelfView(dir.resolve("multi-store").resolve("shelf.txt")).isPinnedAt(2));

        // remove several at once
        multi.selectRows(1, 3); // m2 and m5
        equal("remove takes both", 2, multi.removeSelected());
        equal("the right ones went", List.of("m1.txt", "m3.txt", "m4.txt"), names(multi));
        equal("the selection moved to a neighbour", 1, multi.selectedCount());
        equal("and the removal was saved", 3, new ShelfView(dir.resolve("multi-store").resolve("shelf.txt")).items().size());

        // a search limits the selection to what is shown
        multi.setQuery("m4");
        multi.selectRows(0);
        equal("remove acts on the displayed row only", 1, multi.removeSelected());
        multi.setQuery("");
        equal("so the hidden items are untouched", List.of("m1.txt", "m3.txt"), names(multi));

        // opening too many at once is refused
        ShelfView many = new ShelfView(dir.resolve("many-store").resolve("shelf.txt"));
        List<File> twelve = new ArrayList<>();
        for (int i = 1; i <= 12; i++) {
            twelve.add(Files.createFile(dir.resolve("x" + i + ".txt")).toFile());
        }
        many.addFiles(twelve);
        List<File> launched4 = new ArrayList<>();
        many.setOpener(new PathOpener(launched4::add));
        many.selectRows(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11);
        equal("twelve selected: nothing opens", 0, many.openSelected());
        equal("and nothing was launched", 0, launched4.size());
        many.selectRows(0, 1, 2, 3, 4, 5, 6, 7, 8, 9);
        equal("ten selected: all open", 10, many.openSelected());
        equal("the limit is ten", 10, ShelfView.MAX_OPEN_AT_ONCE);

        Files.delete(twelve.get(1).toPath());
        launched4.clear();
        many.selectRows(0, 1, 2);
        equal("a missing file among several does not stop the others", 2, many.openSelected());
        equal("the two that exist were launched", 2, launched4.size());

        // ---- undoing a removal ----
        Path undoStore = dir.resolve("undo-store").resolve("shelf.txt");
        ShelfView uv = new ShelfView(undoStore);
        List<File> five = new ArrayList<>();
        for (String name : List.of("u1.txt", "u2.txt", "u3.txt", "u4.txt", "u5.txt")) {
            five.add(Files.createFile(dir.resolve(name)).toFile());
        }
        uv.addFiles(five);
        uv.selectRows(1);
        uv.togglePinSelected(); // u2 pinned: goes to the top
        uv.setLabelAt(0, "Two");
        equal("starting order", List.of("u2.txt", "u1.txt", "u3.txt", "u4.txt", "u5.txt"), names(uv));
        check("nothing to undo yet", !uv.canUndo() && !uv.undo());
        equal("the menu says plain Undo, switched off", true, menuLabels(uv.buildTidyMenu()).contains("Undo (off)"));

        // one item
        check("remove one row", uv.removeAt(2));
        equal("u3 is gone", List.of("u2.txt", "u1.txt", "u4.txt", "u5.txt"), names(uv));
        check("a removal can be undone", uv.canUndo());
        equal("the menu says what it undoes", "Undo remove", uv.undoMenuText());
        check("and offers it", menuLabels(uv.buildTidyMenu()).contains("Undo remove"));
        check("undo", uv.undo());
        equal("u3 is back in its old place", List.of("u2.txt", "u1.txt", "u3.txt", "u4.txt", "u5.txt"), names(uv));
        equal("and saved", List.of("u2.txt", "u1.txt", "u3.txt", "u4.txt", "u5.txt"), names(new ShelfView(undoStore)));
        equal("the item that came back is selected", 1, uv.selectedCount());
        equal("on its row", 2, uv.selectedRow());
        check("undo works once", !uv.canUndo() && !uv.undo());

        // several items, including a pinned, renamed one
        uv.selectRows(0, 2, 4);
        equal("remove three", 3, uv.removeSelected());
        equal("two left", List.of("u1.txt", "u4.txt"), names(uv));
        equal("the menu counts them", "Undo remove 3 items", uv.undoMenuText());
        javax.swing.Action ctrlZ = uv.boundAction(java.awt.event.KeyEvent.VK_Z, java.awt.event.InputEvent.CTRL_DOWN_MASK);
        check("Ctrl+Z is bound", ctrlZ != null);
        check("plain Z is not", uv.boundAction(java.awt.event.KeyEvent.VK_Z) == null);
        ctrlZ.actionPerformed(null);
        equal("Ctrl+Z puts all three back in place", List.of("u2.txt", "u1.txt", "u3.txt", "u4.txt", "u5.txt"), names(uv));
        check("the pinned one is still pinned", uv.isPinnedAt(0) && !uv.isPinnedAt(1));
        equal("and keeps its name", "Two", uv.displayNameAt(0));
        equal("all three are selected", 3, uv.selectedCount());
        ShelfView afterUndo = new ShelfView(undoStore);
        check("the restart sees pin and name too", afterUndo.isPinnedAt(0) && afterUndo.displayNameAt(0).equals("Two"));
        ctrlZ.actionPerformed(null); // nothing left to undo: harmless
        equal("a second Ctrl+Z changes nothing", 5, uv.items().size());

        // the Delete key path and the menu path
        uv.selectRows(4);
        uv.boundAction(java.awt.event.KeyEvent.VK_DELETE).actionPerformed(null);
        equal("Delete removed u5", 4, uv.items().size());
        clickMenuItem(uv.buildTidyMenu(), "Undo remove");
        equal("Undo in the menu brings it back", List.of("u2.txt", "u1.txt", "u3.txt", "u4.txt", "u5.txt"), names(uv));

        // only the latest change can be undone, and other changes make it stale
        uv.removeAt(4);
        uv.removeAt(3);
        uv.undo();
        equal("undo takes back only the last removal", List.of("u2.txt", "u1.txt", "u3.txt", "u4.txt"), names(uv));
        uv.removeAt(3);
        check("a sort with nothing to change does nothing", !uv.sortByName());
        equal("and keeps the removal undo", "Undo remove", uv.undoMenuText());
        uv.undo(); // u4 back
        uv.setLabelAt(2, "Aaa"); // u3 now sorts before u1
        uv.removeAt(3);
        check("this sort has work to do", uv.sortByName());
        equal("a sort after a removal replaces it", "Undo Sort A-Z", uv.undoMenuText());
        uv.undo();
        equal("undoing the sort does not bring u4 back", 3, uv.items().size());
        uv.removeAt(0);
        uv.addFiles(List.of(five.get(4)));
        check("adding a file forgets the removal undo", !uv.canUndo());
        uv.removeAt(0);
        uv.setLabelAt(0, "Renamed");
        check("so does renaming", !uv.canUndo());
        uv.removeAt(0);
        uv.togglePinAt(0);
        check("so does pinning", !uv.canUndo());

        // removing while a search is active, then undoing it
        ShelfView sv = new ShelfView(dir.resolve("undo-search-store").resolve("shelf.txt"));
        sv.addFiles(five);
        sv.setQuery("u4.txt");
        check("the search shows one row", sv.removeAt(0));
        check("which is now gone", sv.items().size() == 4);
        check("undo during a search", sv.undo());
        equal("brings it back", 5, sv.items().size());
        equal("and selects it in the filtered list", 0, sv.selectedRow());
        sv.setQuery("");
        equal("in its old place", List.of("u1.txt", "u2.txt", "u3.txt", "u4.txt", "u5.txt"), names(sv));

        // ---- copying files with Ctrl+C or the menu ----
        Path copyDir = Files.createDirectories(dir.resolve("copy"));
        File c1 = Files.createFile(copyDir.resolve("c1.txt")).toFile();
        File c2 = Files.createFile(copyDir.resolve("c2.txt")).toFile();
        File cFolder = Files.createDirectory(copyDir.resolve("cfolder")).toFile();
        ShelfView cv = new ShelfView(dir.resolve("copy-store").resolve("shelf.txt"));
        cv.addFiles(Arrays.asList(c1, c2, cFolder));
        List<java.awt.datatransfer.Transferable> copiedOut = new ArrayList<>();
        cv.setFileClipboard(copiedOut::add);
        List<String> textOut = new ArrayList<>();
        cv.setClipboard(textOut::add);

        cv.clearSelectionForTest();
        equal("nothing selected copies nothing", 0, cv.copySelected());
        equal("and leaves the clipboard alone", 0, copiedOut.size());

        cv.selectRows(0);
        equal("one selected copies one", 1, cv.copySelected());
        equal("one thing went to the clipboard", 1, copiedOut.size());
        java.awt.datatransfer.Transferable got = copiedOut.get(0);
        equal("it holds the file", List.of(c1), got.getTransferData(java.awt.datatransfer.DataFlavor.javaFileListFlavor));
        equal("and its path as text", c1.getAbsolutePath(), got.getTransferData(java.awt.datatransfer.DataFlavor.stringFlavor));
        equal("the paths-only clipboard was not used", 0, textOut.size());

        javax.swing.Action ctrlC = cv.boundAction(java.awt.event.KeyEvent.VK_C, java.awt.event.InputEvent.CTRL_DOWN_MASK);
        check("Ctrl+C is bound", ctrlC != null);
        check("plain C is not (it would get in the way of typing)", cv.boundAction(java.awt.event.KeyEvent.VK_C) == null);
        cv.selectRows(0, 1, 2);
        ctrlC.actionPerformed(null);
        equal("Ctrl+C copies the whole selection, folder included", List.of(c1, c2, cFolder),
                copiedOut.get(1).getTransferData(java.awt.datatransfer.DataFlavor.javaFileListFlavor));
        equal("the shelf itself is unchanged", 3, cv.items().size());
        check("and nothing was made undoable", !cv.canUndo());

        // pasting what was copied into another shelf brings the same items
        ShelfView other = new ShelfView(dir.resolve("copy-other-store").resolve("shelf.txt"));
        java.awt.datatransfer.Transferable lastCopy = copiedOut.get(1);
        other.setClipboardSource(() -> lastCopy);
        equal("a copy pastes into another shelf", 3, other.pasteFromClipboard());
        equal("with the same items", List.of("c1.txt", "c2.txt", "cfolder"), names(other));

        // the right-click menus
        cv.clearSelectionForTest();
        List<String> oneMenu = menuLabels(cv.buildItemMenu(1));
        equal("right-clicking a row selects it", 1, cv.selectedCount());
        equal("the item menu has Copy, then Copy path",
                List.of("Open", "Show in folder", "Copy", "Copy path"), oneMenu.subList(0, 4));
        clickMenuItem(cv.buildItemMenu(1), "Copy");
        equal("clicking Copy copies that item", List.of(c2),
                copiedOut.get(copiedOut.size() - 1).getTransferData(java.awt.datatransfer.DataFlavor.javaFileListFlavor));
        cv.selectRows(0, 2);
        List<String> multiMenu = menuLabels(cv.buildItemMenu(2));
        equal("a right-click inside a selection keeps it", 2, cv.selectedCount());
        check("the selection menu offers Copy 2 items and Copy 2 paths",
                multiMenu.contains("Copy 2 items") && multiMenu.contains("Copy 2 paths"));
        clickMenuItem(cv.buildItemMenu(2), "Copy 2 items");
        equal("which copies both", List.of(c1, cFolder),
                copiedOut.get(copiedOut.size() - 1).getTransferData(java.awt.datatransfer.DataFlavor.javaFileListFlavor));

        // a file that is gone is left out, and cannot be copied alone
        Files.delete(c2.toPath());
        int before = copiedOut.size();
        cv.selectRows(0, 1);
        equal("of two selected, only the one that exists is copied", 1, cv.copySelected());
        equal("that one", List.of(c1),
                copiedOut.get(copiedOut.size() - 1).getTransferData(java.awt.datatransfer.DataFlavor.javaFileListFlavor));
        cv.selectRows(1);
        equal("a missing file alone copies nothing", 0, cv.copySelected());
        equal("so the clipboard keeps what it had", before + 1, copiedOut.size());
        check("and the menu greys Copy out once the file is known to be gone",
                waitFor(() -> menuLabels(cv.buildItemMenu(1)).contains("Copy (off)"), 5000));
        check("Copy path still works for it", menuLabels(cv.buildItemMenu(1)).contains("Copy path"));

        // ---- moving items: drag inside the shelf, Alt+Up / Alt+Down ----
        Path moveDir = Files.createDirectories(dir.resolve("move"));
        List<File> abcde = new ArrayList<>();
        for (String name : List.of("ma.txt", "mb.txt", "mc.txt", "md.txt", "me.txt")) {
            abcde.add(Files.createFile(moveDir.resolve(name)).toFile());
        }
        Path moveStore = dir.resolve("move-store").resolve("shelf.txt");
        ShelfView mv = new ShelfView(moveStore);
        mv.addFiles(abcde);

        // a drag that starts here and is dropped back here reorders
        mv.selectRows(0);
        check("a drag starts with the selected file", mv.beginDrag() != null);
        check("and may be dropped back to reorder", mv.canDropToReorder());
        equal("dropping it below the third row moves it", 1, mv.dropToReorder(3));
        mv.endDrag();
        equal("ma is now third", List.of("mb.txt", "mc.txt", "ma.txt", "md.txt", "me.txt"), names(mv));
        equal("and saved", List.of("mb.txt", "mc.txt", "ma.txt", "md.txt", "me.txt"), names(new ShelfView(moveStore)));
        equal("it stays selected on its new row", 2, mv.selectedRow());
        check("after the drag ends nothing can be dropped to reorder", !mv.canDropToReorder());
        equal("and a stray reorder does nothing", 0, mv.dropToReorder(0));
        equal("the menu offers to undo the move", "Undo move", mv.undoMenuText());
        check("undo", mv.undo());
        equal("the old order is back", List.of("ma.txt", "mb.txt", "mc.txt", "md.txt", "me.txt"), names(mv));

        // several at once
        mv.selectRows(0, 2);
        mv.beginDrag();
        equal("two dragged to the end", 2, mv.dropToReorder(5));
        mv.endDrag();
        equal("they move as a block in their order", List.of("mb.txt", "md.txt", "me.txt", "ma.txt", "mc.txt"), names(mv));
        equal("both stay selected", 2, mv.selectedCount());
        equal("the undo says how many", "Undo move 2 items", mv.undoMenuText());
        mv.undo();

        // dropping in its own place changes nothing and keeps the old undo
        mv.removeAt(4);
        mv.selectRows(1);
        mv.beginDrag();
        equal("dropped right where it was", 0, mv.dropToReorder(2));
        mv.endDrag();
        equal("so the removal can still be undone", "Undo remove", mv.undoMenuText());
        mv.undo();

        // pinned items stay on top
        mv.selectRows(1);
        mv.togglePinSelected(); // mb pinned: goes to the top
        equal("mb pinned on top", List.of("mb.txt", "ma.txt", "mc.txt", "md.txt", "me.txt"), names(mv));
        mv.selectRows(4);
        mv.beginDrag();
        equal("an unpinned item dropped above the pins", 1, mv.dropToReorder(0));
        mv.endDrag();
        equal("stops just below them", List.of("mb.txt", "me.txt", "ma.txt", "mc.txt", "md.txt"), names(mv));
        check("and is still unpinned", mv.isPinnedAt(0) && !mv.isPinnedAt(1));

        // not while searching
        mv.setQuery("mc.txt");
        mv.selectRows(0);
        mv.beginDrag();
        check("a drag during a search cannot be dropped to reorder", !mv.canDropToReorder());
        equal("and nothing moves", 0, mv.dropToReorder(0));
        mv.endDrag();
        mv.setQuery("");

        // a drag of only missing files hands nothing over, so there is nothing to drop back
        Files.delete(abcde.get(3).toPath()); // md
        mv.selectRows(4);
        check("a missing file cannot be dragged", mv.beginDrag() == null);
        check("so there is no reorder either", !mv.canDropToReorder());
        mv.endDrag();

        // Alt+Up / Alt+Down
        javax.swing.Action altUp = mv.boundAction(java.awt.event.KeyEvent.VK_UP, java.awt.event.InputEvent.ALT_DOWN_MASK);
        javax.swing.Action altDown = mv.boundAction(java.awt.event.KeyEvent.VK_DOWN, java.awt.event.InputEvent.ALT_DOWN_MASK);
        check("Alt+Up and Alt+Down are bound", altUp != null && altDown != null);
        mv.selectRows(2); // ma
        altDown.actionPerformed(null);
        equal("Alt+Down moves the item one row down", List.of("mb.txt", "me.txt", "mc.txt", "ma.txt", "md.txt"), names(mv));
        equal("and it stays selected", 3, mv.selectedRow());
        check("a keyboard move is not offered as undo (Alt+Up puts it back)", !mv.canUndo());
        altUp.actionPerformed(null);
        altUp.actionPerformed(null);
        equal("Alt+Up twice: one above where it started", List.of("mb.txt", "ma.txt", "me.txt", "mc.txt", "md.txt"), names(mv));
        check("it cannot climb above the pinned item", !mv.moveSelectedBy(-1));
        equal("so it stays second", 1, mv.selectedRow());
        mv.selectRows(0);
        check("the only pinned item cannot move down out of the pins", !mv.moveSelectedBy(1));
        mv.selectRows(4);
        check("the last row cannot move down", !mv.moveSelectedBy(1));
        mv.selectRows(2, 3);
        check("a block moves up together", mv.moveSelectedBy(-1));
        equal("me and mc moved above ma", List.of("mb.txt", "me.txt", "mc.txt", "ma.txt", "md.txt"), names(mv));
        equal("both still selected", 2, mv.selectedCount());
        equal("saved", names(mv), names(new ShelfView(moveStore)));
        mv.clearSelectionForTest();
        check("nothing selected moves nothing", !mv.moveSelectedBy(1));
        mv.setQuery("me.txt");
        mv.selectRows(0);
        check("no keyboard moves during a search either", !mv.moveSelectedBy(1));
        mv.setQuery("");

        // ---- being told that something was opened ----
        ShelfView ov = new ShelfView(dir.resolve("opened-store").resolve("shelf.txt"));
        File o1 = Files.createFile(dir.resolve("o1.txt")).toFile();
        File o2 = Files.createFile(dir.resolve("o2.txt")).toFile();
        File oGone = Files.createFile(dir.resolve("o-gone.txt")).toFile();
        ov.addFiles(Arrays.asList(o1, o2, oGone));
        Files.delete(oGone.toPath());
        ov.setOpener(new PathOpener(file -> { }));
        int[] told = {0};
        ov.setOnOpened(() -> told[0]++);
        check("opening a row", ov.openAt(0));
        equal("is reported once", 1, told[0]);
        ov.selectRows(0, 1);
        equal("opening two selected", 2, ov.openSelected());
        equal("is reported once, not per item", 2, told[0]);
        check("search Enter opens the first row", ov.openFirstVisible());
        equal("and is reported", 3, told[0]);
        check("a missing file does not open", !ov.openAt(2));
        ov.selectRows(2);
        equal("nor as a selection", 0, ov.openSelected());
        check("a row that is not there does not open", !ov.openAt(9));
        equal("and none of those are reported", 3, told[0]);
        ov.showInFolderAt(0);
        equal("showing in the folder is not opening", 3, told[0]);

        // Ctrl+Enter: show the selected items in their folders
        ShelfView fv = new ShelfView(dir.resolve("folder-store").resolve("shelf.txt"));
        Path fvSub = Files.createDirectory(dir.resolve("fv-sub"));
        File fvA = Files.createFile(dir.resolve("fv-a.txt")).toFile();
        File fvB = Files.createFile(dir.resolve("fv-b.txt")).toFile();
        File fvC = Files.createFile(fvSub.resolve("fv-c.txt")).toFile();
        fv.addFiles(Arrays.asList(fvA, fvB, fvC));
        List<File> fvOpened = new ArrayList<>();
        fv.setOpener(new PathOpener(fvOpened::add));
        int[] fvTold = {0};
        fv.setOnOpened(() -> fvTold[0]++);
        fv.clearSelectionForTest();
        equal("nothing selected shows nothing", 0, fv.showSelectedInFolder());
        fv.selectRows(0);
        equal("one item shows one folder", 1, fv.showSelectedInFolder());
        equal("and it is the folder holding the item", dir.toFile(), fvOpened.get(0));
        fvOpened.clear();
        fv.selectRows(0, 1);
        equal("two items in one folder open it once", 1, fv.showSelectedInFolder());
        equal("that one window is the shared folder", List.of(dir.toFile()), fvOpened);
        fvOpened.clear();
        fv.selectRows(0, 1, 2);
        equal("items in two folders open two windows", 2, fv.showSelectedInFolder());
        equal("one for each folder, in shelf order", List.of(dir.toFile(), fvSub.toFile()), fvOpened);
        equal("showing folders never counts as opening", 0, fvTold[0]);
        check("Ctrl+Enter is bound", fv.boundAction(java.awt.event.KeyEvent.VK_ENTER, java.awt.event.InputEvent.CTRL_DOWN_MASK) != null);
        check("and is not the plain Enter action",
                fv.boundAction(java.awt.event.KeyEvent.VK_ENTER, java.awt.event.InputEvent.CTRL_DOWN_MASK) != fv.boundAction(java.awt.event.KeyEvent.VK_ENTER, 0));
        fvOpened.clear();
        fv.boundAction(java.awt.event.KeyEvent.VK_ENTER, java.awt.event.InputEvent.CTRL_DOWN_MASK).actionPerformed(null);
        equal("the key does the same thing", 2, fvOpened.size());
        List<String> fvMenu = menuLabels(fv.buildItemMenu(0));
        check("the selection menu offers Show in folder", fvMenu.contains("Show in folder"));
        fvOpened.clear();
        clickMenuItem(fv.buildItemMenu(0), "Show in folder");
        equal("and it works", 2, fvOpened.size());

        // more than ten folders open nothing
        ShelfView manyFolders = new ShelfView(dir.resolve("many-folders-store").resolve("shelf.txt"));
        List<File> manyFiles = new ArrayList<>();
        for (int i = 0; i < 11; i++) {
            Path mfFolder = Files.createDirectory(dir.resolve("mf" + i));
            manyFiles.add(Files.createFile(mfFolder.resolve("x.txt")).toFile());
        }
        manyFolders.addFiles(manyFiles);
        List<File> manyOpened = new ArrayList<>();
        manyFolders.setOpener(new PathOpener(manyOpened::add));
        manyFolders.selectRows(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10);
        equal("eleven folders is too many", 0, manyFolders.showSelectedInFolder());
        check("so none opened", manyOpened.isEmpty());

        // Ctrl+1 to Ctrl+9
        ShelfView nv = new ShelfView(dir.resolve("number-store").resolve("shelf.txt"));
        List<File> twelveFiles = new ArrayList<>();
        for (int i = 1; i <= 12; i++) {
            twelveFiles.add(Files.createFile(dir.resolve("n" + i + ".txt")).toFile());
        }
        nv.addFiles(twelveFiles);
        List<File> numbered = new ArrayList<>();
        nv.setOpener(new PathOpener(numbered::add));
        check("1 opens the first row", nv.openNumber(1));
        check("9 opens the ninth", nv.openNumber(9));
        equal("those were rows one and nine", List.of("n1.txt", "n9.txt"),
                List.of(numbered.get(0).getName(), numbered.get(1).getName()));
        check("10 is not a shortcut", !nv.openNumber(10));
        check("0 is not", !nv.openNumber(0));
        check("negative numbers are not", !nv.openNumber(-3));
        equal("nothing else was opened", 2, numbered.size());
        nv.selectRows(4);
        nv.openNumber(2);
        equal("the selection does not matter", "n2.txt", numbered.get(2).getName());
        nv.setQuery("n1");
        check("with a search the numbers count the matches", nv.openNumber(2));
        equal("so 2 is the second match (n10)", "n10.txt", numbered.get(3).getName());
        check("and there is no ninth match", !nv.openNumber(9));
        nv.setQuery("");
        Files.delete(twelveFiles.get(2).toPath());
        check("a missing file does not open", !nv.openNumber(3));
        equal("and the shortcut count stays nine", 9, ShelfView.NUMBERED_ROWS);

        // ---- export and import ----
        Path xDir = Files.createDirectories(dir.resolve("xfer"));
        File x1 = Files.createFile(xDir.resolve("x1.txt")).toFile();
        File x2 = Files.createFile(xDir.resolve("x2.txt")).toFile();
        File x3 = Files.createFile(xDir.resolve("x3.txt")).toFile();
        File x4 = Files.createFile(xDir.resolve("x4.txt")).toFile();
        ShelfView src = new ShelfView(dir.resolve("xfer-src").resolve("shelf.txt"));
        Path backup = dir.resolve("xfer-out").resolve("backup.txt");
        equal("an empty shelf exports nothing", 0, src.exportTo(backup));
        check("and writes no file", !Files.exists(backup));
        src.addFiles(Arrays.asList(x1, x2, x3));
        src.selectRows(2);
        src.togglePinSelected(); // x3 pinned: first
        src.setLabelAt(1, "First one");
        src.setQuery("x1.txt"); // a search must not shrink the export
        equal("export writes the whole shelf", 3, src.exportTo(backup));
        src.setQuery("");
        equal("in the shelf's own format, with pins and names", List.of("x3.txt", "x1.txt", "x2.txt"),
                names(new ShelfView(backup)));
        ShelfView readBack = new ShelfView(backup);
        check("the pin is in the file", readBack.isPinnedAt(0) && !readBack.isPinnedAt(1));
        equal("and the name", "First one", readBack.displayNameAt(1));

        // import into an empty shelf
        ShelfView dst = new ShelfView(dir.resolve("xfer-dst").resolve("shelf.txt"));
        ShelfView.ImportReport first = dst.importFrom(backup);
        equal("three added", 3, first.added);
        equal("none were there", 0, first.alreadyThere);
        equal("none were missing", 0, first.notFound);
        equal("added in order, pinned first", List.of("x3.txt", "x1.txt", "x2.txt"), names(dst));
        check("the pin came along", dst.isPinnedAt(0));
        equal("and the name", "First one", dst.displayNameAt(1));
        equal("saved", names(dst), names(new ShelfView(dir.resolve("xfer-dst").resolve("shelf.txt"))));
        equal("the message", "Added 3 items.", first.message());
        equal("the menu offers to undo it", "Undo import of 3 items", dst.undoMenuText());
        check("undo removes exactly those", dst.undo());
        equal("the shelf is empty again", 0, dst.items().size());

        // import into a shelf that has some of it, plus a file that is gone
        dst.addFiles(List.of(x2, x4));
        dst.setLabelAt(0, "Mine"); // x2 keeps its own name
        Files.delete(x1.toPath());
        ShelfView.ImportReport second = dst.importFrom(backup);
        equal("only x3 is new", 1, second.added);
        equal("x2 was already there", 1, second.alreadyThere);
        equal("x1 is gone from this computer", 1, second.notFound);
        equal("the pinned one goes to the top", List.of("x3.txt", "x2.txt", "x4.txt"), names(dst));
        equal("an item already there keeps its own name", "Mine", dst.displayNameAt(1));
        equal("the message says all of it", "Added 1 item. 1 was already on the shelf. 1 was not found on this computer.",
                second.message());
        ShelfView.ImportReport again = dst.importFrom(backup);
        equal("importing again adds nothing", 0, again.added);
        equal("and says so", "Nothing new was added. 2 were already on the shelf. 1 was not found on this computer.",
                again.message());
        check("an import that added nothing keeps the earlier undo", dst.canUndo());
        equal("the earlier one", "Undo import of 1 item", dst.undoMenuText());

        // files that are not a shelf
        Path prose = xDir.resolve("notes.txt");
        Files.writeString(prose, "buy milk\n  \n# a comment\nsome/relative/path.txt\n");
        ShelfView.ImportReport junk = dst.importFrom(prose);
        equal("lines that are not real full paths add nothing", 0, junk.added);
        equal("and count as not found", 2, junk.notFound);
        boolean threw = false;
        try {
            dst.importFrom(xDir.resolve("no-such-file.txt"));
        } catch (java.io.IOException problem) {
            threw = true;
        }
        check("a missing file is an error", threw);

        // the dialog layer, with stand-ins for the chooser and the message box
        ShelfView dv = new ShelfView(dir.resolve("xfer-dialog").resolve("shelf.txt"));
        List<String> notices = new ArrayList<>();
        dv.setNotice(notices::add);
        Path chosenOut = dir.resolve("xfer-dialog-out").resolve("saved.txt");
        Path[] choice = {null};
        dv.setExportTarget(() -> choice[0]);
        dv.setImportSource(() -> choice[0]);
        equal("exporting an empty shelf asks nothing and says nothing", 0, dv.exportWithDialog());
        equal("no message", 0, notices.size());
        dv.addFiles(Arrays.asList(x2, x4));
        choice[0] = null;
        equal("cancelling the export does nothing", 0, dv.exportWithDialog());
        equal("and shows no message", 0, notices.size());
        choice[0] = chosenOut;
        equal("export through the dialog", 2, dv.exportWithDialog());
        equal("says how many and where", List.of("Saved 2 items to saved.txt."), notices);
        check("the file exists", Files.exists(chosenOut));
        choice[0] = null;
        equal("cancelling the import does nothing", 0, dv.importWithDialog());
        equal("and shows no message", 1, notices.size());
        choice[0] = prose;
        equal("importing a file with nothing usable", 0, dv.importWithDialog());
        equal("tells the user", "Nothing new was added. 2 were not found on this computer.", notices.get(1));
        choice[0] = xDir.resolve("no-such-file.txt");
        equal("a file that cannot be read", 0, dv.importWithDialog());
        equal("gets a plain message", "That file could not be read as a shelf.", notices.get(2));
        choice[0] = xDir.resolve("a-folder-not-a-file");
        Files.createDirectories(choice[0]);
        equal("a folder is not a shelf either", 0, dv.importWithDialog());
        equal("same message", "That file could not be read as a shelf.", notices.get(3));
        choice[0] = dir.resolve("xfer-dialog-out").resolve("saved.txt").resolve("cannot-be-a-folder").resolve("x.txt");
        equal("an export that cannot be written", 0, dv.exportWithDialog());
        check("says it could not save", notices.get(4).startsWith("Could not save the file"));
        equal("the shelf was not harmed", 2, dv.items().size());

        // the menu entries
        List<String> dvMenu = menuLabels(dv.buildTidyMenu());
        check("the menu has Export and Import", dvMenu.contains("Export shelf...") && dvMenu.contains("Import shelf..."));
        choice[0] = chosenOut;
        int noticesBefore = notices.size();
        clickMenuItem(dv.buildTidyMenu(), "Import shelf...");
        equal("clicking Import in the menu imports", noticesBefore + 1, notices.size());
        equal("everything in it was already there", "Nothing new was added. 2 were already on the shelf.", notices.get(noticesBefore));

        // ---- the tooltip: path, then what it is, how big and when it changed ----
        Path tipDir = Files.createDirectories(dir.resolve("tips"));
        Path tipFile = Files.write(tipDir.resolve("R&D plan.txt"), new byte[1536]);
        Path tipFolder = Files.createDirectory(tipDir.resolve("stuff"));
        ShelfView tv = new ShelfView(dir.resolve("tips-store").resolve("shelf.txt"));
        tv.addFiles(Arrays.asList(tipFile.toFile(), tipFolder.toFile()));
        check("the details arrive", waitFor(() -> tv.tooltipAt(0).startsWith("<html>"), 5000));
        String tip = tv.tooltipAt(0);
        check("the path comes first, with & escaped", tip.startsWith("<html>")
                && tip.contains("R&amp;D plan.txt<br>") && !tip.contains("R&D"));
        check("then the kind and size", tip.contains("<br>TXT file, 1.5 KB, changed "));
        check("and it is closed", tip.endsWith("</html>"));
        check("a folder says so", waitFor(() -> tv.tooltipAt(1).contains("<br>Folder, changed "), 5000));
        check("with no size", !tv.tooltipAt(1).contains("bytes") && !tv.tooltipAt(1).contains("KB"));
        Files.write(tipFile, new byte[5000]);
        check("a changed size shows within a few seconds",
                waitFor(() -> tv.tooltipAt(0).contains("4.9 KB"), 10000));
        Files.delete(tipFile);
        check("a deleted file goes back to the plain (not found) line",
                waitFor(() -> tv.tooltipAt(0).endsWith("(not found)"), 10000));
        check("with no old size or date left on it", !tv.tooltipAt(0).contains("changed"));

        // ---- an empty list says what to do ----
        ShelfView ev = new ShelfView(dir.resolve("empty-store").resolve("shelf.txt"));
        equal("an empty shelf explains itself", "Nothing here yet.", ev.emptyMessage().get(0));
        check("and mentions the ways in", String.join(" ", ev.emptyMessage()).contains("Ctrl+V")
                && String.join(" ", ev.emptyMessage()).contains("menu"));
        check("something is really painted", paintsSomething(ev));

        // ---- a long name must not push the right edge of the rows out of sight ----
        Path wideDir = Files.createDirectories(dir.resolve("wide"));
        File longName = Files.createFile(wideDir.resolve("a very long file name that will never fit in a narrow shelf.pdf")).toFile();
        ShelfView wide = new ShelfView(dir.resolve("wide-store").resolve("shelf.txt"));
        wide.addFiles(List.of(longName));
        wide.togglePinAt(0);
        wide.clearSelectionForTest();
        java.awt.image.BufferedImage narrow = render(wide, 240, 100);
        equal("the list is exactly as wide as the shelf", 240, wide.keyTarget().getWidth());
        int rowMiddle = 17;
        equal("so the pin dot is inside it", Theme.DARK.selected.getRGB(), narrow.getRGB(240 - 14, rowMiddle));
        boolean numberDrawn = false;
        for (int x = 240 - 40; x < 240 - 30; x++) {
            for (int y = 8; y < 28; y++) {
                numberDrawn |= narrow.getRGB(x, y) != Theme.DARK.panelBackground.getRGB();
            }
        }
        check("and so is the row number", numberDrawn);
        render(wide, 500, 100);
        equal("it follows the shelf when that is made wider", 500, wide.keyTarget().getWidth());

        // ---- the status line under the title ----
        Path stDir = Files.createDirectories(dir.resolve("status"));
        File st1 = Files.createFile(stDir.resolve("status-one.txt")).toFile();
        File st2 = Files.createFile(stDir.resolve("status-two.txt")).toFile();
        File st3 = Files.createFile(stDir.resolve("other.txt")).toFile();
        ShelfView sv2 = new ShelfView(dir.resolve("status-store").resolve("shelf.txt"));
        int[] changes = {0};
        sv2.setOnChanged(() -> changes[0]++);
        equal("an empty shelf invites files", "Drag files or folders here", sv2.statusText());
        sv2.addFiles(List.of(st1));
        equal("one item is singular", "1 item", sv2.statusText());
        check("adding announced a change", changes[0] > 0);
        sv2.addFiles(Arrays.asList(st2, st3));
        equal("three items", "3 items", sv2.statusText());
        int beforeSearch = changes[0];
        sv2.setQuery("status-");
        equal("a search says how many match", "2 of 3 items", sv2.statusText());
        check("searching announced a change", changes[0] > beforeSearch);
        sv2.setQuery("no-such-thing");
        equal("none matching", "0 of 3 items", sv2.statusText());
        sv2.setQuery("");
        int beforeRemove = changes[0];
        sv2.removeAt(2);
        equal("removing updates it", "2 items", sv2.statusText());
        check("and announces", changes[0] > beforeRemove);
        Files.delete(st1.toPath());
        check("a file that vanishes is counted once noticed", waitFor(() -> sv2.statusText().equals("2 items, 1 not found"), 10000));
        check("by an announcement, not only when asked", changes[0] > 0);
        sv2.setQuery("status-two");
        equal("a search counts only the rows it shows", "1 of 2 items", sv2.statusText());
        sv2.setQuery("status-one");
        equal("including the missing one when it is shown", "1 of 2 items, 1 not found", sv2.statusText());
        sv2.setQuery("");

        // opening the menu must not touch the disk for every item
        ShelfView lazy = new ShelfView(dir.resolve("lazy-store").resolve("shelf.txt"));
        java.util.concurrent.CountDownLatch lazyGate = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger lazyAsked = new java.util.concurrent.atomic.AtomicInteger();
        lazy.setLookups(new AsyncCache<>(path -> {
            lazyAsked.incrementAndGet();
            lazyGate.await(); // a drive that never answers
            return !Files.exists(path);
        }, Boolean.FALSE, System::currentTimeMillis, 3000, () -> { }),
                new AsyncCache<>(path -> null, new javax.swing.ImageIcon(), System::currentTimeMillis, 0, () -> { }));
        lazy.addFiles(List.of(st2, st3));
        long menuStart = System.nanoTime();
        List<String> lazyMenu = menuLabels(lazy.buildTidyMenu());
        long menuMillis = (System.nanoTime() - menuStart) / 1_000_000;
        check("the menu is built without waiting for the drive (" + menuMillis + " ms)", menuMillis < 3000);
        check("and says nothing is missing yet", lazyMenu.contains("No missing items (off)"));
        equal("the status line does not wait either", "2 items", lazy.statusText());
        lazyGate.countDown();

        // ---- Add files or folders... ----
        Path addDir = Files.createDirectories(dir.resolve("add"));
        File addOne = Files.createFile(addDir.resolve("picked.txt")).toFile();
        File addFolder = Files.createDirectory(addDir.resolve("picked-folder")).toFile();
        List<File> picks = new ArrayList<>();
        ev.setFilePicker(() -> new ArrayList<>(picks));
        equal("cancelling the chooser adds nothing", 0, ev.addWithDialog());
        picks.add(addOne);
        picks.add(addFolder);
        clickMenuItem(ev.buildTidyMenu(), "Add files or folders...");
        equal("the menu entry adds a file and a folder", List.of("picked.txt", "picked-folder"), names(ev));
        equal("choosing them again adds nothing", 0, ev.addWithDialog());
        equal("saved", 2, new ShelfView(dir.resolve("empty-store").resolve("shelf.txt")).items().size());

        equal("with rows there is no message", List.of(), ev.emptyMessage());
        ev.setQuery("zz-no-such-thing");
        equal("a search with no matches says so", "No matches.", ev.emptyMessage().get(0));
        check("and how to get back", ev.emptyMessage().get(1).contains("Escape"));
        ev.setQuery("picked");
        equal("a search with matches says nothing", List.of(), ev.emptyMessage());
        ev.setQuery("");

        // extra menu entries go at the end
        ov.setMenuExtras(menu -> menu.add(new javax.swing.JMenuItem("Extra")));
        List<String> withExtra = menuLabels(ov.buildTidyMenu());
        equal("an added entry is last", "Extra", withExtra.get(withExtra.size() - 1));

        TestRunner.finish();
    }
}
