package quickshelf;

import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.HeadlessException;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.ToolTipManager;
import javax.swing.TransferHandler;
import javax.swing.filechooser.FileSystemView;

/**
 * The scrolling list of shelf items.
 * Drag files in from Explorer, double-click (or press Enter) to open, right-click for more,
 * Delete to remove, and type in the search box to filter.
 *
 * <p>{@code model} holds every item and is what gets saved. {@code shown} is what the list
 * displays: the items that match the current search. Row positions passed to the action
 * methods are positions in the displayed list.
 */
public class ShelfView extends JScrollPane {
    private static final long serialVersionUID = 1L;

    private final DefaultListModel<ShelfItem> model = new DefaultListModel<>();
    private final DefaultListModel<ShelfItem> shown = new DefaultListModel<>();
    private final JList<ShelfItem> list = new JList<>(shown) {
        private static final long serialVersionUID = 1L;

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            paintEmptyMessage(g);
        }

        /**
         * Always exactly as wide as the shelf. Otherwise one long name widens every row, and the
         * numbers and pin dots at the right edge end up out of sight. Long names get "..." instead.
         */
        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        @Override
        public String getToolTipText(MouseEvent event) {
            int index = rowAt(event);
            if (index < 0) {
                return null;
            }
            return tooltipFor(shown.get(index));
        }
    };
    /** Dragging an item out only ever copies it, so a drop can never move a file out of its folder. */
    static final int DRAG_ACTIONS = TransferHandler.COPY;

    /**
     * Opening many items at once is allowed up to this many. Select-all plus Enter on a big shelf
     * would otherwise start dozens of programs.
     */
    static final int MAX_OPEN_AT_ONCE = 10;
    /** Ctrl+1 to Ctrl+9 open the first nine rows; those rows show their number. */
    static final int NUMBERED_ROWS = 9;

    /** How long "this file exists" is trusted before it is checked again in the background. */
    private static final long STATUS_REFRESH_MS = 3000;
    private static final Icon BLANK_ICON = new BlankIcon();

    /** True for a path that is known not to exist. Unknown counts as "exists" until checked. */
    private transient AsyncCache<Path, Boolean> missing;
    private transient AsyncCache<Path, Icon> icons;
    private transient AsyncCache<Path, FileDetails> details;
    private transient UnaryOperator<String> namePrompt = this::askNameWithDialog;
    /** Where Paste reads from. Only read when the user pastes, never just to show a menu. */
    private transient Supplier<Transferable> clipboardSource = ShelfView::readSystemClipboard;
    private transient PathOpener opener = new PathOpener();
    /** Runs after something was really opened (once, however many items there were). */
    private transient Runnable onOpened = () -> { };
    /** Runs whenever the items shown, or what is known about them, changed. */
    private transient Runnable onChanged = () -> { };
    /** Lets whoever shows the shelf add its own entries to the end of the tidy-up menu. */
    private transient Consumer<JPopupMenu> menuExtras = menu -> { };
    private transient Consumer<String> clipboard = ShelfView::copyToSystemClipboard;
    private transient Supplier<List<File>> filePicker = this::askForFilesToAdd;
    private transient Supplier<Path> exportTarget = () -> askForFile(true);
    private transient Supplier<Path> importSource = () -> askForFile(false);
    private transient Consumer<String> notice = this::showNotice;
    private transient Consumer<Transferable> fileClipboard = ShelfView::putFilesOnSystemClipboard;
    private final transient ShelfStorage storage;
    private transient Theme theme = Theme.DARK;
    private String query = "";
    /**
     * The shelf as it was just before the last removal or tidy-up, or null. Any other change
     * forgets it, so undo never jumps back over something the user did afterwards.
     */
    private transient List<ShelfItem> undoSnapshot;
    /** What the undo would undo, for the menu ("Sort A-Z", "remove 3 items"). */
    private transient String undoWhat = "";

    /** A shelf saved in the default location (%APPDATA%\QuickShelf). */
    public ShelfView() {
        this(ShelfStorage.defaultPath());
    }

    /** A shelf saved in the given file. Items saved earlier are loaded right away. */
    public ShelfView(Path storageFile) {
        this.storage = new ShelfStorage(storageFile);
        // Painting must never wait on the disk: whether a file exists and what its icon is are
        // looked up on background threads (a file on a switched-off network drive can take many
        // seconds to answer). Until the answer arrives a row looks normal with a blank icon.
        this.missing = new AsyncCache<>(path -> !Files.exists(path), Boolean.FALSE,
                System::currentTimeMillis, STATUS_REFRESH_MS, this::repaintSoon);
        // Size and date for the tooltip. Nothing to repaint: the tooltip asks when it is shown.
        this.details = new AsyncCache<>(FileDetails::read, FileDetails.UNKNOWN,
                System::currentTimeMillis, STATUS_REFRESH_MS, () -> { });
        // Icons use ONE background thread: asking the Windows shell for icons from several threads
        // at once made the JDK's graphics clean-up thread print "Exception while removing
        // reference". The status checks do not touch the shell, so they can run side by side.
        this.icons = new AsyncCache<>(
                path -> FileSystemView.getFileSystemView().getSystemIcon(path.toFile()), BLANK_ICON,
                System::currentTimeMillis, 0, this::repaintSoon, 1);
        // Ctrl-click and Shift-click pick several items; Ctrl+A picks them all.
        list.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        list.setCellRenderer(new ItemRenderer());
        list.setFixedCellHeight(34);
        ToolTipManager.sharedInstance().registerComponent(list);

        setViewportView(list);
        setBorder(BorderFactory.createEmptyBorder());
        setTheme(Theme.DARK);

        // Accept drops anywhere in the view, not just on rows (the list may be short or empty).
        TransferHandler handler = new FileDropHandler();
        list.setTransferHandler(handler);
        if (!GraphicsEnvironment.isHeadless()) {
            // Drag an item out to Explorer, a mail, a chat... (Swing refuses this without a display.)
            list.setDragEnabled(true);
        }
        // Dragging inside the shelf shows a line between rows where the items will land
        // (instead of moving the selection around while the mouse moves).
        list.setDropMode(javax.swing.DropMode.INSERT);
        setTransferHandler(handler);
        getViewport().setTransferHandler(handler);

        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e) && e.getClickCount() == 2) {
                    openAt(rowAt(e));
                }
            }

            @Override
            public void mousePressed(MouseEvent e) {
                showMenuIfPopup(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                showMenuIfPopup(e);
            }
        });
        bindKey(KeyEvent.VK_ENTER, "open", this::openSelected);
        bindKey(KeyEvent.VK_ENTER, InputEvent.CTRL_DOWN_MASK, "show-in-folder", this::showSelectedInFolder);
        bindKey(KeyEvent.VK_DELETE, "remove", this::removeSelected);
        bindKey(KeyEvent.VK_F2, "rename", this::renameSelected);
        bindKey(KeyEvent.VK_C, InputEvent.CTRL_DOWN_MASK, "copy", this::copySelected);
        bindKey(KeyEvent.VK_UP, InputEvent.ALT_DOWN_MASK, "move-up", () -> moveSelectedBy(-1));
        bindKey(KeyEvent.VK_DOWN, InputEvent.ALT_DOWN_MASK, "move-down", () -> moveSelectedBy(1));
        bindKey(KeyEvent.VK_V, InputEvent.CTRL_DOWN_MASK, "paste", this::pasteFromClipboard);
        bindKey(KeyEvent.VK_Z, InputEvent.CTRL_DOWN_MASK, "undo", this::undo);

        loadSaved();
    }

    // ---- public API -------------------------------------------------------------

    /** Adds files and folders to the shelf and returns how many were new. */
    public int addFiles(List<File> files) {
        List<Path> paths = new ArrayList<>();
        for (File file : files) {
            paths.add(file == null ? null : file.toPath());
        }
        List<ShelfItem> added = ShelfItem.newItems(paths, items());
        added.forEach(model::addElement);
        prefetch(added);
        if (!added.isEmpty()) {
            refresh();
            persist();
        }
        return added.size();
    }

    /** Every item on the shelf, in saved order, whatever the search says. */
    public List<ShelfItem> items() {
        return Collections.list(model.elements());
    }

    /** Only the items the current search shows. */
    public List<ShelfItem> visibleItems() {
        return Collections.list(shown.elements());
    }

    /** Filters the list. A blank query shows everything. */
    public void setQuery(String text) {
        this.query = text == null ? "" : text;
        refresh();
    }

    public void setTheme(Theme newTheme) {
        this.theme = newTheme;
        list.setBackground(newTheme.panelBackground);
        list.setForeground(newTheme.text);
        getViewport().setBackground(newTheme.panelBackground);
        list.repaint();
    }

    // ---- actions on a displayed row (package-private so tests can call them) ------------

    /** Opens the item at a displayed row. A missing file is not an error: the row shows as not found. */
    boolean openAt(int index) {
        if (index < 0 || index >= shown.size()) {
            return false;
        }
        boolean opened = opener.open(shown.get(index).getPath());
        list.repaint(); // refresh the dimmed "not found" look
        if (opened) {
            onOpened.run();
        }
        return opened;
    }

    void setOnOpened(Runnable action) {
        this.onOpened = action;
    }

    void setMenuExtras(Consumer<JPopupMenu> extras) {
        this.menuExtras = extras;
    }

    /**
     * Opens the Nth displayed row (1 is the first), the way Ctrl+1 to Ctrl+9 do. Counts the rows
     * the search shows, which are the rows the user sees numbered.
     */
    boolean openNumber(int number) {
        return number >= 1 && number <= NUMBERED_ROWS && openAt(number - 1);
    }

    boolean showInFolderAt(int index) {
        return index >= 0 && index < shown.size() && opener.openParent(shown.get(index).getPath());
    }

    /** Opens the first row the search shows, like a launcher. False if the search shows nothing. */
    boolean openFirstVisible() {
        return openAt(0);
    }

    /** Moves the keyboard into the list: selects the first row if none is selected. */
    boolean focusList() {
        if (shown.isEmpty()) {
            return false;
        }
        if (list.getSelectedIndex() < 0) {
            list.setSelectedIndex(0);
        }
        list.requestFocusInWindow();
        return true;
    }

    int selectedRow() {
        return list.getSelectedIndex();
    }

    /** The action a key (without modifiers) runs while the keyboard is in the list, or null (used by tests). */
    javax.swing.Action boundAction(int keyCode) {
        return boundAction(keyCode, 0);
    }

    /** The action a key with modifiers (such as Ctrl) runs while the keyboard is in the list, or null. */
    javax.swing.Action boundAction(int keyCode, int modifiers) {
        Object name = list.getInputMap().get(KeyStroke.getKeyStroke(keyCode, modifiers));
        return name == null ? null : list.getActionMap().get(name);
    }

    /** The component that receives key presses while the keyboard is in the list (used by tests). */
    Component keyTarget() {
        return list;
    }

    /**
     * Asks for a display name for the item at a displayed row and applies it. Returns false if the
     * row is not valid, the question was cancelled, or the name did not change. An empty answer
     * goes back to the file name.
     */
    boolean renameAt(int index) {
        if (index < 0 || index >= shown.size()) {
            return false;
        }
        ShelfItem item = shown.get(index);
        String answer = namePrompt.apply(item.hasLabel() ? item.getLabel() : item.getName());
        return answer != null && setLabelAt(index, answer);
    }

    /** Renames the selected item (F2). Only when exactly one item is selected. */
    boolean renameSelected() {
        return selectedCount() == 1 && renameAt(list.getSelectedIndex());
    }

    /** Gives the item at a displayed row a display name ("" for none). The file itself is untouched. */
    boolean setLabelAt(int index, String text) {
        if (index < 0 || index >= shown.size()) {
            return false;
        }
        ShelfItem item = shown.get(index);
        ShelfItem renamed = item.withLabel(text);
        if (renamed == item) {
            return false; // same name as before
        }
        model.set(model.indexOf(item), renamed);
        refresh();
        persist();
        return true;
    }

    /** What the displayed row shows as its name. */
    String displayNameAt(int index) {
        return index < 0 || index >= shown.size() ? null : shown.get(index).getDisplayName();
    }

    /** Replaces the question that asks for a name, so a test can answer it without a dialog. */
    void setNamePrompt(UnaryOperator<String> prompt) {
        this.namePrompt = prompt;
    }

    private String askNameWithDialog(String current) {
        Object answer = JOptionPane.showInputDialog(SwingUtilities.getWindowAncestor(list),
                "Name for this item (leave empty to use the file name):", "Rename",
                JOptionPane.PLAIN_MESSAGE, null, null, current);
        return answer == null ? null : answer.toString();
    }

    // ---- an empty list ----------------------------------------------------------------

    /** What the list says when it has no rows, one entry per line. Empty when there are rows. */
    List<String> emptyMessage() {
        if (!shown.isEmpty()) {
            return List.of();
        }
        if (model.isEmpty()) {
            return List.of("Nothing here yet.", "Drag files in, press Ctrl+V,", "or use the \u22ee menu to add some.");
        }
        return List.of("No matches.", "Press Escape to clear the search.");
    }

    private void paintEmptyMessage(Graphics g) {
        List<String> lines = emptyMessage();
        if (lines.isEmpty()) {
            return;
        }
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g2.setFont(list.getFont().deriveFont(java.awt.Font.PLAIN));
        g2.setColor(theme.muted);
        java.awt.FontMetrics metrics = g2.getFontMetrics();
        int y = 32 + metrics.getAscent();
        for (String line : lines) {
            g2.drawString(line, Math.max(8, (list.getWidth() - metrics.stringWidth(line)) / 2), y);
            y += metrics.getHeight() + 2;
        }
        g2.dispose();
    }

    // ---- adding with a file chooser ---------------------------------------------------

    /** Replaces the file chooser for Add, so a test needs no dialog. An empty list means "cancelled". */
    void setFilePicker(Supplier<List<File>> picker) {
        this.filePicker = picker;
    }

    /** Asks for files or folders and adds them. Returns how many were new. */
    int addWithDialog() {
        return addFiles(filePicker.get());
    }

    private List<File> askForFilesToAdd() {
        javax.swing.JFileChooser chooser = new javax.swing.JFileChooser();
        chooser.setDialogTitle("Add to the shelf");
        chooser.setFileSelectionMode(javax.swing.JFileChooser.FILES_AND_DIRECTORIES);
        chooser.setMultiSelectionEnabled(true);
        int answer = chooser.showDialog(SwingUtilities.getWindowAncestor(list), "Add");
        return answer == javax.swing.JFileChooser.APPROVE_OPTION ? List.of(chooser.getSelectedFiles()) : List.of();
    }

    // ---- export and import ------------------------------------------------------------

    /** What an import did, in numbers. */
    static final class ImportReport {
        final int added;
        final int alreadyThere;
        final int notFound;

        ImportReport(int added, int alreadyThere, int notFound) {
            this.added = added;
            this.alreadyThere = alreadyThere;
            this.notFound = notFound;
        }

        String message() {
            StringBuilder text = new StringBuilder();
            text.append(added == 0 ? "Nothing new was added." : "Added " + plural(added, "item") + ".");
            if (alreadyThere > 0) {
                text.append(' ').append(alreadyThere == 1 ? "1 was" : alreadyThere + " were").append(" already on the shelf.");
            }
            if (notFound > 0) {
                text.append(' ').append(notFound == 1 ? "1 was" : notFound + " were").append(" not found on this computer.");
            }
            return text.toString();
        }
    }

    static String plural(int count, String word) {
        return count + " " + word + (count == 1 ? "" : "s");
    }

    /**
     * Writes the whole shelf (not just what a search shows) to a file, in the same format the
     * shelf is saved in, with pins and names. Returns how many items were written; an empty shelf
     * writes nothing and returns 0.
     */
    int exportTo(Path file) throws IOException {
        if (model.isEmpty()) {
            return 0;
        }
        new ShelfStorage(file).saveEntries(entriesOf(items()));
        return model.size();
    }

    /**
     * Adds the items listed in a file written by {@link #exportTo}. Items already on the shelf
     * keep what they have, items whose file does not exist here and relative paths are skipped,
     * pins and names come along, and the whole import can be undone. The file is only read.
     */
    ImportReport importFrom(Path file) throws IOException {
        List<ShelfItem> current = items();
        Set<ShelfItem> seen = new HashSet<>(current);
        List<ShelfItem> added = new ArrayList<>();
        int already = 0;
        int notFound = 0;
        for (ShelfStorage.Entry entry : ShelfStorage.readFile(file)) {
            ShelfItem item = new ShelfItem(entry.path, entry.pinned, entry.label);
            if (!entry.path.isAbsolute() || !item.exists()) {
                notFound++;
            } else if (!seen.add(item)) {
                already++;
            } else {
                added.add(item);
            }
        }
        if (!added.isEmpty()) {
            List<ShelfItem> all = new ArrayList<>(current);
            all.addAll(added);
            setModelItems(Pinning.normalized(all));
            prefetch(added);
            persistUndoable(current, "import of " + plural(added.size(), "item"));
        }
        return new ImportReport(added.size(), already, notFound);
    }

    /** Replaces the file chooser for Export, so a test needs no dialog. Null means "cancelled". */
    void setExportTarget(Supplier<Path> target) {
        this.exportTarget = target;
    }

    void setImportSource(Supplier<Path> source) {
        this.importSource = source;
    }

    /** Replaces the message box that tells the user what happened. */
    void setNotice(Consumer<String> notice) {
        this.notice = notice;
    }

    /** Asks where to save, then exports. Returns how many items were written. */
    int exportWithDialog() {
        if (model.isEmpty()) {
            return 0;
        }
        Path target = exportTarget.get();
        if (target == null) {
            return 0;
        }
        try {
            int count = exportTo(target);
            notice.accept("Saved " + plural(count, "item") + " to " + target.getFileName() + ".");
            return count;
        } catch (IOException | RuntimeException e) {
            notice.accept("Could not save the file: " + e.getMessage());
            return 0;
        }
    }

    /** Asks which file to read, then imports it. Returns how many items were added. */
    int importWithDialog() {
        Path source = importSource.get();
        if (source == null) {
            return 0;
        }
        try {
            ImportReport report = importFrom(source);
            notice.accept(report.message());
            return report.added;
        } catch (IOException | RuntimeException e) {
            notice.accept("That file could not be read as a shelf.");
            return 0;
        }
    }

    private Path askForFile(boolean save) {
        javax.swing.JFileChooser chooser = new javax.swing.JFileChooser();
        chooser.setDialogTitle(save ? "Export shelf" : "Import shelf");
        chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("Text files (*.txt)", "txt"));
        java.awt.Window owner = SwingUtilities.getWindowAncestor(list);
        if (save) {
            chooser.setSelectedFile(new File("QuickShelf-backup.txt"));
            if (chooser.showSaveDialog(owner) != javax.swing.JFileChooser.APPROVE_OPTION) {
                return null;
            }
            File chosen = chooser.getSelectedFile();
            if (!chosen.getName().contains(".")) {
                chosen = new File(chosen.getParentFile(), chosen.getName() + ".txt");
            }
            if (chosen.exists() && JOptionPane.showConfirmDialog(owner,
                    chosen.getName() + " already exists. Replace it?", "Export shelf",
                    JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) {
                return null;
            }
            return chosen.toPath();
        }
        return chooser.showOpenDialog(owner) == javax.swing.JFileChooser.APPROVE_OPTION
                ? chooser.getSelectedFile().toPath() : null;
    }

    private void showNotice(String message) {
        JOptionPane.showMessageDialog(SwingUtilities.getWindowAncestor(list), message, "Quick Shelf",
                JOptionPane.INFORMATION_MESSAGE);
    }

    private static List<ShelfStorage.Entry> entriesOf(List<ShelfItem> items) {
        List<ShelfStorage.Entry> entries = new ArrayList<>();
        for (ShelfItem item : items) {
            entries.add(new ShelfStorage.Entry(item.getPath(), item.isPinned(), item.getLabel()));
        }
        return entries;
    }

    /**
     * Adds what is on the clipboard: files copied in Explorer, or text with one path per line
     * (Windows' "Copy as path" works). Returns how many new items were added; paths that do not
     * exist and items already on the shelf are skipped.
     */
    int pasteFromClipboard() {
        Transferable contents;
        try {
            contents = clipboardSource.get();
        } catch (RuntimeException e) {
            contents = null; // the clipboard could not be read (busy, or no display): nothing to paste
        }
        List<File> files = new ArrayList<>();
        for (Path path : ClipboardPaths.fromTransferable(contents)) {
            files.add(path.toFile());
        }
        return files.isEmpty() ? 0 : addFiles(files);
    }

    /** Replaces where Paste reads from, so a test never touches the real clipboard. */
    void setClipboardSource(Supplier<Transferable> source) {
        this.clipboardSource = source;
    }

    private static Transferable readSystemClipboard() {
        try {
            return Toolkit.getDefaultToolkit().getSystemClipboard().getContents(null);
        } catch (HeadlessException | IllegalStateException e) {
            return null; // no clipboard, or another program is holding it
        }
    }

    /** Puts the full path of the item at a displayed row on the clipboard. */
    boolean copyPathAt(int index) {
        if (index < 0 || index >= shown.size()) {
            return false;
        }
        clipboard.accept(shown.get(index).getPath().toString());
        return true;
    }

    /**
     * What to hand to another program when the item at a displayed row is dragged out. Null (which
     * cancels the drag) for a bad row or a file that no longer exists.
     */
    Transferable exportItemAt(int index) {
        if (index < 0 || index >= shown.size() || !shown.get(index).exists()) {
            return null;
        }
        return new FileTransferable(shown.get(index).getPath().toFile());
    }

    boolean isDragEnabled() {
        return list.getDragEnabled();
    }

    /** What the displayed row's tooltip says right now (used by tests). */
    String tooltipAt(int index) {
        return index < 0 || index >= shown.size() ? null : tooltipFor(shown.get(index));
    }

    /** Whether the displayed row is currently shown as missing (used by tests). */
    boolean isMissingAt(int index) {
        return index >= 0 && index < shown.size() && missing.get(shown.get(index).getPath());
    }

    /** Swaps the background lookups, so a test can make them slow or fail. */
    void setLookups(AsyncCache<Path, Boolean> missingLookup, AsyncCache<Path, Icon> iconLookup) {
        this.missing.close();
        this.icons.close();
        this.missing = missingLookup;
        this.icons = iconLookup;
    }

    /** Swaps the size-and-date lookup, so a test can make it slow too. */
    void setDetailsLookup(AsyncCache<Path, FileDetails> detailsLookup) {
        this.details.close();
        this.details = detailsLookup;
    }

    void setClipboard(Consumer<String> clipboard) {
        this.clipboard = clipboard;
    }

    /** Replaces where Copy puts files, so a test never touches the real clipboard. */
    void setFileClipboard(Consumer<Transferable> fileClipboard) {
        this.fileClipboard = fileClipboard;
    }

    /**
     * Copies the selected files and folders to the clipboard, the way Ctrl+C in Explorer does:
     * pasting into a folder copies them there, pasting into a text box gives their paths. Items
     * whose file is gone are left out. Returns how many were copied (0 leaves the clipboard alone).
     */
    int copySelected() {
        List<File> files = new ArrayList<>();
        for (ShelfItem item : selectedItems()) {
            if (item.exists()) {
                files.add(item.getPath().toFile());
            }
        }
        if (files.isEmpty()) {
            return 0;
        }
        fileClipboard.accept(FileTransferable.forClipboard(files));
        return files.size();
    }

    private static void putFilesOnSystemClipboard(Transferable files) {
        try {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(files, null);
        } catch (HeadlessException | IllegalStateException e) {
            // No clipboard available (no display, or another program is holding it): nothing to do.
        }
    }

    private static void copyToSystemClipboard(String text) {
        try {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
        } catch (HeadlessException | IllegalStateException e) {
            // No clipboard available (no display, or another program is holding it): nothing to do.
        }
    }

    /** Removes the item at a displayed row and keeps a sensible row selected. */
    boolean removeAt(int index) {
        if (index < 0 || index >= shown.size()) {
            return false;
        }
        List<ShelfItem> before = items();
        model.removeElement(shown.get(index));
        refresh();
        if (!shown.isEmpty()) {
            list.setSelectedIndex(Math.min(index, shown.size() - 1));
        }
        persistUndoable(before, removalName(1));
        return true;
    }

    // ---- moving items to a new place (drag inside the shelf, Alt+Up / Alt+Down) ----------

    /**
     * Moves the selected items one row up (negative delta) or down, as a block, and keeps them
     * selected. Pinned items stay among the pinned ones. Not while a search hides rows.
     * Returns false if nothing moved (for example the top row moving up).
     */
    boolean moveSelectedBy(int delta) {
        int[] rows = list.getSelectedIndices();
        if (rows.length == 0 || delta == 0) {
            return false;
        }
        // Up: the gap above the row above the block. Down: the gap below the row below it.
        int gap = delta < 0 ? rows[0] + delta : rows[rows.length - 1] + 1 + delta;
        return moveItemsTo(selectedItems(), gap, false) > 0;
    }

    /**
     * Moves the selected items to a gap between displayed rows (0 is above the first row), the
     * way dropping them there does. Returns how many moved, 0 if the order did not change.
     */
    int moveSelectedTo(int gap) {
        return moveItemsTo(selectedItems(), gap, true);
    }

    /**
     * Moves items to a gap and keeps them selected. A drag can be undone (a big selection
     * dropped in the wrong place is a pain to put back); the one-step keyboard moves cannot,
     * as the opposite key puts them back.
     */
    private int moveItemsTo(List<ShelfItem> moving, int gap, boolean undoable) {
        if (isSearching() || moving.isEmpty()) {
            return 0;
        }
        List<ShelfItem> before = items();
        List<ShelfItem> after = Pinning.movedTo(before, moving, gap);
        if (after.equals(before)) {
            return 0;
        }
        setModelItems(after);
        List<Integer> rows = new ArrayList<>();
        for (int i = 0; i < shown.size(); i++) {
            if (moving.contains(shown.get(i))) {
                rows.add(i);
            }
        }
        list.setSelectedIndices(rows.stream().mapToInt(Integer::intValue).toArray());
        if (!rows.isEmpty()) {
            list.ensureIndexIsVisible(rows.get(0));
        }
        if (undoable) {
            persistUndoable(before, moving.size() == 1 ? "move" : "move " + moving.size() + " items");
        } else {
            persist();
        }
        return moving.size();
    }

    /** The items being dragged from this shelf right now, or null when no drag started here. */
    private transient List<ShelfItem> dragging;

    /** A drag starts from the shelf: what to hand over (the selected files that exist). */
    Transferable beginDrag() {
        Transferable files = exportSelected();
        dragging = files == null ? null : new ArrayList<>(selectedItems());
        return files;
    }

    /** The drag that started here is over, wherever it was dropped. */
    void endDrag() {
        dragging = null;
    }

    /** True while a drag from this shelf could be dropped back onto it to reorder. */
    boolean canDropToReorder() {
        return dragging != null && !isSearching();
    }

    /** A drag from this shelf was dropped back onto it, at a gap. Returns how many moved. */
    int dropToReorder(int gap) {
        if (!canDropToReorder()) {
            return 0;
        }
        return moveItemsTo(dragging, gap, true);
    }

    /**
     * Moves an item up (negative delta) or down and returns its new row. Reordering is only
     * possible while no search is active, because hidden rows would make the result confusing.
     */
    int moveItem(int index, int delta) {
        if (isSearching() || index < 0 || index >= model.size()) {
            return index;
        }
        // A pinned item stays among the pinned ones, an unpinned item among the unpinned ones.
        int target = Pinning.target(items(), index, delta);
        if (target == index) {
            return index;
        }
        ShelfItem item = model.remove(index);
        model.add(target, item);
        refresh();
        list.setSelectedIndex(target);
        persist();
        return target;
    }

    /**
     * Pins the item at a displayed row (moving it to the end of the pinned items at the top), or
     * unpins it if it was pinned (moving it to the top of the unpinned items).
     */
    boolean togglePinAt(int index) {
        if (index < 0 || index >= shown.size()) {
            return false;
        }
        ShelfItem item = shown.get(index);
        setModelItems(Pinning.toggled(items(), item));
        list.setSelectedValue(item, true);
        persist();
        return true;
    }

    /** True if the item at a displayed row is pinned. */
    boolean isPinnedAt(int index) {
        return index >= 0 && index < shown.size() && shown.get(index).isPinned();
    }

    // ---- actions on the whole selection ----------------------------------------------

    private List<ShelfItem> selectedItems() {
        return list.getSelectedValuesList();
    }

    int selectedCount() {
        return list.getSelectedIndices().length;
    }

    /** Selects the given displayed rows (used by tests). */
    void selectRows(int... rows) {
        list.setSelectedIndices(rows);
    }

    void clearSelectionForTest() {
        list.clearSelection();
    }

    /**
     * Opens every selected item and returns how many opened. More than {@code MAX_OPEN_AT_ONCE}
     * selected opens nothing, so one slip of Ctrl+A and Enter cannot start dozens of programs.
     */
    int openSelected() {
        List<ShelfItem> chosen = selectedItems();
        if (chosen.isEmpty() || chosen.size() > MAX_OPEN_AT_ONCE) {
            return 0;
        }
        int opened = 0;
        for (ShelfItem item : chosen) {
            if (opener.open(item.getPath())) {
                opened++;
            }
        }
        list.repaint(); // refresh the dimmed "not found" look
        if (opened > 0) {
            onOpened.run();
        }
        return opened;
    }

    /**
     * Opens the folder of every selected item (Ctrl+Enter), one window per distinct folder, and
     * returns how many folders were opened. More than {@code MAX_OPEN_AT_ONCE} folders opens
     * nothing, for the same reason as {@link #openSelected}. This is not "opening" an item, so
     * it never closes the shelf.
     */
    int showSelectedInFolder() {
        java.util.Set<java.nio.file.Path> folders = new java.util.LinkedHashSet<>();
        java.util.List<java.nio.file.Path> firstInEach = new ArrayList<>();
        for (ShelfItem item : selectedItems()) {
            java.nio.file.Path parent = item.getPath().toAbsolutePath().getParent();
            if (parent != null && folders.add(parent)) {
                firstInEach.add(item.getPath());
            }
        }
        if (firstInEach.isEmpty() || firstInEach.size() > MAX_OPEN_AT_ONCE) {
            return 0;
        }
        int opened = 0;
        for (java.nio.file.Path path : firstInEach) {
            if (opener.openParent(path)) {
                opened++;
            }
        }
        return opened;
    }

    /** Removes every selected item and keeps a sensible row selected. Returns how many went. */
    int removeSelected() {
        List<ShelfItem> chosen = selectedItems();
        if (chosen.isEmpty()) {
            return 0;
        }
        List<ShelfItem> before = items();
        int firstRow = list.getMinSelectionIndex();
        chosen.forEach(model::removeElement);
        refresh();
        if (!shown.isEmpty()) {
            list.setSelectedIndex(Math.min(firstRow, shown.size() - 1));
        }
        persistUndoable(before, removalName(chosen.size()));
        return chosen.size();
    }

    /** Puts the full paths of the selected items on the clipboard, one per line. Returns how many. */
    int copyPathsOfSelected() {
        List<ShelfItem> chosen = selectedItems();
        if (chosen.isEmpty()) {
            return 0;
        }
        StringBuilder text = new StringBuilder();
        for (ShelfItem item : chosen) {
            if (text.length() > 0) {
                text.append(System.lineSeparator());
            }
            text.append(item.getPath());
        }
        clipboard.accept(text.toString());
        return chosen.size();
    }

    /**
     * Pins the selected items if any of them is not pinned yet, otherwise unpins them, and keeps
     * them selected. Returns false if nothing was selected.
     */
    boolean togglePinSelected() {
        List<ShelfItem> chosen = selectedItems();
        if (chosen.isEmpty()) {
            return false;
        }
        boolean pin = Pinning.shouldPin(items(), chosen);
        setModelItems(Pinning.withPinned(items(), chosen, pin));
        List<Integer> rows = new ArrayList<>();
        for (int i = 0; i < shown.size(); i++) {
            if (chosen.contains(shown.get(i))) {
                rows.add(i);
            }
        }
        list.setSelectedIndices(rows.stream().mapToInt(Integer::intValue).toArray());
        persist();
        return true;
    }

    /**
     * What to hand to another program when the selection is dragged out: the files that still
     * exist. Null (which cancels the drag) if there are none.
     */
    Transferable exportSelected() {
        List<File> files = new ArrayList<>();
        for (ShelfItem item : selectedItems()) {
            if (item.exists()) {
                files.add(item.getPath().toFile());
            }
        }
        return files.isEmpty() ? null : new FileTransferable(files.toArray(new File[0]));
    }

    // ---- tidying up ------------------------------------------------------------------

    /** Sorts the whole shelf A to Z (pinned items stay on top). Not while a search hides rows. */
    boolean sortByName() {
        return tidy(ShelfSort.byName(items()), "Sort A-Z");
    }

    /** Sorts folders before files, each A to Z (pinned items stay on top). Not while searching. */
    boolean sortFoldersFirst() {
        return tidy(ShelfSort.foldersFirst(items()), "Folders first");
    }

    /**
     * How many items are known to be gone. Uses the answers the background lookups already have,
     * so building the menu never waits on a dead drive; an item not looked up yet counts as there.
     */
    int missingCount() {
        int count = 0;
        for (ShelfItem item : Collections.list(model.elements())) {
            if (missing.get(item.getPath())) {
                count++;
            }
        }
        return count;
    }

    // ---- the status line under the title -----------------------------------------------

    /** Runs whenever what the status line says may have changed (on the screen thread). */
    void setOnChanged(Runnable action) {
        this.onChanged = action;
    }

    /**
     * "Drag files or folders here" on an empty shelf, otherwise how many items there are: "12
     * items", "3 of 12 items" while a search hides some, with ", 2 not found" when shown items
     * are known to be gone. Uses what is already known, so it never waits for the disk.
     */
    String statusText() {
        if (model.isEmpty()) {
            return "Drag files or folders here";
        }
        StringBuilder text = new StringBuilder();
        if (shown.size() == model.size()) {
            text.append(plural(model.size(), "item"));
        } else {
            text.append(shown.size()).append(" of ").append(plural(model.size(), "item"));
        }
        int gone = 0;
        for (int i = 0; i < shown.size(); i++) {
            if (missing.get(shown.get(i).getPath())) {
                gone++;
            }
        }
        if (gone > 0) {
            text.append(", ").append(gone).append(" not found");
        }
        return text.toString();
    }

    /** Removes every item whose file or folder is gone. Returns how many went (0 while searching). */
    int removeMissing() {
        if (isSearching()) {
            return 0;
        }
        List<ShelfItem> before = items();
        List<ShelfItem> gone = ShelfSort.missing(before);
        if (gone.isEmpty()) {
            return 0;
        }
        List<ShelfItem> kept = new ArrayList<>(before);
        kept.removeAll(gone);
        tidy(kept, "remove missing items");
        return gone.size();
    }

    // ---- undo ------------------------------------------------------------------------

    boolean canUndo() {
        return undoSnapshot != null;
    }

    /** "Undo Sort A-Z", "Undo remove 3 items", or just "Undo" when there is nothing to undo. */
    String undoMenuText() {
        return canUndo() ? "Undo " + undoWhat : "Undo";
    }

    /**
     * Puts the shelf back the way it was before the last removal, sort or clean-up. Items that
     * come back are selected, so it is easy to see what returned. Works once.
     */
    boolean undo() {
        if (undoSnapshot == null) {
            return false;
        }
        List<ShelfItem> restored = new ArrayList<>(undoSnapshot);
        List<ShelfItem> returning = new ArrayList<>(restored);
        returning.removeAll(items());
        setModelItems(restored);
        prefetch(returning);
        persist(); // forgets the snapshot, so undo works once
        List<Integer> rows = new ArrayList<>();
        for (int i = 0; i < shown.size(); i++) {
            if (returning.contains(shown.get(i))) {
                rows.add(i);
            }
        }
        if (!rows.isEmpty()) {
            list.setSelectedIndices(rows.stream().mapToInt(Integer::intValue).toArray());
            list.ensureIndexIsVisible(rows.get(0));
        }
        return true;
    }

    private boolean tidy(List<ShelfItem> after, String what) {
        List<ShelfItem> before = items();
        if (isSearching() || after.equals(before)) {
            return false;
        }
        setModelItems(after);
        persistUndoable(before, what);
        return true;
    }

    /** Saves a change that undo can take back, remembering the shelf as it was before. */
    private void persistUndoable(List<ShelfItem> before, String what) {
        persist(); // clears any older undo
        undoSnapshot = new ArrayList<>(before);
        undoWhat = what;
    }

    private static String removalName(int count) {
        return count == 1 ? "remove" : "remove " + count + " items";
    }

    /** The menu with sorting, clean-up and undo. */
    JPopupMenu buildTidyMenu() {
        JPopupMenu menu = new JPopupMenu();
        menu.add(menuItem("Add files or folders...", true, this::addWithDialog));
        menu.add(menuItem("Paste from clipboard", true, this::pasteFromClipboard));
        menu.addSeparator();
        boolean canSort = !isSearching() && model.size() > 1;
        int missing = missingCount();
        menu.add(menuItem("Sort A-Z", canSort, this::sortByName));
        menu.add(menuItem("Folders first", canSort, this::sortFoldersFirst));
        menu.add(menuItem(
                missing == 0 ? "No missing items" : "Remove " + missing + " missing item" + (missing == 1 ? "" : "s"),
                missing > 0 && !isSearching(), this::removeMissing));
        menu.addSeparator();
        menu.add(menuItem(undoMenuText(), canUndo(), this::undo));
        menu.addSeparator();
        menu.add(menuItem("Export shelf...", !model.isEmpty(), this::exportWithDialog));
        menu.add(menuItem("Import shelf...", true, this::importWithDialog));
        menuExtras.accept(menu);
        return menu;
    }

    /** Shows the tidy-up menu just below a component (the header button). */
    void showTidyMenu(Component below) {
        buildTidyMenu().show(below, 0, below.getHeight());
    }

    boolean isSearching() {
        return !query.isBlank();
    }

    void setOpener(PathOpener opener) {
        this.opener = opener;
    }

    // ---- internals ------------------------------------------------------------------

    /** Restores the saved shelf. Files that have since gone missing stay listed, dimmed. */
    private void loadSaved() {
        List<ShelfItem> loaded = new ArrayList<>();
        for (ShelfStorage.Entry entry : storage.loadEntries()) {
            ShelfItem item = new ShelfItem(entry.path, entry.pinned, entry.label);
            if (!loaded.contains(item)) {
                loaded.add(item);
            }
        }
        // A hand-edited file may list a pinned item after unpinned ones: pinned items go first.
        setModelItems(Pinning.normalized(loaded));
        prefetch(loaded);
    }

    /**
     * Starts looking up icons and file status in the background straight away, so by the time the
     * shelf is opened and painted the answers are usually ready.
     */
    private void prefetch(List<ShelfItem> items) {
        for (ShelfItem item : items) {
            missing.get(item.getPath());
            icons.get(item.getPath());
            details.get(item.getPath());
        }
    }

    private void repaintSoon() {
        SwingUtilities.invokeLater(() -> {
            list.repaint();
            onChanged.run(); // a file may just have been found missing
        });
    }

    /** The tooltip for a row. Uses what is already known, so it never waits for the disk. */
    /** The path, and under it what the file is, how big and when it changed, once that is known. */
    private String tooltipFor(ShelfItem item) {
        Path path = item.getPath();
        if (missing.get(path)) {
            return path + "  (not found)";
        }
        FileDetails known = details.get(path);
        if (known.equals(FileDetails.UNKNOWN)) {
            return path.toString();
        }
        // Two lines need HTML, so the text has to be escaped: "&" is common in file names.
        return "<html>" + escapeHtml(path.toString()) + "<br>"
                + escapeHtml(known.describe(path, ZoneId.systemDefault())) + "</html>";
    }

    private static String escapeHtml(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** An icon-sized space, shown until the real icon has been fetched. */
    private static final class BlankIcon implements Icon {
        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            // nothing to draw
        }

        @Override
        public int getIconWidth() {
            return 16;
        }

        @Override
        public int getIconHeight() {
            return 16;
        }
    }

    /** Replaces everything on the shelf with the given items, in that order. */
    private void setModelItems(List<ShelfItem> newItems) {
        model.clear();
        newItems.forEach(model::addElement);
        refresh();
    }

    private void persist() {
        undoSnapshot = null; // every change makes an older undo stale (undoable ones set a new one)
        try {
            storage.saveEntries(entriesOf(items()));
        } catch (IOException e) {
            // A failed save must never break the shelf; the items are still in memory.
            System.err.println("Quick Shelf: could not save the shelf: " + e.getMessage());
        }
    }

    /** Rebuilds the displayed rows from the full shelf and the search, keeping the selection if it survives. */
    private void refresh() {
        List<ShelfItem> selected = list.getSelectedValuesList();
        shown.clear();
        for (ShelfItem item : Collections.list(model.elements())) {
            if (ShelfFilter.matches(item, query)) {
                shown.addElement(item);
            }
        }
        // Keep every selected item that is still shown selected.
        List<Integer> rows = new ArrayList<>();
        for (int i = 0; i < shown.size(); i++) {
            if (selected.contains(shown.get(i))) {
                rows.add(i);
            }
        }
        if (!rows.isEmpty()) {
            list.setSelectedIndices(rows.stream().mapToInt(Integer::intValue).toArray());
        }
        onChanged.run();
    }

    /** Displayed row under the mouse, or -1 if the pointer is on empty space. */
    private int rowAt(MouseEvent event) {
        int index = list.locationToIndex(event.getPoint());
        if (index < 0 || !list.getCellBounds(index, index).contains(event.getPoint())) {
            return -1;
        }
        return index;
    }

    private void showMenuIfPopup(MouseEvent e) {
        if (!e.isPopupTrigger()) {
            return;
        }
        int index = rowAt(e);
        if (index < 0) {
            // Right-click on the empty space below the items: the tidy-up menu.
            buildTidyMenu().show(list, e.getX(), e.getY());
            return;
        }
        buildItemMenu(index).show(list, e.getX(), e.getY());
    }

    /**
     * The right-click menu for a displayed row. Right-clicking a row outside the selection
     * selects just that row first; a right-click inside the selection keeps all of it.
     */
    JPopupMenu buildItemMenu(int index) {
        if (!list.isSelectedIndex(index)) {
            list.setSelectedIndex(index);
        }
        JPopupMenu menu = new JPopupMenu();
        int count = selectedCount();
        if (count > 1) {
            addSelectionMenu(menu, count);
            return menu;
        }

        boolean canMove = !isSearching();
        menu.add(menuItem("Open", true, () -> openAt(index)));
        menu.add(menuItem("Show in folder", true, () -> showInFolderAt(index)));
        // The row was selected by the right-click, so Copy acts on exactly this item.
        menu.add(menuItem("Copy", !isMissingAt(index), this::copySelected));
        menu.add(menuItem("Copy path", true, () -> copyPathAt(index)));
        menu.add(menuItem("Rename...", true, () -> renameAt(index)));
        menu.addSeparator();
        menu.add(menuItem(isPinnedAt(index) ? "Unpin" : "Pin to top", true, () -> togglePinAt(index)));
        // Moving stays inside the item's group, so the first and last rows of each group cannot move further.
        boolean canMoveUp = canMove && Pinning.target(items(), index, -1) != index;
        boolean canMoveDown = canMove && Pinning.target(items(), index, 1) != index;
        menu.add(menuItem("Move up", canMoveUp, () -> moveItem(index, -1)));
        menu.add(menuItem("Move down", canMoveDown, () -> moveItem(index, 1)));
        menu.addSeparator();
        menu.add(menuItem("Remove from shelf", true, () -> removeAt(index)));
        return menu;
    }

    /** The right-click menu when several items are selected. */
    private void addSelectionMenu(JPopupMenu menu, int count) {
        boolean pin = Pinning.shouldPin(items(), selectedItems());
        menu.add(menuItem(
                count <= MAX_OPEN_AT_ONCE ? "Open " + count + " items" : "Open (select " + MAX_OPEN_AT_ONCE + " or fewer)",
                count <= MAX_OPEN_AT_ONCE, this::openSelected));
        menu.add(menuItem("Show in folder", true, this::showSelectedInFolder));
        menu.add(menuItem("Copy " + count + " items", true, this::copySelected));
        menu.add(menuItem("Copy " + count + " paths", true, this::copyPathsOfSelected));
        menu.addSeparator();
        menu.add(menuItem((pin ? "Pin " : "Unpin ") + count + " items", true, this::togglePinSelected));
        menu.addSeparator();
        menu.add(menuItem("Remove " + count + " items from shelf", true, this::removeSelected));
    }

    private static JMenuItem menuItem(String text, boolean enabled, Runnable action) {
        JMenuItem item = new JMenuItem(text);
        item.setEnabled(enabled);
        item.addActionListener(event -> action.run());
        return item;
    }

    private void bindKey(int keyCode, String name, Runnable action) {
        bindKey(keyCode, 0, name, action);
    }

    private void bindKey(int keyCode, int modifiers, String name, Runnable action) {
        list.getInputMap().put(KeyStroke.getKeyStroke(keyCode, modifiers), name);
        list.getActionMap().put(name, new AbstractAction() {
            private static final long serialVersionUID = 1L;

            @Override
            public void actionPerformed(ActionEvent e) {
                action.run();
            }
        });
    }

    private class FileDropHandler extends TransferHandler {
        private static final long serialVersionUID = 1L;

        @Override
        public int getSourceActions(JComponent component) {
            return DRAG_ACTIONS;
        }

        @Override
        protected Transferable createTransferable(JComponent component) {
            return beginDrag();
        }

        @Override
        protected void exportDone(JComponent source, Transferable data, int action) {
            endDrag();
        }

        @Override
        public boolean canImport(TransferSupport support) {
            if (dragging != null) {
                // Our own items coming back: a reorder, shown with a line between rows. Refused
                // while a search hides rows, because "between" would be ambiguous.
                if (support.isDrop()) {
                    support.setShowDropLocation(canDropToReorder());
                }
                return support.isDrop() && canDropToReorder();
            }
            if (support.isDrop()) {
                support.setShowDropLocation(false); // new files always go to the end
            }
            return support.isDataFlavorSupported(DataFlavor.javaFileListFlavor);
        }

        @Override
        public boolean importData(TransferSupport support) {
            if (!canImport(support)) {
                return false;
            }
            if (dragging != null) {
                return dropToReorder(dropGap(support)) > 0;
            }
            try {
                return addFiles(droppedFiles(support)) > 0;
            } catch (UnsupportedFlavorException | IOException e) {
                return false;
            }
        }

        /** The gap between rows the drop landed in; the empty space below the rows means the end. */
        private int dropGap(TransferSupport support) {
            TransferHandler.DropLocation location = support.getDropLocation();
            if (location instanceof JList.DropLocation) {
                int index = ((JList.DropLocation) location).getIndex();
                return index < 0 ? shown.size() : index;
            }
            return shown.size();
        }

        @SuppressWarnings("unchecked") // javaFileListFlavor always carries a List<File>
        private List<File> droppedFiles(TransferSupport support) throws UnsupportedFlavorException, IOException {
            return (List<File>) support.getTransferable().getTransferData(DataFlavor.javaFileListFlavor);
        }
    }

    /** Shows the Windows icon and the name in the current theme; missing files are dimmed. */
    private class ItemRenderer extends DefaultListCellRenderer {
        private static final long serialVersionUID = 1L;
        private static final int DOT = 8;
        /** Distance from the right edge to the number, which sits left of the pinned dot. */
        private static final int NUMBER_RIGHT = 32;

        private boolean pinned;
        private boolean selectedRow;
        /** 1 to 9 for the rows Ctrl+number opens, otherwise 0. */
        private int number;

        /** Paints a small dot at the right edge of pinned rows. */
        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (number > 0) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g2.setFont(getFont().deriveFont(getFont().getSize2D() - 2f));
                g2.setColor(selectedRow ? Color.WHITE : theme.muted);
                String digit = Integer.toString(number);
                int x = getWidth() - NUMBER_RIGHT - g2.getFontMetrics().stringWidth(digit);
                int y = (getHeight() + g2.getFontMetrics().getAscent() - g2.getFontMetrics().getDescent()) / 2;
                g2.drawString(digit, x, y);
                g2.dispose();
            }
            if (pinned) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(selectedRow ? Color.WHITE : theme.selected);
                g2.fillOval(getWidth() - DOT - 10, (getHeight() - DOT) / 2, DOT, DOT);
                g2.dispose();
            }
        }

        @Override
        public Component getListCellRendererComponent(
                JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
            super.getListCellRendererComponent(list, value, index, isSelected, false);
            ShelfItem item = (ShelfItem) value;
            pinned = item.isPinned();
            selectedRow = isSelected;
            number = index < NUMBERED_ROWS ? index + 1 : 0;
            setText(item.getDisplayName());
            setIcon(icons.get(item.getPath()));
            setIconTextGap(10);
            // Room on the right so a long name stops before the number.
            setBorder(BorderFactory.createEmptyBorder(4, 8, 4, number > 0 ? NUMBER_RIGHT + 12 : 8));
            setOpaque(true);
            setBackground(isSelected ? theme.selected : theme.panelBackground);
            if (isSelected) {
                setForeground(Color.WHITE);
            } else {
                setForeground(missing.get(item.getPath()) ? theme.muted : theme.text);
            }
            return this;
        }
    }
}
