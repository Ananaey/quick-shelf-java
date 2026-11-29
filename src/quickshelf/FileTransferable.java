package quickshelf;

import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.io.File;
import java.util.List;

/**
 * Files handed to another program, by dragging them out or by copying them (Ctrl+C): a list of
 * files, in the format Explorer, mail clients and chat windows all understand.
 *
 * <p>A copy also offers the full paths as plain text (one per line), so pasting into a text box,
 * a terminal or a notes app gives the paths instead of nothing. A drag offers only the files, so
 * dropping onto a program that takes both still gets the files.
 */
public final class FileTransferable implements Transferable {
    private static final DataFlavor[] FILES_ONLY = {DataFlavor.javaFileListFlavor};
    private static final DataFlavor[] FILES_AND_TEXT = {DataFlavor.javaFileListFlavor, DataFlavor.stringFlavor};

    private final List<File> files;
    private final boolean withText;

    /** Only the files (for dragging out). */
    public FileTransferable(File... files) {
        this(false, files);
    }

    private FileTransferable(boolean withText, File... files) {
        this.files = List.of(files);
        this.withText = withText;
    }

    /** The files, and their paths as text (for the clipboard). */
    public static FileTransferable forClipboard(List<File> files) {
        return new FileTransferable(true, files.toArray(new File[0]));
    }

    @Override
    public DataFlavor[] getTransferDataFlavors() {
        return (withText ? FILES_AND_TEXT : FILES_ONLY).clone();
    }

    @Override
    public boolean isDataFlavorSupported(DataFlavor flavor) {
        return DataFlavor.javaFileListFlavor.equals(flavor) || (withText && DataFlavor.stringFlavor.equals(flavor));
    }

    @Override
    public Object getTransferData(DataFlavor flavor) throws UnsupportedFlavorException {
        if (DataFlavor.javaFileListFlavor.equals(flavor)) {
            return files;
        }
        if (withText && DataFlavor.stringFlavor.equals(flavor)) {
            return text();
        }
        throw new UnsupportedFlavorException(flavor);
    }

    /** The full paths, one per line, in the same order as the files. */
    String text() {
        StringBuilder text = new StringBuilder();
        for (File file : files) {
            if (text.length() > 0) {
                text.append(System.lineSeparator());
            }
            text.append(file.getAbsolutePath());
        }
        return text.toString();
    }
}
