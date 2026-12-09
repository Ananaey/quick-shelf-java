# Quick Shelf

[![tests](https://github.com/Ananaey/quick-shelf-java/actions/workflows/tests.yml/badge.svg)](https://github.com/Ananaey/quick-shelf-java/actions/workflows/tests.yml)

A slide-out sidebar for your desktop, written in plain Java (Swing, no libraries). Keep files and folders in one place and open them with a double-click.

Click the thin tab on the right edge of the screen (or the tray icon) to slide the shelf open or closed.

## Download (Windows)

1. Get the latest `QuickShelf-...-windows.zip` from the [Releases](https://github.com/Ananaey/quick-shelf-java/releases) page.
2. Unzip it anywhere.
3. Run `QuickShelf\QuickShelf.exe`.

Java is already bundled, so you do not need to install anything. The app is not code-signed, so Windows SmartScreen may say "unknown publisher": choose **More info**, then **Run anyway**.

## Use

- **Add:** drag files or folders from Explorer onto the open shelf, or choose **Add files or folders...** in the ⋮ menu to pick them in a window. An empty shelf, or a search with no matches, says what to do instead of showing a blank space.
- **Paste:** copy files in Explorer (Ctrl+C), then click the shelf list and press **Ctrl+V** (or use **Paste from clipboard** in the menu). Text with one path per line works too, including Windows' "Copy as path". Paths that do not exist, and relative paths, are skipped. The clipboard is only read when you paste.
- **Open:** double-click an item, or select it and press Enter. Press **Ctrl+Enter** to show the selected items in their folders instead (one window per folder, up to 10); the shelf stays open. The right-click menu has the same **Show in folder**, also for several items.
- **Back up and move:** **Export shelf...** in the ⋮ menu saves the whole shelf (with pins and names) to a text file you choose, and **Import shelf...** adds the items from such a file, on this computer or a new one. Import only adds: items already on the shelf keep what they have, files that do not exist on this computer are skipped (and counted in the message), and the whole import can be undone. The file you pick is only read, never changed.
- **Get out of the way:** tick **Close after opening** in the ⋮ menu and the shelf slides shut once you open something, with the search cleared for next time. It stays open if nothing could be opened (a missing file) and when you only use **Show in folder**. Off unless you turn it on, and remembered.
- **Rename:** select an item and press **F2** (or right-click, **Rename...**) to give it a short display name of your own, such as "Budget" for `Q3_final_v7.xlsx`. Only the name on the shelf changes: the file itself is never renamed. Leave the box empty to go back to the file name. Search finds an item by either name, and sorting follows the name you see.
- **Tidy up:** the ⋮ button in the header (or a right-click on the empty space below the items) has **Sort A-Z** (numbers count by value, so `file2` comes before `file10`), **Folders first**, **Remove N missing items** (files that no longer exist), and **Undo** for the last one of those. Pinned items always stay on top. These are switched off while a search is active.
- **Select several:** Ctrl-click or Shift-click to pick more than one item, or press Ctrl+A for all of them. Then Enter opens them all (up to 10 at once), Delete removes them, and the right-click menu can copy all their paths (one per line), pin or unpin them together, or remove them. Dragging out takes the whole selection.
- **Copy:** select items and press **Ctrl+C** (or right-click, **Copy**), then paste into an Explorer folder to copy the files there, or into a chat, an email or a text box to attach them or get their paths, depending on what that program accepts. Items whose file is gone are left out. Your shelf and the original files are not changed.
- **Undo:** removed something by mistake? Press **Ctrl+Z** in the list (or use **Undo** in the ⋮ menu) and it comes back in its old place, still pinned and with its name, and selected so you can see it. The menu says what it will undo ("Undo remove 3 items", "Undo Sort A-Z"). Only the last removal, drag or tidy-up can be undone, and adding, renaming, pinning or moving an item by menu or keyboard afterwards clears it, so undo never jumps back over something you did later.
- **Drag out:** drag an item from the shelf into an email, a chat window or an Explorer folder. It is always copied, never moved, so your original file stays where it was.
- **More:** right-click an item for Open, Show in folder, Copy, Copy path, Rename..., Pin to top, Move up, Move down and Remove. Delete also removes.
- **Reorder:** drag an item (or a whole selection) up or down inside the shelf and let go where the line shows. Or press **Alt+Up** / **Alt+Down** to move the selected items one row. Pinned items stay on top: an unpinned item dropped among the pinned ones stops just below them, and the other way round. Reordering is switched off while a search is active. A drag can be undone with Ctrl+Z.
- **Pin:** pinned items stay at the top of the shelf, marked with a blue dot. Move up and Move down work inside the pinned group and inside the rest, so a pinned item never drifts down.
- **Search:** type in the box at the top. The box is ready to type in as soon as the shelf opens.
- **Details on hover:** rest the mouse on an item to see its full path and, below it, what it is, its size and when it last changed. Folders show no size, because adding up everything inside can take minutes. These are looked up in the background, so they never make the shelf wait.
- **Number shortcuts:** the first nine rows show a small number. **Ctrl+1** to **Ctrl+9** open that row from anywhere in the shelf, even while you are typing in the search box, so a search like "bud" then Ctrl+1 is quick. The numbers follow what is on screen: while a search is active they count the matches.
- **Keyboard only:** type to search, press **Enter** to open the first match, **Down** to move into the list (then Enter opens, Delete removes), **Ctrl+F** to get back to the search box, and **Escape** to clear the search and then close the shelf.
- **Theme:** the half-filled circle switches light and dark, and the app remembers your choice. Until you pick one it follows your Windows setting.
- **Tray icon:** left-click shows or hides the shelf. Right-click for **Start with Windows** and **Quit**.
- **Never freezes on a dead drive:** whether a file still exists, and its icon, are looked up on background threads. A file on a network share that is switched off no longer freezes the shelf: its row looks normal until the answer arrives, then shows as "(not found)". A file that disappears is noticed within a few seconds.
- **Long names** are shortened with "..." to fit the shelf; hover to see the full path.
- **Status line:** under the title the shelf says how many items it holds ("12 items", "3 of 12 items" during a search) and how many are known to be gone (", 2 not found").
- **Resize:** drag the left edge of the open shelf to make it wider or narrower (240 to 640 px, and never more than half the screen). It remembers the width. On a narrower screen it shrinks to fit and goes back to your width on a bigger one.
- **Fits your screen:** the shelf shrinks on short screens so it is never cut off, and it re-checks the screen every couple of seconds and every time it opens, so docking a laptop, changing resolution or scaling, or moving the taskbar does not leave it off-screen.
- **One copy at a time:** starting Quick Shelf again (for example from the Start menu while it is already in the tray) does not open a second one. The copy that is already running slides the shelf open and the new one exits. It uses a port on this computer only (47831), and if another program owns that port Quick Shelf still runs.

Your shelf is saved in `%APPDATA%\QuickShelf\shelf.txt`, one path per line, with `[pinned]` in front of pinned ones and your display name after the path (separated by a tab). Your theme choice, shelf width and menu option are in `settings.properties` in the same folder (delete that file to go back to following Windows and the default width).

## Run from source

```
run.bat
```

Needs JDK 17 or newer.

## Test

```
.\test.bat
```

The suite runs twice: once normally (the window and tray smoke tests briefly open real windows and put an icon in the tray), then again with no display, which is how GitHub Actions runs it. The smoke tests skip themselves when there is no display.

## Build the portable app

```
package.bat 1.0.0
```

This makes `dist\QuickShelf\QuickShelf.exe` (with its own Java runtime) and a zip next to it. It needs JDK 17 or newer, which includes `jpackage`.

## Publish a release

Push a version tag and GitHub builds and publishes the zip by itself:

```
git tag v0.2.0
git push origin v0.2.0
```

## Roadmap

- [x] Day 1: frameless always-on-top panel, edge handle, slide animation
- [x] Day 2: drag files and folders in from Explorer (shown with their Windows icons)
- [x] Day 3: double-click (or Enter) to open, right-click menu (Open, Show in folder, Move up/down, Remove), Delete key removes
- [x] Day 4: save the shelf between runs (`%APPDATA%\QuickShelf\shelf.txt`, one path per line)
- [x] Day 5: light and dark themes (follows Windows, toggle button in the header) and a search box; keyboard input fixed
- [x] Day 6: system tray icon (left-click shows or hides the shelf; right-click for "Start with Windows" and "Quit")
- [x] Day 7: portable Windows app built with `jpackage` and published as a GitHub Release
- [x] Day 8: remember the chosen theme between runs
- [x] Day 9: pinned items
- [x] Day 10: drag items out of the shelf (copy only) and a Copy path menu item
- [x] Day 11: keyboard control (Ctrl+F, Enter to open the first match, Down, Escape), tested with real key events
- [x] Day 12: only one copy runs at a time; starting it again opens the running one
- [x] Day 13: the shelf fits short screens and follows screen changes (docking, resolution, taskbar)
- [x] Day 14: select several items (Ctrl/Shift-click, Ctrl+A) to open, pin, copy paths, remove or drag out together
- [x] Day 15: tidy-up menu: sort A-Z (natural order), folders first, remove missing items, undo
- [x] Day 16: drag the left edge to resize the shelf; the width is remembered
- [x] Day 17: file status and icons are looked up in the background, so a dead network drive cannot freeze the shelf
- [x] Day 18: give items a display name of your own (F2 or right-click, Rename...)
- [x] Day 19: paste files or paths from the clipboard (Ctrl+V or the menu)
- [x] Day 20: undo a removal with Ctrl+Z (or the menu), which names what it will undo
- [x] Day 21: copy items with Ctrl+C (or the menu) and paste them into Explorer, a chat or a text box
- [x] Day 22: drag items to a new place inside the shelf, or move them with Alt+Up / Alt+Down
- [x] Day 23: optional "Close after opening", remembered between runs
- [x] Day 24: Ctrl+1 to Ctrl+9 open the first nine rows, which show their numbers
- [x] Day 25: export the shelf to a file and import it back (backup, or moving to a new PC)
- [x] Day 26: the tooltip shows type, size and date changed
- [x] Day 27: "Add files or folders..." in the menu, and helpful text when the list is empty
- [x] Day 28: a live status line (item count, not found), tidier header buttons, and the tidy-up menu no longer asks the disk about every file
- [x] Day 29: Ctrl+Enter shows the selected items in their folders (also for several at once)
- [ ] Later: named groups, a real installer (needs WiX), code signing
