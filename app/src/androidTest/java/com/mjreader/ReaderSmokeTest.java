package com.mjreader;

import android.app.*;
import android.content.*;
import android.content.pm.ActivityInfo;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.*;
import java.util.Objects;
import java.util.Locale;
import java.util.zip.*;
import android.view.accessibility.AccessibilityNodeInfo;
import org.json.*;

public class ReaderSmokeTest extends Instrumentation {
    private String updateFixture, searchMode;
    private volatile boolean watchStartup;
    private volatile java.util.concurrent.CountDownLatch holdLibrary;
    private android.animation.ValueAnimator startupReveal;
    private boolean captureReaderPanel, sheetsOnly, navigationOnly, settingsOnly;
    private boolean updatesOnly, visualOnly, sampleOnly, readerOnly, benchmarkOnly, catalogOnly, liveCatalog, adaptiveOnly, motionOnly, showcaseOnly;
    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        searchMode = arguments == null ? null : arguments.getString("search");
        showcaseOnly = arguments != null && arguments.getString("showcase", "false").equals("true");
        captureReaderPanel = arguments != null && arguments.getString("readerPanel", "false").equals("true");
        settingsOnly = arguments != null && arguments.getString("settings", "false").equals("true");
        navigationOnly = arguments != null && arguments.getString("navigation", "false").equals("true");
        sheetsOnly = arguments != null && arguments.getString("sheets", "false").equals("true");
        motionOnly = arguments != null && arguments.getString("motion", "false").equals("true");
        adaptiveOnly = arguments != null && arguments.getString("adaptive", "false").equals("true");
        catalogOnly = arguments != null && arguments.getString("catalog", "false").equals("true");
        liveCatalog = arguments != null && arguments.getString("live", "false").equals("true");
        benchmarkOnly = arguments != null && arguments.getString("benchmark", "false").equals("true");
        readerOnly = arguments != null && arguments.getString("reader", "false").equals("true");
        sampleOnly = arguments != null && arguments.getString("sample", "false").equals("true");
        visualOnly = arguments != null && arguments.getString("visual", "false").equals("true");
        updateFixture = arguments == null ? null : arguments.getString("updateApk");
        updatesOnly = arguments != null && arguments.getString("updates", "false").equals("true");
        start();
    }
    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            Context context = getTargetContext();
            AppUpdates.prefs(context).edit().putBoolean("automatic", false).commit();
            seedDiscovery(context);
            if (searchMode != null) {
                new CatalogCheck(this).run(false, searchMode);
                result.putString("stream", "PASS: unified Russian search, grouping, partial results, exact file selection and inline import\n");
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (settingsOnly) {
                settingsCheck(context);
                result.putString("stream", "PASS: quick appearance, swipe cue, page preview taps and swipes, live previews, manual brightness, pace trial, nested pauses, library and two-pane settings\n");
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (navigationOnly) {
                MainActivity home = startStableMain(context);
                try { swipeNavigationCheck(home); }
                finally { runOnMainSync(home::finish); }
                mainNavigationCheck(context);
                result.putString("stream", "PASS: catalog drag and cancellation, destination handoff, system Back, carousel, keyboard and reduced motion\n");
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (sheetsOnly) {
                readerSheetsCheck(context);
                result.putString("stream", "PASS: translation attribution, retry and reading position, plus live size preview across reader layouts\n");
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (updatesOnly) { new UpdateCheck(this).run(updateFixture); result.putString("stream", "PASS: OTA release selection, checksum/signature/version rejection, daily check limit, themed UI and persisted download cancellation\n"); finish(Activity.RESULT_OK, result); return; }
            if (showcaseOnly) { showcase(); result.putString("stream", "PASS: original demonstration screenshots\n"); finish(Activity.RESULT_OK, result); return; }
            if (motionOnly) { startupCheck(context); bookTransitionCheck(context); navigationMotionCheck(context); pagesCheck(); result.putString("stream", "PASS: startup reveal, book opening and closing, tab motion, theme wipe, reader controls motion, rapid reversals, anchors, page swipes, edge taps, page slides, phone/spread, light/dark, large fonts and reduced motion\n"); finish(Activity.RESULT_OK, result); return; }
            if (adaptiveOnly) { narrowScreenCheck(); adaptiveCheck(); pagesCheck(); result.putString("stream", "PASS: narrow 320/360 dp and Flip 7 proportions, RU/EN labels, phone/Fold/tablet resize, grid, reader position/fullscreen, EPUB illustration repair, exact page seams, one/two-page reflow, catalog retention, hover/focus and touch targets\n"); finish(Activity.RESULT_OK, result); return; }
            if (catalogOnly) { new CatalogCheck(this).run(liveCatalog); result.putString("stream", "PASS: OPDS failover, HTTPS EPUB download, cover/chapters import, cancellation/retry, background import, themed UI and recreation\n"); finish(Activity.RESULT_OK, result); return; }
            if (benchmarkOnly) {
                benchmarkCheck(result);
                finish(Activity.RESULT_OK, result); return;
            }
            if (readerOnly) {
                readerCheck();
                result.putString("stream", "PASS: bounded text windows, long-press book menu, typography, Dusk, quotes, volume/arrow paging, fullscreen anchor and search keyboard\n");
                finish(Activity.RESULT_OK, result); return;
            }
            if (sampleOnly) {
                sampleCheck();
                result.putString("stream", "PASS: supplied EPUB cover, 63 chapter anchors, legacy metadata repair, duplicate detection and reading position\n");
                finish(Activity.RESULT_OK, result); return;
            }
            if (visualOnly) {
                noteSpotlightCheck();
                visualCheck();
                result.putString("stream", "PASS: themed library grid, settings, custom menus and scrollable actions\n");
                finish(Activity.RESULT_OK, result);
                return;
            }
            Books store = new Books(context);
            for (Books.Book book : store.list()) {
                if (new ReadingText(book.text()).words.isEmpty()) throw new AssertionError("Empty book");
            }
            String text = "Привет, мир! Hello, world! Ёж идёт домой. Don't stop. Run " + System.currentTimeMillis();
            checkImport(store, "mj-test-utf8.txt", text.getBytes(StandardCharsets.UTF_8), text);
            checkImport(store, "mj-test-cp1251.txt", (text + " CP").getBytes(Charset.forName("windows-1251")), text + " CP");
            checkImport(store, "mj-test-utf16.txt", (text + " UTF16").getBytes(StandardCharsets.UTF_16), text + " UTF16");
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(buffer)) {
                entry(zip, "META-INF/container.xml", "<?xml version='1.0'?><!DOCTYPE container SYSTEM 'https://invalid.example/unreachable.dtd'><container xmlns='urn:oasis:names:tc:opendocument:xmlns:container'><rootfiles><rootfile full-path='OPS/book.opf'/></rootfiles></container>");
                entry(zip, "OPS/book.opf", "<package xmlns='http://www.idpf.org/2007/opf'><metadata xmlns:dc='http://purl.org/dc/elements/1.1/'><dc:title>Emulator EPUB</dc:title></metadata><manifest><item id='b' href='second.xhtml'/><item id='a' href='first.xhtml'/><item id='nav' href='nav.xhtml' properties='nav'/><item id='cover' href='cover.png' properties='cover-image'/></manifest><spine><itemref idref='a'/><itemref idref='b'/></spine></package>");
                entry(zip, "OPS/first.xhtml", "<html><body><h1>Первая глава</h1><p>Первая глава. First chapter. " + text + "</p></body></html>");
                entry(zip, "OPS/nav.xhtml", "<html xmlns='http://www.w3.org/1999/xhtml' xmlns:epub='http://www.idpf.org/2007/ops'><body><nav epub:type='toc'><ol><li><a href='first.xhtml'>Начало</a></li><li><a href='second.xhtml#second'>Продолжение</a></li></ol></nav></body></html>");
                android.graphics.Bitmap cover = android.graphics.Bitmap.createBitmap(10, 20, android.graphics.Bitmap.Config.ARGB_8888);
                cover.eraseColor(android.graphics.Color.GREEN);
                zip.putNextEntry(new ZipEntry("OPS/cover.png"));
                cover.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, zip);
                zip.closeEntry();
                entry(zip, "OPS/second.xhtml", "<html><body><p id='second'>Вторая глава. Second chapter.</p></body></html>");
            }
            Books.Book epub = checkImport(store, "mj-test.epub", buffer.toByteArray(), "Первая глава.");
            if (epub.text().indexOf("Первая") >= epub.text().indexOf("Вторая")) throw new AssertionError("Spine order");
            verifyCoverVariants(epub.cover());
            fb2Check(store, epub.cover());
            openingAndNotesCheck(store);
            if (epub.cover() == null || !epub.chapters().get(0).title().equals("Начало")) throw new AssertionError("EPUB cover/navigation");
            if (epub.chapters().size() != 2 || epub.chapters().get(1).offset() <= 0) throw new AssertionError("Chapter positions");
            try { checkImport(store, "duplicate.epub", buffer.toByteArray(), "Первая глава."); throw new AssertionError("Duplicate accepted"); }
            catch (Books.DuplicateBook expected) {}
            File legacyFile = new File(context.getFilesDir(), "books/" + epub.id() + ".json");
            JSONObject legacy = new JSONObject(new String(java.nio.file.Files.readAllBytes(legacyFile.toPath()), StandardCharsets.UTF_8));
            legacy.remove("cover"); // Retain fingerprint to reproduce blocked cover repair in 0.4.0.
            java.nio.file.Files.write(legacyFile.toPath(), legacy.toString().getBytes(StandardCharsets.UTF_8));
            Books.Book upgraded = checkImport(store, "legacy-upgrade.epub", buffer.toByteArray(), "Первая глава.");
            if (!upgraded.id().equals(epub.id()) || !upgraded.text().equals(epub.text()) || upgraded.chapters().size() != 2)
                throw new AssertionError("Legacy enrichment changed identity/text");
            JSONObject missingNavigation = new JSONObject(new String(java.nio.file.Files.readAllBytes(legacyFile.toPath()), StandardCharsets.UTF_8));
            missingNavigation.remove("chapters");
            java.nio.file.Files.write(legacyFile.toPath(), missingNavigation.toString().getBytes(StandardCharsets.UTF_8));
            Books.Book navigationRepair = checkImport(store, "navigation-repair.epub", buffer.toByteArray(), "Первая глава.");
            if (!navigationRepair.id().equals(epub.id()) || !navigationRepair.chapters().equals(epub.chapters())
                    || !java.util.Arrays.equals(navigationRepair.cover(), epub.cover()))
                throw new AssertionError("Cover blocked chapter repair");
            android.content.SharedPreferences prefs = context.getSharedPreferences("reader", 0);
            prefs.edit().putBoolean("grid", true).remove("favorite.demo-en").remove("options.demo-en").remove("options.demo-ru").putInt("anchor.demo-en", 0).putInt("anchor.demo-ru", 0).putString("options", "{\"countdown\":false}").apply();
            MainActivity activity = startStableMain(context, true);
            waitForIdleSync();
            awaitField(activity, "librarySearch");
            // Reimport is an action on this book, not a second unrestricted Add book flow.
            Uri repairSource = createDocument("repair-menu.epub", buffer.toByteArray());
            Uri wrongSource = createDocument("different-book.txt", "This is a different edition and must not be added.".getBytes(StandardCharsets.UTF_8));
            int beforeReimport = store.list().size();
            try {
                try { store.importBook(wrongSource, epub.id()); throw new AssertionError("Different book accepted for repair"); }
                catch (Books.DifferentBook expected) { }
                if (store.list().size() != beforeReimport) throw new AssertionError("Rejected repair added a book");
                JSONObject damaged = new JSONObject(new String(java.nio.file.Files.readAllBytes(legacyFile.toPath()), StandardCharsets.UTF_8));
                damaged.remove("cover");
                java.nio.file.Files.write(legacyFile.toPath(), damaged.toString().getBytes(StandardCharsets.UTF_8));
                prefs.edit().putInt("anchor." + epub.id(), 73).putString("bookmarks." + epub.id(), "[{\"offset\":73,\"note\":\"Keep me\"}]").commit();
                IntentFilter documentPicker = new IntentFilter(Intent.ACTION_OPEN_DOCUMENT);
                documentPicker.addCategory(Intent.CATEGORY_OPENABLE);
                documentPicker.addDataType("*/*");
                ActivityMonitor picker = addMonitor(documentPicker,
                        new ActivityResult(Activity.RESULT_OK, new Intent().setData(repairSource)), true);
                try {
                    runOnMainSync(() -> invoke(activity, "bookMenu", new Class[]{Books.Book.class}, epub));
                    clickSystem("Manage book");
                    capture("book-reimport-menu");
                    clickSystem("Reimport");
                    for (int i = 0; i < 100; i++) {
                        waitForIdleSync();
                        if (picker.getHits() > 0 && !(boolean) field(activity, "importing") && field(activity, "current") != null) break;
                        Thread.sleep(100);
                    }
                    if (picker.getHits() != 1) throw new AssertionError("Reimport did not open the document picker");
                } finally { removeMonitor(picker); }
                Books.Book repaired = (Books.Book) field(activity, "current");
                if (repaired == null || !repaired.id().equals(epub.id()) || !repaired.text().equals(epub.text()) || repaired.cover() == null
                        || store.list().size() != beforeReimport || prefs.getInt("anchor." + epub.id(), 0) != 73
                        || !prefs.getString("bookmarks." + epub.id(), "").contains("Keep me"))
                    throw new AssertionError("Reimport menu failed to preserve the book or restore metadata");
                focusChapterCheck(activity, repaired);
                runOnMainSync(() -> invoke(activity, "library"));
                ActivityMonitor canceled = addMonitor(documentPicker, new ActivityResult(Activity.RESULT_CANCELED, null), true);
                try {
                    runOnMainSync(() -> invoke(activity, "bookMenu", new Class[]{Books.Book.class}, epub));
                    clickSystem("Manage book");
                    clickSystem("Reimport"); waitForIdleSync();
                    if (field(activity, "reimportId") != null || (boolean) field(activity, "importing"))
                        throw new AssertionError("Canceled reimport left pending state");
                } finally { removeMonitor(canceled); }
            } finally {
                context.getContentResolver().delete(repairSource, null, null);
                context.getContentResolver().delete(wrongSource, null, null);
            }
            Uri first = createDocument("bulk-one.txt", (text + " bulk-one").getBytes(StandardCharsets.UTF_8));
            Uri second = createDocument("bulk-two.txt", (text + " bulk-two").getBytes(StandardCharsets.UTF_8));
            Uri invalid = createDocument("invalid.epub", new byte[]{1, 2, 3});
            Uri third = createDocument("success-one.txt", (text + " success-one").getBytes(StandardCharsets.UTF_8));
            Uri fourth = createDocument("success-two.txt", (text + " success-two").getBytes(StandardCharsets.UTF_8));
            try {
                ClipData clip = new ClipData("Books", new String[]{"text/plain"}, new ClipData.Item(first));
                clip.addItem(new ClipData.Item(second)); clip.addItem(new ClipData.Item(invalid));
                Intent batch = new Intent();
                batch.setClipData(clip);
                runOnMainSync(() -> activity.onActivityResult(1, Activity.RESULT_OK, batch));
                for (int i = 0; i < 100 && (boolean) field(activity, "importing"); i++) Thread.sleep(100);
                if ((boolean) field(activity, "importing")) throw new AssertionError("Bulk import stuck");
                clickSystem("OK");
                if (store.list().stream().filter(book -> book.text().contains(text + " bulk-")).count() != 2)
                    throw new AssertionError("Partial batch failed");
                ClipData complete = new ClipData("Books", new String[]{"text/plain"}, new ClipData.Item(third));
                complete.addItem(new ClipData.Item(fourth));
                batch.setClipData(complete);
                runOnMainSync(() -> activity.onActivityResult(1, Activity.RESULT_OK, batch));
                awaitText(activity, "Books imported — 2");
                awaitFocusedControl("library-notice");
                if ((boolean) field(activity, "importing") || field(activity, "current") != null
                        || store.list().stream().filter(book -> book.text().contains(text + " success-")).count() != 2)
                    throw new AssertionError("Successful batch needs a non-modal count and both books");
            } finally {
                context.getContentResolver().delete(first, null, null);
                context.getContentResolver().delete(second, null, null);
                context.getContentResolver().delete(invalid, null, null);
                context.getContentResolver().delete(third, null, null);
                context.getContentResolver().delete(fourth, null, null);
            }
            runOnMainSync(() -> ((EditText) field(activity, "librarySearch")).setText("The Quiet Orbit"));
            runOnMainSync(() -> ((ListView) field(activity, "libraryList")).setSelection(1));
            awaitText(activity, "The Quiet Orbit");
            click(activity, "The Quiet Orbit");
            awaitField(activity, "reading");
            waitForIdleSync();
            switchMode(activity, true);
            assertTouchTargets(activity.getWindow().getDecorView());
            click(activity, context.getString(R.string.start));
            Thread.sleep(1100);
            click(activity, context.getString(R.string.pause));
            int advanced = (int) field(activity, "position");
            if (advanced < 1) throw new AssertionError("RSVP did not advance");
            View seekTools = activity.getWindow().getDecorView().findViewWithTag("rsvp-navigation");
            if (seekTools == null || !seekTools.isShown()) throw new AssertionError("RSVP seek tools must be visible");
            int pace = (int) field(activity, "speed");
            click(activity, "Increase pace");
            if ((int) field(activity, "speed") != Math.min(900, pace + 20))
                throw new AssertionError("RSVP pace did not increase");
            click(activity, "Decrease pace");
            if ((int) field(activity, "speed") != pace) throw new AssertionError("RSVP pace did not return to its initial value");
            click(activity, "+10 words");
            if ((int) field(activity, "position") != advanced + 10) throw new AssertionError("RSVP forward word step changed");
            click(activity, "−10 words");
            if ((int) field(activity, "position") != advanced) throw new AssertionError("RSVP backward word step changed");
            int offset = (int) field(activity, "anchor");
            click(activity, "RSVP settings");
            if (!(boolean) field(activity, "settingsOpen") || !field(activity, "settingsSection").toString().equals("RSVP"))
                throw new AssertionError("RSVP masthead settings opened the wrong screen");
            runOnMainSync(activity::onBackPressed);
            waitForIdleSync();
            if (!(boolean) field(activity, "focus") || (int) field(activity, "anchor") != offset)
                throw new AssertionError("Leaving RSVP settings lost the word position");
            switchMode(activity, false);
            waitForIdleSync();
            int before = (int) field(activity, "anchor");
            switchMode(activity, true);
            sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            awaitField(activity, "body");
            if ((boolean) field(activity, "focus") || (int) field(activity, "anchor") != before)
                throw new AssertionError("System Back must return to the same place in the book");
            passageTranslationCheck(activity, before);
            View readingProgress = (View) field(activity, "counter");
            if (readingProgress.isClickable() || readingProgress.isFocusable())
                throw new AssertionError("Reading progress must be a label");
            runOnMainSync(() -> {
                ReaderOptions options = (ReaderOptions) field(activity, "options");
                options.put("size", 30); options.put("theme", 2); options.put("margin", 24);
                invoke(activity, "changedOptions");
            });
            waitForIdleSync();
            if ((int) field(activity, "anchor") != before) throw new AssertionError("Reflow lost anchor");
            runOnMainSync(() -> invoke(activity, "jump", new Class[]{int.class}, 200));
            waitForIdleSync();
            if ((int) field(activity, "anchor") != 200) throw new AssertionError("Jump lost the requested position");
            runOnMainSync(() -> invoke(activity, "searchBook"));
            typeSystem(0, "Maya");
            clickSystemResult("Maya");
            if ((int) field(activity, "anchor") != englishText(store).indexOf("Maya")) throw new AssertionError("Book search position");
            runOnMainSync(() -> invoke(activity, "readerMenu"));
            clickSystem("Bookmarks & quotes");
            clickSystem("Add bookmark");
            typeSystem(0, "Emulator note");
            clickSystem("Save");
            awaitText(activity, "Bookmark added");
            if (new JSONArray(prefs.getString("bookmarks.demo-en", "[]")).length() == 0) throw new AssertionError("Bookmark not saved");
            runOnMainSync(() -> invoke(activity, "readerMenu"));
            clickSystem("Reading settings");
            click(activity, "This book only");
            click(activity, "Font & size");
            awaitText(activity, "This book only");
            click(activity, "Increase Text size");
            click(activity, "Increase Text size");
            if (!prefs.contains("options.demo-en")) throw new AssertionError("Book settings absent");
            if (new JSONObject(prefs.getString("options", "{}")).optInt("size") == 32) throw new AssertionError("Book settings leaked globally");
            runOnMainSync(activity::onBackPressed);
            click(activity, "This book only");
            clickSystem(activity.getString(android.R.string.cancel));
            if (new JSONObject(prefs.getString("options.demo-en", "{}")).optInt("size") != 32)
                throw new AssertionError("Cancelled reset discarded custom book settings");
            click(activity, "This book only");
            clickSystem("Restore shared settings");
            awaitText(activity, "Changes apply to all books using shared settings.");
            if (prefs.contains("options.demo-en") || ((ReaderOptions) field(activity, "options")).number("size", 0) != 30)
                throw new AssertionError("Confirmed reset did not restore shared settings");
            runOnMainSync(activity::onBackPressed);
            runOnMainSync(activity::onBackPressed);
            waitForIdleSync();
            Books.Book english = store.list().stream().filter(book -> book.id().equals("demo-en")).findFirst().get();
            runOnMainSync(() -> invoke(activity, "editBook", new Class[]{Books.Book.class}, english));
            typeSystem(0, "A very long title for an imported book — Проверка длинного названия книги");
            typeSystem(1, "Test Author");
            clickSystem("Save");
            if (!prefs.getString("title.demo-en", "").contains("Проверка")) throw new AssertionError("Rename failed");
            runOnMainSync(() -> ((EditText) field(activity, "librarySearch")).setText("Author Проверка"));
            var matched = (java.util.List<Books.Book>) field(field(activity, "adapter"), "visible");
            if (matched.stream().noneMatch(book -> book.id().equals(english.id())))
                throw new AssertionError("Shelf search must match title and author in either order");
            runOnMainSync(() -> ((EditText) field(activity, "librarySearch")).setText(""));
            prefs.edit().remove("title.demo-en").remove("author.demo-en").apply();
            runOnMainSync(() -> invoke(activity, "assignCollections", new Class[]{Books.Book.class}, english));
            clickSystem("New collection");
            clickSystem("Collection icon");
            clickSystem("Star");
            String collection = "Test collection " + System.currentTimeMillis();
            typeSystem(0, collection);
            clickSystem("Create");
            if (!prefs.getStringSet("collections.demo-en", java.util.Collections.emptySet()).contains(collection))
                throw new AssertionError("Collection assignment failed");
            if (!prefs.getString("collection.icon." + collection, "").equals("star"))
                throw new AssertionError("Collection icon was not saved");
            runOnMainSync(() -> invoke(activity, "filterDialog"));
            clickSystem(collection);
            click(activity, "Shelves");
            clickSystem("Change icon");
            clickSystem("Globe");
            if (!prefs.getString("collection.icon." + collection, "").equals("globe"))
                throw new AssertionError("Changing a collection icon must save the selection");
            runOnMainSync(() -> invoke(activity, "showShelf", new Class[]{String.class}, "all"));
            runOnMainSync(() -> invoke(activity, "bookMenu", new Class[]{Books.Book.class}, english));
            clickSystem("Collections");
            clickSystem(collection);
            if (prefs.getStringSet("collections.demo-en", java.util.Collections.emptySet()).contains(collection))
                throw new AssertionError("Removing a collection must save without a confirmation step");
            clickSystem(collection);
            if (!prefs.getStringSet("collections.demo-en", java.util.Collections.emptySet()).contains(collection))
                throw new AssertionError("Adding an existing collection must save without a confirmation step");
            sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            runOnMainSync(() -> invoke(activity, "bookMenu", new Class[]{Books.Book.class}, english));
            var bookActions = getUiAutomation().getRootInActiveWindow();
            if (bookActions != null && !bookActions.findAccessibilityNodeInfosByText("Add to favorites").isEmpty())
                throw new AssertionError("Removed Favorites action is still available");
            clickSystem("Reading status"); clickSystem("Finished");
            if (!prefs.getString("status.demo-en", "").equals("done")) throw new AssertionError("Reading status not saved");
            runOnMainSync(() -> invoke(activity, "bookMenu", new Class[]{Books.Book.class}, english));
            clickSystem("Move to Trash");
            if (!prefs.getBoolean("deleted.demo-en", false)) throw new AssertionError("Delete not saved");
            assertUndo(activity, "demo-en", "The Quiet Orbit");
            click(activity, "Undo");
            if (prefs.getBoolean("deleted.demo-en", false)) throw new AssertionError("Undo did not restore");
            runOnMainSync(() -> ((EditText) field(activity, "librarySearch")).setText("Станция"));
            runOnMainSync(() -> ((ListView) field(activity, "libraryList")).setSelection(1));
            awaitText(activity, "Станция «Тишина»");
            click(activity, "Станция «Тишина»");
            awaitField(activity, "reading");
            waitForIdleSync();
            switchMode(activity, true);
            click(activity, context.getString(R.string.start));
            Thread.sleep(700);
            click(activity, context.getString(R.string.pause));
            int ruAnchor = (int) field(activity, "anchor");
            runOnMainSync(activity::finish);
            waitForIdleSync();
            MainActivity reopened = startStableMain(context);
            awaitField(reopened, "librarySearch");
            runOnMainSync(() -> ((EditText) field(reopened, "librarySearch")).setText("Станция"));
            runOnMainSync(() -> ((ListView) field(reopened, "libraryList")).setSelection(1));
            awaitText(reopened, "Станция «Тишина»");
            click(reopened, "Станция «Тишина»");
            awaitField(reopened, "reading");
            waitForIdleSync();
            if ((int) field(reopened, "anchor") != ruAnchor) throw new AssertionError("Relaunch lost position: " + ruAnchor + " -> " + field(reopened, "anchor"));
            Thread.sleep(400);
            try (FileOutputStream screenshot = new FileOutputStream(new File(context.getFilesDir(), "qa-reader.png"))) {
                getUiAutomation().takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, screenshot);
            }
            runOnMainSync(() -> invoke(reopened, "settingsOverview"));
            waitForIdleSync();
            Thread.sleep(400);
            try (FileOutputStream screenshot = new FileOutputStream(new File(context.getFilesDir(), "qa-settings.png"))) {
                getUiAutomation().takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, screenshot);
            }
            runOnMainSync(reopened::onBackPressed);
            runOnMainSync(reopened::onBackPressed);
            waitForIdleSync();
            Thread.sleep(400);
            try (FileOutputStream screenshot = new FileOutputStream(new File(context.getFilesDir(), "qa-library.png"))) {
                getUiAutomation().takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, screenshot);
            }
            for (int theme : new int[]{0, 1, 2, 3}) {
                runOnMainSync(() -> {
                    ReaderOptions options = (ReaderOptions) field(reopened, "options");
                    options.put("theme", theme); options.put("size", 21);
                    invoke(reopened, "changedOptions");
                    invoke(reopened, "settingsOverview");
                });
                waitForIdleSync();
                Thread.sleep(350);
                assertNoSpinner(reopened.getWindow().getDecorView());
                capture("settings-" + theme);
                click(reopened, "Theme & screen");
                Thread.sleep(200);
                capture("settings-colors-" + theme);
                runOnMainSync(reopened::onBackPressed);
                runOnMainSync(() -> ((ScrollView) field(reopened, "settingsScroll")).fullScroll(View.FOCUS_DOWN));
                waitForIdleSync(); Thread.sleep(200); capture("settings-updates-" + theme);
                runOnMainSync(reopened::onBackPressed);
                runOnMainSync(() -> ((EditText) field(reopened, "librarySearch")).setText("Emulator EPUB"));
                runOnMainSync(() -> ((ListView) field(reopened, "libraryList")).setSelection(1));
                waitForIdleSync();
                Thread.sleep(300);
                capture("covers-" + theme);
            }
            runOnMainSync(reopened::finish);
            mainNavigationCheck(context);
            libraryShelvesCheck(context);
            result.putString("stream", "PASS: batch/invalid-file imports, targeted reimport menu/cancel/wrong file, duplicates, FB2/FB2.ZIP encodings/images/chapters/repair/XML rejection, EPUB covers/navigation, rename/collections/status, Trash/restore/permanent deletion/reimport, in-book search, RU/EN RSVP and Back to text, search library, bookmark, reflow anchor, per-book settings, relaunch position\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            result.putString("stream", android.util.Log.getStackTraceString(error));
            finish(Activity.RESULT_CANCELED, result);
        }
    }
    private void assertUndo(MainActivity screen, String id, String title) throws Exception {
        awaitFocusedControl("library-undo");
        waitForIdleSync();
        runOnMainSync(() -> {
            View decor = screen.getWindow().getDecorView();
            LibraryNotice notice = (LibraryNotice) field(screen, "libraryNotice");
            View action = decor.findViewWithTag("library-undo");
            View bar = decor.findViewWithTag("library-notice");
            View caption = ((ViewGroup) bar).getChildAt(0);
            if (!id.equals(notice.undoId()) || !screen.hasWindowFocus() || !action.isShown() || action.isFocused()
                    || caption.getAccessibilityLiveRegion() != View.ACCESSIBILITY_LIVE_REGION_POLITE
                    || !caption.getContentDescription().toString().contains(title)
                    || android.view.inspector.WindowInspector.getGlobalWindowViews().stream()
                    .anyMatch(window -> window.findViewWithTag("dialog-panel") != null))
                throw new AssertionError("Expected one non-modal Undo. ID matches=" + id.equals(notice.undoId())
                        + ", window focused=" + screen.hasWindowFocus() + ", action visible=" + action.isShown()
                        + ", action focused=" + action.isFocused() + ", title matches=" + caption.getContentDescription().toString().contains(title)
                        + ", live region=" + caption.getAccessibilityLiveRegion());
            android.graphics.Rect bounds = new android.graphics.Rect(), dock = new android.graphics.Rect();
            View navigation = decor.findViewWithTag(ReaderNavigation.TAG);
            if (!action.getGlobalVisibleRect(bounds) || bounds.height() < 48 * screen.getResources().getDisplayMetrics().density
                    || navigation.getGlobalVisibleRect(dock) && android.graphics.Rect.intersects(bounds, dock))
                throw new AssertionError("Undo clipped or behind navigation: " + bounds + " / " + dock);
        });
    }
    private void libraryShelvesCheck(Context context) throws Exception {
        Books store = new Books(context);
        var prefs = context.getSharedPreferences("reader", 0);
        String previousLast = prefs.getString("last", null);
        String previousOptions = prefs.getString("options", null);
        byte[] text = ("A book for the Trash check " + System.nanoTime()).getBytes(StandardCharsets.UTF_8);
        Books.Book book = checkImport(store, "Trash check.txt", text, "A book for the Trash check");
        String id = book.id();
        File stored = new File(context.getFilesDir(), "books/" + id + ".json");
        File backup = new File(stored + ".bak"), pending = new File(stored + ".new");
        var entry = new Flibusta.Entry(book.title(), "", "", "https://localhost/trash-check-" + id + ".txt", "txt", true);
        String download = BookDownloads.create(context, entry);
        BookDownloads.save(context, BookDownloads.get(context, download).put("book", id).put("state", "complete"));
        prefs.edit().putString("options", "{}").putBoolean("favorite." + id, true)
                .putStringSet("collections." + id, java.util.Set.of("Trash check collection"))
                .putInt(id, 1).putInt("anchor." + id, 3).putString("last", id)
                .putString("bookmarks." + id, "[{\"offset\":3,\"excerpt\":\"book\",\"note\":\"quote\"}]").commit();
        MainActivity screen = startStableMain(context);
        try {
            shelfSheetHeightCheck(screen, prefs);
            runOnMainSync(() -> ((EditText) field(screen, "librarySearch")).setText(book.title()));
            click(screen, "Shelves");
            clickSystem("Trash check collection");
            if (!field(screen, "filter").equals("collection")) throw new AssertionError("Collection shelf did not open");
            awaitText(screen, book.title());
            if (screen.getWindow().getDecorView().findViewWithTag("shelf-favorite") != null)
                throw new AssertionError("Removed Favorites shortcut is still visible");
            click(screen, "Book actions for " + book.title());
            clickSystem("Move to Trash");
            assertUndo(screen, id, book.title());
            if (!field(screen, "filter").equals("collection") || !field(screen, "query").equals(book.title()))
                throw new AssertionError("Move changed the collection or search");
            click(screen, "Shelves");
            clickSystem("Trash");
            awaitText(screen, "Restore: " + book.title());
            if (screen.getWindow().getDecorView().findViewWithTag("library-shelf") != null
                    || screen.getWindow().getDecorView().findViewWithTag("library-undo").isShown()
                    || !((EditText) field(screen, "librarySearch")).isShown())
                throw new AssertionError("Trash must keep the active query and remove library controls");
            click(screen, "Restore: " + book.title());
            if (prefs.getBoolean("deleted." + id, false) || !stored.isFile() || prefs.getInt("anchor." + id, 0) != 3)
                throw new AssertionError("Restoring from Trash lost the book or its progress");
            awaitText(screen, "No matching books");
            awaitText(screen, "Book restored");
            click(screen, "Back");
            click(screen, "Shelves");
            clickSystem("Trash check collection");
            click(screen, "Book actions for " + book.title());
            clickSystem("Move to Trash");
            assertUndo(screen, id, book.title());
            if (!field(screen, "filter").equals("collection") || !field(screen, "query").equals(book.title()))
                throw new AssertionError("Move changed the collection or search");
            click(screen, "Shelves");
            clickSystem("Trash");
            click(screen, "Delete permanently: " + book.title());
            awaitFocusedControl("dialog-panel");
            getUiAutomation().performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK);
            awaitFocusedControl("trash-delete:" + id);
            if (!stored.isFile()) throw new AssertionError("Back during confirmation deleted the book");
            for (String dismiss : new String[]{"Cancel", "Close"}) {
                click(screen, "Delete permanently: " + book.title());
                View panel = awaitFocusedControl("dialog-panel");
                runOnMainSync(() -> {
                    TextView cancel = find(panel, "Cancel");
                    if (cancel == null || !cancel.isFocused() || cancel == panel.findViewWithTag("dialog-close")
                            || find(panel, "Delete permanently") == null)
                        throw new AssertionError("Permanent deletion needs a separate initially focused Cancel");
                });
                clickSystem(dismiss);
                awaitFocusedControl("trash-delete:" + id);
                if (!stored.isFile() || !prefs.getBoolean("deleted." + id, false))
                    throw new AssertionError(dismiss + " changed the book");
            }
            click(screen, "Delete permanently: " + book.title());
            awaitFocusedControl("dialog-panel");
            java.nio.file.Files.copy(stored.toPath(), backup.toPath());
            java.nio.file.Files.copy(stored.toPath(), pending.toPath());
            clickSystem("Delete permanently");
            awaitText(screen, "No matching books");
            if (stored.exists() || backup.exists() || pending.exists() || BookDownloads.dir(context, download).exists()
                    || prefs.getAll().keySet().stream().anyMatch(key -> key.equals(id) || key.endsWith("." + id))
                    || id.equals(prefs.getString("last", null)) || store.list().stream().anyMatch(item -> item.id().equals(id)))
                throw new AssertionError("Permanent deletion left a book, download link or reading data");
            Books.Book importedAgain = checkImport(store, "Trash check.txt", text, "A book for the Trash check");
            if (id.equals(importedAgain.id())) throw new AssertionError("Reimport after permanent deletion reused the old identity");
            new File(context.getFilesDir(), "books/" + importedAgain.id() + ".json").delete();
        } finally {
            runOnMainSync(screen::finish);
            prefs.edit().putBoolean("deleted." + id, true).commit();
            store.deletePermanently(book);
            prefs.edit().putString("last", previousLast).putString("options", previousOptions).apply();
        }
    }
    private void shelfSheetHeightCheck(MainActivity screen, android.content.SharedPreferences prefs) throws Exception {
        var originalCollections = prefs.getStringSet("collections", null);
        try {
            prefs.edit().remove("collections").commit();
            click(screen, "Shelves");
            assertShelfSheetHeight(false);
            clickSystem("Close");

            var manyCollections = new java.util.HashSet<String>();
            for (int i = 0; i < 20; i++) manyCollections.add("Shelf height check " + i);
            prefs.edit().putStringSet("collections", manyCollections).commit();
            click(screen, "Shelves");
            assertShelfSheetHeight(true);
            clickSystem("Close");
        } finally {
            prefs.edit().putStringSet("collections", originalCollections).commit();
        }
    }
    private void assertShelfSheetHeight(boolean scrollable) {
        runOnMainSync(() -> {
            View panel = android.view.inspector.WindowInspector.getGlobalWindowViews().stream()
                    .map(window -> window.<View>findViewWithTag("dialog-panel"))
                    .filter(Objects::nonNull).findFirst().orElseThrow();
            ScrollView viewport = panel.findViewWithTag("dialog-scroll");
            View contents = viewport.getChildAt(0);
            if (scrollable) {
                if (!viewport.canScrollVertically(1))
                    throw new AssertionError("A long Shelves list must scroll");
                viewport.scrollTo(0, contents.getHeight());
                if (viewport.canScrollVertically(1)
                        || viewport.getScrollY() + viewport.getHeight() < contents.getHeight())
                    throw new AssertionError("The end of the Shelves list must be reachable");
            } else if (Math.abs(panel.getHeight() - panel.getPaddingBottom() - viewport.getBottom()) > 1
                    || Math.abs(viewport.getHeight() - contents.getHeight()) > 1) {
                throw new AssertionError("A short Shelves list must end at the panel's bottom padding");
            }
        });
    }
    private void seedDiscovery(Context context) throws Exception {
        String fixture = "{\"docs\":[{\"key\":\"/works/OL52267W\",\"title\":\"The Time Machine\",\"author_name\":[\"H. G. Wells\"],\"first_publish_year\":1895},"
                + "{\"key\":\"OL12W\",\"title\":\"The Lighthouse\",\"first_publish_year\":1901},"
                + "{\"key\":\"https://example.test/unsafe\",\"title\":\"Invalid external link\"}]}";
        var books = OpenLibrary.works(new JSONObject(fixture));
        if (books.size() != 2 || !books.get(0).url().equals("https://openlibrary.org/works/OL52267W")
                || !books.get(1).coverUrl().isEmpty()) throw new AssertionError("Invalid Open Library work parsing");
        var russian = OpenLibrary.works(new JSONObject("""
                {"docs":[{"key":"OL16809803W","title":"The Goldfinch",
                 "editions":{"docs":[{"title":"Щегол","language":["rus"]}]}}]}
                """), true);
        if (!russian.get(0).title().equals("Щегол")
                || !OpenLibrary.queryLocale("Щегол", Locale.ENGLISH).getLanguage().equals("ru"))
            throw new AssertionError("A Cyrillic query from an English UI prefers the Russian edition");
        JSONObject recommendations = new JSONObject(fixture);
        for (int i = 0; i < 5; i++) {
            recommendations.getJSONArray("docs").put(new JSONObject()
                    .put("key", "OL" + (100 + i) + "W").put("title", "Adventure fixture " + i));
        }
        var cache = context.getSharedPreferences("reader", 0).edit();
        for (String language : new String[]{"en", "ru"}) {
            String key = "openlibrary.ADVENTURE." + language;
            cache.putString(key, recommendations.toString()).putLong(key + ".time", System.currentTimeMillis());
        }
        cache.commit();
    }
    private void mainNavigationCheck(Context context) throws Exception {
        var prefs = context.getSharedPreferences("reader", 0);
        String saved = prefs.getString("options", "{}");
        MainActivity home = startStableMain(context);
        CatalogActivity search = null;
        try {
            search = openSearchTab(home);
            CatalogActivity first = search;
            awaitText(first, "Find books");
            EditText draft = (EditText) field(first, "input");
            if (draft.length() > 0) {
                if (!draft.getText().toString().equals("A draft from Search"))
                    throw new AssertionError("Unexpected discovery draft after swipe");
                click(first, "Clear search");
                runOnMainSync(() -> invoke(first, "hideKeyboard"));
                awaitDestination(first, ReaderNavigation.Tab.SEARCH);
            }
            awaitText(first, "The Time Machine");
            recommendationCarouselCheck(first);
            runOnMainSync(() -> {
                setField(first, "work", new OpenLibrary.Work("OL52267W", "The Time Machine", "H. G. Wells", 1895, 0));
                setField(first, "workDetail", new OpenLibrary.Detail("A journey through time.", "Science fiction"));
                invoke(first, "render");
            });
            awaitText(first, "Choose edition");
            runOnMainSync(() -> {
                String epub = "https://example.test/book.epub", fb2 = "https://example.test/book.fb2";
                var item = new Flibusta.Entry("The Time Machine", "H. G. Wells", "", epub, "epub", true,
                        java.util.List.of(new Flibusta.Acquisition(fb2, "fb2")));
                var matched = CatalogActivity.editionFormats(item, "fb2");
                if (matched.size() != 1 || !matched.get(0).format().equals("fb2") || !matched.get(0).url().equals(fb2)
                        || !matched.get(0).alternatives().isEmpty())
                    throw new AssertionError("Selected edition must use exactly its matching acquisition link");
                invoke(first, "browse");
                ((EditText) field(first, "input")).setText("  Saved draft ");
                var entries = (java.util.List<Flibusta.Entry>) field(first, "entries");
                entries.add(new Flibusta.Entry("Saved result", "MJReader", "", "https://example.test/book.epub", "epub", true));
            });
            clickTab(search, ReaderNavigation.Tab.HOME);
            awaitDestination(home, ReaderNavigation.Tab.HOME);
            ActivityMonitor downloadsMonitor = addMonitor(CatalogActivity.class.getName(), null, false);
            clickTab(home, ReaderNavigation.Tab.DOWNLOADS);
            CatalogActivity downloads = (CatalogActivity) waitForMonitorWithTimeout(downloadsMonitor, 5000);
            removeMonitor(downloadsMonitor);
            if (downloads == null) throw new AssertionError("Downloads destination did not open");
            awaitText(downloads, "Downloads");
            awaitDestination(downloads, ReaderNavigation.Tab.DOWNLOADS);
            clickTab(downloads, ReaderNavigation.Tab.HOME);
            awaitDestination(home, ReaderNavigation.Tab.HOME);
            clickTab(home, ReaderNavigation.Tab.SETTINGS);
            awaitText(home, "Font & size");
            if (!((View) home.getWindow().getDecorView().findViewWithTag(ReaderNavigation.Tab.SETTINGS)).isSelected())
                throw new AssertionError("Settings destination not selected");
            if (home.getWindow().getDecorView().findViewWithTag("updates-entry") == null)
                throw new AssertionError("Updates missing from the settings overview");
            click(home, "Font & size");
            View textSettings = home.getWindow().getDecorView();
            if (find(textSettings, "Reading mode") != null || find(textSettings, "Theme") != null
                    || textSettings.findViewWithTag("updates-entry") != null)
                throw new AssertionError("Text settings contain unrelated controls");
            click(home, "Roboto");
            boolean[] focused = {false};
            for (int attempt = 0; attempt < 100 && !focused[0]; attempt++) {
                runOnMainSync(() -> focused[0] = home.hasWindowFocus());
                if (!focused[0]) Thread.sleep(50);
            }
            if (!focused[0]) throw new AssertionError("Settings did not regain focus after choosing a typeface");
            if (((ReaderOptions) field(home, "options")).fontIndex() != 3
                    || !((ReaderOptions) field(home, "options")).typeface(home).equals(home.getResources().getFont(R.font.roboto)))
                throw new AssertionError("Roboto choice did not load the bundled font");
            runOnMainSync(home::onBackPressed);
            awaitText(home, "One word at a time");
            click(home, "One word at a time");
            awaitText(home, "Speed");
            if (home.getWindow().getDecorView().findViewWithTag("updates-entry") != null)
                throw new AssertionError("Updates duplicated in RSVP");
            runOnMainSync(home::onBackPressed);
            search = openSearchTab(home);
            if (!((EditText) field(search, "input")).getText().toString().equals("  Saved draft ")
                    || ((java.util.List<?>) field(search, "entries")).size() != 1)
                throw new AssertionError("Top-level navigation lost catalog draft or results");
            click(search, "Clear search");
            if (!((EditText) field(search, "input")).getText().toString().isEmpty()
                    || !((java.util.List<?>) field(search, "entries")).isEmpty()) throw new AssertionError("Clear search left old results");
        } finally {
            CatalogActivity closing = search;
            runOnMainSync(() -> { if (closing != null) closing.finish(); home.finish(); });
            prefs.edit().putString("options", saved).commit();
        }
    }
    private void recommendationCarouselCheck(CatalogActivity activity) throws Exception {
        float[] gesture = new float[4], headingGesture = new float[4];
        runOnMainSync(() -> {
            View root = activity.getWindow().getDecorView();
            HorizontalScrollView carousel = root.findViewWithTag("recommendation-carousel");
            if (carousel == null) throw new AssertionError("Missing recommendation carousel");
            ViewGroup shelf = (ViewGroup) carousel.getChildAt(0);
            int recommendations = 0;
            for (int i = 0; i < shelf.getChildCount(); i++) {
                if (shelf.getChildAt(i).isClickable()) recommendations++;
            }
            if (recommendations != 6)
                throw new AssertionError("Expected six books after the featured book, found " + recommendations);
            if (find(root, "Search options") != null || find(root, "Browse catalog") == null)
                throw new AssertionError("Discovery must open OPDS through the dedicated action");
            int[] position = new int[2];
            carousel.getLocationOnScreen(position);
            gesture[0] = position[0] + carousel.getWidth() * .78f;
            gesture[1] = position[1] + carousel.getHeight() * .35f;
            gesture[2] = -carousel.getWidth() * .55f;
            View heading = root.findViewWithTag("recommendation-heading");
            heading.getLocationOnScreen(position);
            headingGesture[0] = gesture[0];
            headingGesture[1] = position[1] + heading.getHeight() * .5f;
            headingGesture[2] = gesture[2];
        });
        sendSwipe(headingGesture);
        awaitDestination(activity, ReaderNavigation.Tab.SEARCH);
        Thread.sleep(400);
        runOnMainSync(() -> {
            HorizontalScrollView carousel = activity.getWindow().getDecorView().findViewWithTag("recommendation-carousel");
            if (carousel.getScrollX() <= 0) throw new AssertionError("A swipe on the heading must scroll the recommendations");
            carousel.scrollTo(0, 0);
        });
        sendSwipe(gesture);
        awaitDestination(activity, ReaderNavigation.Tab.SEARCH);
        Thread.sleep(400);
        int[] offset = {0};
        runOnMainSync(() -> {
            HorizontalScrollView carousel = activity.getWindow().getDecorView().findViewWithTag("recommendation-carousel");
            offset[0] = carousel.getScrollX();
            if (offset[0] <= 0) throw new AssertionError("The swipe must scroll the recommendations");
        });
        clickTab(activity, ReaderNavigation.Tab.DOWNLOADS);
        awaitDestination(activity, ReaderNavigation.Tab.DOWNLOADS);
        clickTab(activity, ReaderNavigation.Tab.SEARCH);
        awaitDestination(activity, ReaderNavigation.Tab.SEARCH);
        waitForIdleSync();
        runOnMainSync(() -> {
            HorizontalScrollView carousel = activity.getWindow().getDecorView().findViewWithTag("recommendation-carousel");
            if (carousel.getScrollX() < offset[0]) throw new AssertionError("Returning from Downloads lost the carousel position");
        });
    }
    private CatalogActivity openSearchTab(MainActivity home) throws Exception {
        ActivityMonitor monitor = addMonitor(CatalogActivity.class.getName(), null, false);
        try {
            clickTab(home, ReaderNavigation.Tab.SEARCH);
            CatalogActivity search = (CatalogActivity) waitForMonitorWithTimeout(monitor, 10000);
            if (search == null) throw new AssertionError("Search destination did not open");
            waitForIdleSync();
            return search;
        } finally { removeMonitor(monitor); }
    }
    private void clickTab(Activity activity, ReaderNavigation.Tab tab) throws Exception {
        if (usesCatalogScaffold(activity)) {
            AccessibilityNodeInfo item = awaitCatalogTab(activity, tab);
            if (!item.isSelected() && !item.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                throw new AssertionError("Cannot select destination " + tab);
        } else {
            runOnMainSync(() -> {
                View item = activity.getWindow().getDecorView().findViewWithTag(tab);
                if (item == null || !item.performClick()) throw new AssertionError("Unavailable destination " + tab);
            });
        }
        waitForIdleSync();
    }
    private boolean usesCatalogScaffold(Activity activity) {
        return activity instanceof CatalogActivity
                && activity.getWindow().getDecorView().findViewWithTag(ReaderNavigation.TAG)
                        instanceof androidx.compose.ui.platform.ComposeView;
    }
    private AccessibilityNodeInfo catalogTab(AccessibilityNodeInfo node, String label) {
        if (node == null) return null;
        CharSequence description = node.getContentDescription();
        if (description != null && label.contentEquals(description)) {
            for (AccessibilityNodeInfo item = node; item != null; item = item.getParent()) {
                if ((item.isClickable() || item.isSelected()) && item.isVisibleToUser()) return item;
            }
        }
        for (int index = 0; index < node.getChildCount(); index++) {
            AccessibilityNodeInfo item = catalogTab(node.getChild(index), label);
            if (item != null) return item;
        }
        return null;
    }
    private AccessibilityNodeInfo currentCatalogTab(Activity activity, ReaderNavigation.Tab tab) {
        UiAutomation automation = getUiAutomation();
        if (android.os.Build.VERSION.SDK_INT >= 33) automation.clearCache();
        return catalogTab(automation.getRootInActiveWindow(), activity.getString(tab.title));
    }
    private AccessibilityNodeInfo awaitCatalogTab(Activity activity, ReaderNavigation.Tab tab) throws Exception {
        for (int attempt = 0; attempt < 100; attempt++) {
            AccessibilityNodeInfo item = currentCatalogTab(activity, tab);
            if (item != null) return item;
            Thread.sleep(30);
        }
        throw new AssertionError("Unavailable catalog destination " + tab);
    }
    private void sampleCheck() throws Exception {
        Context context = getTargetContext();
        Books store = new Books(context);
        byte[] bytes = java.nio.file.Files.readAllBytes(new File(context.getFilesDir(), "qa-sample.epub").toPath());
        Books.Book book;
        try { book = checkImport(store, "sample.epub", bytes, "Сияние"); }
        catch (Books.DuplicateBook duplicate) { book = store.list().stream().filter(b -> b.title().equals("Сияние")).findFirst().get(); }
        if (!EpubCover.isImage(book.cover())) throw new AssertionError("Supplied EPUB cover missing");
        if (book.chapters().size() != 63) throw new AssertionError("Supplied EPUB chapters: " + book.chapters().size());
        for (Books.Chapter chapter : book.chapters()) {
            String expected = chapter.title().replace('\u00a0', ' ').replaceAll("\\s+", " ").trim();
            String actual = book.text().substring(chapter.offset(), Math.min(book.text().length(), chapter.offset() + expected.length() + 50))
                    .replace('\u00a0', ' ').replaceAll("\\s+", " ").trim();
            if (!actual.startsWith(expected)) throw new AssertionError("Incorrect chapter anchor: " + chapter.title());
        }
        File saved = new File(context.getFilesDir(), "books/" + book.id() + ".json");
        byte[] original = java.nio.file.Files.readAllBytes(saved.toPath());
        android.content.SharedPreferences prefs = context.getSharedPreferences("reader", 0);
        int anchor = book.chapters().get(20).offset();
        prefs.edit().putInt("anchor." + book.id(), anchor).apply();
        try {
            for (int variant = 0; variant < 3; variant++) {
                JSONObject legacy = new JSONObject(new String(original, StandardCharsets.UTF_8));
                if (variant == 0) legacy.remove("chapters"); // Existing cover must not block chapter repair.
                if (variant == 1) legacy.remove("cover");
                if (variant == 2) { // Equal-length but stale navigation also needs refreshing.
                    JSONArray stale = legacy.getJSONArray("chapters");
                    for (int i = 0; i < stale.length(); i++) stale.getJSONObject(i).put("offset", 0);
                }
                java.nio.file.Files.write(saved.toPath(), legacy.toString().getBytes(StandardCharsets.UTF_8));
                Books.Book repaired = checkImport(store, "sample-reimport.epub", bytes, "Сияние");
                if (!repaired.id().equals(book.id()) || !repaired.text().equals(book.text())
                        || !repaired.chapters().equals(book.chapters()) || !java.util.Arrays.equals(repaired.cover(), book.cover())
                        || prefs.getInt("anchor." + book.id(), -1) != anchor)
                    throw new AssertionError("Reimport did not preserve identity/text/position and repair metadata, variant " + variant);
            }
            try { checkImport(store, "sample-duplicate.epub", bytes, "Сияние"); throw new AssertionError("Duplicate accepted"); }
            catch (Books.DuplicateBook expected) {}
        } finally { java.nio.file.Files.write(saved.toPath(), original); }
        MainActivity activity = startStableMain(context);
        awaitField(activity, "librarySearch");
        runOnMainSync(() -> ((EditText) field(activity, "librarySearch")).setText("Сияние"));
        runOnMainSync(() -> ((ListView) field(activity, "libraryList")).setSelection(1));
        waitForIdleSync(); Thread.sleep(250);
        capture("sample-cover");
        click(activity, "Сияние");
        awaitField(activity, "reading");
        waitForIdleSync();
        runOnMainSync(() -> invoke(activity, "contents"));
        waitForIdleSync(); Thread.sleep(250);
        capture("sample-contents");
        Books.Chapter target = book.chapters().get(2);
        clickSystem(target.title());
        if (Math.abs((int) field(activity, "anchor") - target.offset()) > 100) throw new AssertionError("UI chapter jump failed");
        runOnMainSync(activity::finish);
    }
    private void benchmarkCheck(Bundle result) throws Exception {
        Context context = getTargetContext();
        MainActivity activity = startStableMain(context);
        awaitField(activity, "librarySearch");
        runOnMainSync(() -> ((EditText) field(activity, "librarySearch")).setText("Сияние"));
        runOnMainSync(() -> ((ListView) field(activity, "libraryList")).setSelection(1));
        waitForIdleSync();
        long started = android.os.SystemClock.elapsedRealtime();
        click(activity, "Сияние");
        awaitField(activity, "reading"); waitForIdleSync();
        long elapsed = android.os.SystemClock.elapsedRealtime() - started;
        awaitField(activity, "body");
        int rendered = ((TextView) field(activity, "body")).length();
        result.putString("stream", "OPEN_MS=" + elapsed + " RENDERED_CHARS=" + rendered + "\n");
        runOnMainSync(activity::finish);
    }
    private void readerSheetsCheck(Context context) throws Exception {
        var prefs = context.getSharedPreferences("reader", 0);
        String saved = prefs.getString("options", "{}");
        Books.Book book = new Books(context).list().stream().filter(b -> b.id().equals("demo-en")).findFirst().orElseThrow();
        String override = prefs.getString("options.demo-en", null);
        prefs.edit().remove("options.demo-en").commit();
        try {
            for (int theme : new int[]{0, 2}) {
                prefs.edit().putString("options", "{\"theme\":" + theme + ",\"pages\":false}").commit();
                MainActivity screen = startStableMain(context);
                try {
                    awaitField(screen, "librarySearch");
                    runOnMainSync(() -> invoke(screen, "open", new Class[]{Books.Book.class, boolean.class}, book, false));
                    awaitField(screen, "body");
                    passageTranslationCheck(screen, (int) field(screen, "anchor"));
                } finally {
                    runOnMainSync(screen::finish);
                    waitForIdleSync();
                }
            }
            textSizePreviewCheck();
        } finally {
            prefs.edit().putString("options", saved).putString("options.demo-en", override).commit();
        }
    }
    private void passageTranslationCheck(MainActivity screen, int originalAnchor) throws Exception {
        runOnMainSync(() -> invoke(screen, "jump", new Class[]{int.class}, 0));
        awaitField(screen, "body");
        waitForIdleSync();
        TextView body = (TextView) field(screen, "body");
        int first = body.getText().toString().indexOf("Maya closed");
        if (first < 0) throw new AssertionError("Missing translation fixture in the original demo story");
        float[] initial = textPoint(body, first + 1);
        touchRange(initial, initial, ViewConfiguration.getLongPressTimeout() + 170, 1);
        Thread.sleep(160);
        ReadingSelection selection = screen.findViewById(android.R.id.content).findViewWithTag("reader-selection");
        if (selection == null || !selection.selected().equals("Maya"))
            throw new AssertionError("Holding a word must select it in the live reading viewport");
        float[] end = new float[2];
        runOnMainSync(() -> {
            int[] location = new int[2];
            selection.getLocationOnScreen(location);
            float[] handle = selection.handle(false);
            end[0] = handle[0] + location[0];
            end[1] = handle[1] + location[1];
        });
        touchRange(end, textPoint(body, first + 7), 220, 8);
        if (!selection.selected().equals("Maya closed"))
            throw new AssertionError("Dragging the end handle did not select the exact words: " + selection.selected());
        int[] calls = {0};
        ReaderTranslation.Engine fixture = (text, source, target, result, failure) -> {
            if (!text.equals("Maya closed") || !source.equals("en") || !target.equals("ru"))
                throw new AssertionError("In-reader translation requested the wrong range or language");
            boolean firstCall = calls[0]++ == 0;
            screen.getWindow().getDecorView().postDelayed(() -> {
                if (firstCall) failure.run(); else result.accept("Майя закрыла");
            }, 400);
            return () -> {};
        };
        try {
            runOnMainSync(() -> {
                // The existing overlay uses its captured provider. Use a new real gesture with the fixture installed.
                invoke(screen, "closeReadingSelection");
                setField(screen, "translationEngine", fixture);
            });
            touchRange(initial, initial, ViewConfiguration.getLongPressTimeout() + 170, 1);
            Thread.sleep(160);
            touchRange(end, textPoint(body, first + 7), 220, 8);
            clickSystem("Translate");
            clickSystem("Retry");
            for (int attempt = 0; attempt < 30 && translationResult() == null; attempt++) Thread.sleep(100);
            runOnMainSync(() -> {
                ReadingSelection active = screen.findViewById(android.R.id.content).findViewWithTag("reader-selection");
                AlertDialog sheet = (AlertDialog) field(active, "translationSheet");
                assertReaderSheet(sheet);
                View decor = sheet.getWindow().getDecorView();
                TextView result = decor.findViewWithTag("translation-result");
                android.widget.ImageView badge = decor.findViewWithTag("translation-attribution");
                if (result == null || !result.getText().toString().equals("Майя закрыла") || badge == null
                        || badge.getDrawable().getIntrinsicWidth() != 11 * badge.getDrawable().getIntrinsicHeight())
                    throw new AssertionError("Expected the translated passage and one regular attribution badge");
            });
            if (calls[0] != 2 || field(screen, "body") != body || (int) field(screen, "anchor") != 0)
                throw new AssertionError("Translation changed the reading viewport or lost the selection during retry");
            capture("reader-translation-sheet-" + (((ReaderOptions) field(screen, "options")).light() ? "light" : "dark"));
            clickSystem("Close");
            if (field(screen, "readingSelection") != null || field(screen, "body") != body)
                throw new AssertionError("Closing translation must leave the original viewport in place");
        } finally {
            runOnMainSync(() -> {
                setField(screen, "translationEngine", (ReaderTranslation.Engine) ReaderTranslation::translate);
                invoke(screen, "jump", new Class[]{int.class}, originalAnchor);
            });
        }
    }
    private TextView translationResult() {
        TextView[] result = {null};
        runOnMainSync(() -> result[0] = android.view.inspector.WindowInspector.getGlobalWindowViews().stream()
                .map(window -> window.<TextView>findViewWithTag("translation-result"))
                .filter(Objects::nonNull).findFirst().orElse(null));
        return result[0];
    }
    private void assertReaderSheet(AlertDialog sheet) {
        Window window = sheet.getWindow();
        WindowManager.LayoutParams layout = window.getAttributes();
        View decor = window.getDecorView();
        if ((layout.gravity & Gravity.VERTICAL_GRAVITY_MASK) != Gravity.BOTTOM
                || (layout.flags & WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0
                || decor.findViewWithTag("sheet-handle") != null || decor.findViewWithTag("dialog-close") == null)
            throw new AssertionError("Expected the shared undimmed bottom sheet with a close control and no decorative handle");
    }
    private float[] textPoint(TextView view, int offset) {
        float[] point = new float[2];
        runOnMainSync(() -> {
            var layout = view.getLayout();
            int line = layout.getLineForOffset(offset);
            int[] screen = new int[2]; view.getLocationOnScreen(screen);
            point[0] = screen[0] + view.getTotalPaddingLeft() + layout.getPrimaryHorizontal(offset);
            point[1] = screen[1] + view.getTotalPaddingTop() + (layout.getLineTop(line) + layout.getLineBottom(line)) / 2f;
        });
        return point;
    }
    private void touchRange(float[] from, float[] to, int duration, int steps) {
        long down = android.os.SystemClock.uptimeMillis();
        for (int step = 0; step <= steps; step++) {
            android.os.SystemClock.sleep(Math.max(0, down + duration * step / steps - android.os.SystemClock.uptimeMillis()));
            float fraction = step / (float) steps;
            int action = step == 0 ? MotionEvent.ACTION_DOWN : step == steps ? MotionEvent.ACTION_UP : MotionEvent.ACTION_MOVE;
            MotionEvent event = MotionEvent.obtain(down, android.os.SystemClock.uptimeMillis(), action,
                    from[0] + (to[0] - from[0]) * fraction, from[1] + (to[1] - from[1]) * fraction, 0);
            event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            try { sendPointerSync(event); }
            finally { event.recycle(); }
        }
        waitForIdleSync();
    }
    private void readerCheck() throws Exception {
        Context context = getTargetContext();
        MainActivity activity = startStableMain(context);
        awaitField(activity, "librarySearch");
        runOnMainSync(() -> ((EditText) field(activity, "librarySearch")).setText("Сияние"));
        runOnMainSync(() -> ((ListView) field(activity, "libraryList")).setSelection(1));
        View[] card = {null};
        runOnMainSync(() -> {
            View view = find(activity.getWindow().getDecorView(), "Сияние");
            while (view != null && !view.isLongClickable() && view.getParent() instanceof View parent) view = parent;
            card[0] = view;
            if (view == null || !view.performLongClick()) throw new AssertionError("Book long press unavailable");
        });
        waitForIdleSync(); Thread.sleep(150);
        capture("book-longpress-menu");
        String action = context.getResources().getConfiguration().getLocales().get(0).getLanguage().equals("ru") ? "Название и автор" : "Title & author";
        if (getUiAutomation().getRootInActiveWindow().findAccessibilityNodeInfosByText(action).isEmpty()
                || field(activity, "current") != null) throw new AssertionError("Long press opened book instead of actions");
        getUiAutomation().performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK);
        waitForIdleSync();
        long opening = android.os.SystemClock.elapsedRealtime();
        click(activity, "Сияние");
        awaitField(activity, "reading"); waitForIdleSync();
        Bundle timing = new Bundle();
        timing.putString("stream", "Book open to laid-out text: " + (android.os.SystemClock.elapsedRealtime() - opening) + " ms\n");
        sendStatus(0, timing);
        Books.Book book = (Books.Book) field(activity, "current");
        android.content.SharedPreferences prefs = context.getSharedPreferences("reader", 0);
        JSONArray notes = new JSONArray(prefs.getString("bookmarks." + book.id(), "[]"));
        for (int i = notes.length() - 1; i >= 0; i--)
            if (notes.optJSONObject(i) != null && notes.optJSONObject(i).optString("note").equals("Reader QA quote")) notes.remove(i);
        prefs.edit().putString("bookmarks." + book.id(), notes.toString()).apply();
        for (int theme : new int[]{0, 1, 2}) {
            runOnMainSync(() -> {
                ReaderOptions options = (ReaderOptions) field(activity, "options");
                options.put("theme", theme); options.put("size", 21); options.put("font", 0);
                options.put("indent", 20); options.put("paragraphGap", 8); options.put("line", 150);
                options.put("pages", false); options.put("alignment", 1);
                invoke(activity, "changedOptions");
                invoke(activity, "jump", new Class[]{int.class}, book.chapters().get(1).offset());
            });
            waitForIdleSync(); Thread.sleep(300);
            capture("reading-" + theme);
        }
        android.text.Spanned styled = (android.text.Spanned) ((TextView) field(activity, "body")).getText();
        int windowStart = (int) field(activity, "textStart"), windowEnd = (int) field(activity, "textEnd");
        if (!styled.toString().equals(book.text().substring(windowStart, windowEnd)) || styled.length() > 20000
                || styled.getSpans(0, styled.length(), android.text.style.StyleSpan.class).length == 0)
            throw new AssertionError("Text window changed content, grew unbounded or missed headings");
        android.text.Spanned fullStyles = ReaderText.style(context, book, (ReaderOptions) field(activity, "options"), 0, book.text().length());
        if (fullStyles.getSpans(0, fullStyles.length(), android.text.style.StyleSpan.class).length < 58)
            throw new AssertionError("Missing chapter heading styles");
        runOnMainSync(() -> invoke(activity, "contents"));
        waitForIdleSync(); Thread.sleep(220);
        runOnMainSync(() -> {
            View sheet = android.view.inspector.WindowInspector.getGlobalWindowViews().stream()
                    .map(window -> window.<View>findViewWithTag("chapter-sheet")).filter(Objects::nonNull).findFirst().orElseThrow();
            if (sheet.findViewWithTag("current-chapter") == null)
                throw new AssertionError("Contents sheet does not mark the current chapter");
        });
        getUiAutomation().performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK);
        waitForIdleSync();
        runOnMainSync(() -> invoke(activity, "paragraphActions", new Class[]{int.class}, book.chapters().get(1).offset() + 200));
        if (field(activity, "readingSelection") == null)
            throw new AssertionError("Reader must open the inline selection controls");
        boolean russian = context.getResources().getConfiguration().getLocales().get(0).getLanguage().equals("ru");
        clickSystem(russian ? "Сохранить цитату" : "Save quote");
        typeSystem(0, "Reader QA quote");
        clickSystem(russian ? "Сохранить" : "Save");
        waitForIdleSync();
        styled = (android.text.Spanned) ((TextView) field(activity, "body")).getText();
        if (styled.getSpans(0, styled.length(), android.text.style.BackgroundColorSpan.class).length == 0)
            throw new AssertionError("Quote not highlighted");
        runOnMainSync(() -> {
            ReaderOptions options = (ReaderOptions) field(activity, "options");
            options.put("volumePages", true); options.put("pages", true);
            invoke(activity, "changedOptions");
        });
        waitForIdleSync();
        awaitPages(activity);
        int before = (int) field(activity, "anchor");
        sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_VOLUME_DOWN);
        waitForIdleSync();
        awaitPages(activity);
        if ((int) field(activity, "anchor") <= before) throw new AssertionError("Volume did not turn page");
        before = (int) field(activity, "anchor");
        click(activity, activity.getString(R.string.next_page));
        awaitPages(activity);
        if ((int) field(activity, "anchor") <= before) throw new AssertionError("Arrow did not turn page");
        int anchor = (int) field(activity, "anchor");
        tapReading(activity, .5f);
        if (!(boolean) field(activity, "fullscreen")) throw new AssertionError("Center tap did not hide controls");
        waitForIdleSync();
        runOnMainSync(activity::onBackPressed);
        waitForIdleSync();
        if ((int) field(activity, "anchor") != anchor) throw new AssertionError("Fullscreen changed anchor");
        runOnMainSync(() -> {
            ((ReaderOptions) field(activity, "options")).put("pages", false);
            invoke(activity, "jump", new Class[]{int.class}, book.text().length() / 2);
        });
        waitForIdleSync();
        int oldStart = (int) field(activity, "textStart"), oldEnd = (int) field(activity, "textEnd");
        int[] expectedAnchor = {0};
        runOnMainSync(() -> {
            TextView text = (TextView) field(activity, "body");
            ScrollView scroll = (ScrollView) field(activity, "textScroll");
            int target = text.getHeight() - scroll.getHeight() - 10;
            expectedAnchor[0] = oldStart + text.getLayout().getLineStart(text.getLayout().getLineForVertical(target - text.getPaddingTop()));
            scroll.scrollTo(0, target);
        });
        waitForIdleSync();
        if ((int) field(activity, "textEnd") <= oldEnd || (int) field(activity, "anchor") != expectedAnchor[0])
            throw new AssertionError("Forward window transition skipped text");
        int shiftedStart = (int) field(activity, "textStart");
        runOnMainSync(() -> ((ScrollView) field(activity, "textScroll")).scrollTo(0, 0));
        waitForIdleSync();
        if ((int) field(activity, "textStart") >= shiftedStart || (int) field(activity, "anchor") != shiftedStart)
            throw new AssertionError("Backward window transition skipped text");
        runOnMainSync(() -> invoke(activity, "readerMenu"));
        waitForIdleSync(); Thread.sleep(200); capture("reading-menu");
        clickSystem(russian ? "Поиск в книге" : "Search book");
        Thread.sleep(800);
        boolean[] ime = {false};
        runOnMainSync(() -> {
            android.view.WindowInsets insets = activity.getWindow().getDecorView().getRootWindowInsets();
            ime[0] = insets != null && insets.isVisible(android.view.WindowInsets.Type.ime());
        });
        capture("reading-search-keyboard");
        if (!ime[0]) throw new AssertionError("Search keyboard is not visible");
        typeSystem(0, "Уллман");
        clickSystemResult("Уллман");
        runOnMainSync(() -> {
            invoke(activity, "shell");
            invoke(activity, "loadingScreen", new Class[]{String.class, String.class}, "Сияние", "Открываем книгу…");
        });
        waitForIdleSync(); Thread.sleep(200);
        android.graphics.Bitmap frame = getUiAutomation().takeScreenshot();
        Thread.sleep(180);
        android.graphics.Bitmap nextFrame = getUiAutomation().takeScreenshot();
        if (android.animation.ValueAnimator.areAnimatorsEnabled() && frame.sameAs(nextFrame))
            throw new AssertionError("Loading indicator does not animate");
        if (!android.animation.ValueAnimator.areAnimatorsEnabled() && !frame.sameAs(nextFrame))
            throw new AssertionError("Loading indicator ignores reduced motion");
        capture("loading-animation");
        runOnMainSync(activity::finish);
    }
    private void tapReading(MainActivity activity, float fraction) {
        int[] location = new int[2];
        float[] point = new float[2];
        runOnMainSync(() -> {
            View scroll = (View) field(activity, "pageReader");
            if (scroll == null) scroll = (View) field(activity, "textScroll");
            scroll.getLocationOnScreen(location);
            point[0] = location[0] + scroll.getWidth() * fraction;
            point[1] = location[1] + scroll.getHeight() / 2f;
        });
        long time = android.os.SystemClock.uptimeMillis();
        sendPointerSync(android.view.MotionEvent.obtain(time, time, android.view.MotionEvent.ACTION_DOWN, point[0], point[1], 0));
        sendPointerSync(android.view.MotionEvent.obtain(time, time + 60, android.view.MotionEvent.ACTION_UP, point[0], point[1], 0));
        waitForIdleSync();
    }
    private void libraryConvenienceCheck() throws Exception {
        Context context = getTargetContext(); var prefs = context.getSharedPreferences("reader", 0);
        Books.Book recent = new Books(context).list().stream().filter(book -> book.id().equals("demo-en")).findFirst().orElseThrow();
        int savedAnchor = recent.text().length() / 3;
        int expectedProgress = 100 * savedAnchor / (recent.text().length() - 1);
        String[] keys = {"opened.demo-en", "status.demo-en", "anchor.demo-en", "deleted.demo-en"};
        var saved = new java.util.HashMap<String, Object>();
        for (String key : keys) if (prefs.contains(key)) saved.put(key, prefs.getAll().get(key));
        MainActivity activity = null;
        try {
            prefs.edit().putLong(keys[0], Long.MAX_VALUE).putString(keys[1], "reading").putInt(keys[2], savedAnchor).putBoolean(keys[3], false).commit();
            activity = startStableMain(context);
            awaitField(activity, "librarySearch"); MainActivity screen = activity;
            runOnMainSync(() -> {
                View resume = screen.getWindow().getDecorView().findViewWithTag("continue-reading");
                if (resume == null || !resume.getContentDescription().toString().contains("The Quiet Orbit")) throw new AssertionError("Missing most recent reading book");
                android.widget.ProgressBar progress = resume.findViewWithTag("continue-progress");
                if (progress == null || progress.getMax() != 100 || progress.getProgress() != expectedProgress)
                    throw new AssertionError("Resume progress differs from the saved position");
                View shelf = screen.getWindow().getDecorView().findViewWithTag("library-shelf");
                View categories = (View) field(screen, "libraryCategories");
                View heading = (View) shelf.getParent();
                float density = screen.getResources().getDisplayMetrics().density;
                if (categories.getTop() - heading.getBottom() != Math.round(8 * density)
                        || ((View) categories.getParent()).getPaddingBottom() != Math.round(16 * density))
                    throw new AssertionError("Library filters need spacing above and below");
                ListView list = (ListView) field(screen, "libraryList");
                int[] position = new int[2]; shelf.getLocationOnScreen(position);
                int shelfTop = position[1];
                list.getLocationOnScreen(position);
                if (shelfTop >= position[1] + list.getHeight() - list.getPaddingBottom() - shelf.getHeight())
                    throw new AssertionError("The Shelves action must remain visible above the dock");
                EditText search = (EditText) field(screen, "librarySearch");
                search.getLocationOnScreen(position);
                int searchTop = position[1];
                resume.getLocationOnScreen(position);
                if (searchTop + search.getHeight() > position[1])
                    throw new AssertionError("The fixed search field must precede the scrolling resume card");
                search.setText("no-matching-book-qa");
                if (resume.isShown()) throw new AssertionError("Resume card obscures search results");
                invoke(screen, "library"); // The same rebuild also runs when a Fold window changes size.
                View rebuilt = screen.getWindow().getDecorView().findViewWithTag("continue-reading");
                if (rebuilt == null || rebuilt.isShown()) throw new AssertionError("Search/resume state lost on window rebuild");
            }); waitForIdleSync();
            awaitText(screen, "Clear search");
            click(screen, "Clear search"); waitForIdleSync();
            runOnMainSync(() -> {
                View resume = screen.getWindow().getDecorView().findViewWithTag("continue-reading");
                if (!resume.isShown()) throw new AssertionError("Resume card not restored after search");
                resume.performClick();
            });
            awaitField(screen, "reading"); waitForIdleSync();
            if (!((Books.Book) field(screen, "current")).id().equals("demo-en") || Math.abs((int) field(screen, "anchor") - savedAnchor) > 100)
                throw new AssertionError("Resume did not restore the saved book/position");
            runOnMainSync(() -> invoke(screen, "library")); waitForIdleSync();
            click(screen, "Shelves"); clickSystem("Reading"); waitForIdleSync();
            if (!field(screen, "filter").equals("reading")) throw new AssertionError("Reading shelf failed");
            runOnMainSync(() -> {
                setField(screen, "filter", "all"); invoke(screen, "library");
                invoke(screen, "bookMenu", new Class[]{Books.Book.class}, recent);
            });
            clickSystem("Move to Trash");
            runOnMainSync(() -> {
                if (!prefs.getBoolean("deleted.demo-en", false)) throw new AssertionError("Delete preference not updated");
                View resume = screen.getWindow().getDecorView().findViewWithTag("continue-reading");
                if (resume != null && resume.getContentDescription().toString().contains("The Quiet Orbit")) throw new AssertionError("Deleted book offered for resume");
            });
            assertUndo(screen, "demo-en", "The Quiet Orbit");
            click(screen, "Undo");
            runOnMainSync(() -> {
                View resume = screen.getWindow().getDecorView().findViewWithTag("continue-reading");
                if (resume == null || !resume.getContentDescription().toString().contains("The Quiet Orbit")) throw new AssertionError("Undo did not restore Continue reading");
            });
        } finally {
            if (activity != null) { MainActivity closing = activity; runOnMainSync(closing::finish); }
            var editor = prefs.edit();
            for (String key : keys) {
                Object value = saved.get(key);
                if (value instanceof String text) editor.putString(key, text);
                else if (value instanceof Long number) editor.putLong(key, number);
                else if (value instanceof Integer number) editor.putInt(key, number);
                else if (value instanceof Boolean flag) editor.putBoolean(key, flag);
                else editor.remove(key);
            }
            editor.commit();
        }
    }
    private void textSizePreviewCheck() throws Exception {
        Context context = getTargetContext(); var prefs = context.getSharedPreferences("reader", 0);
        String saved = prefs.getString("options", "{}");
        Books.Book book = new Books(context).list().stream().filter(b -> b.id().equals("demo-en")).findFirst().orElseThrow();
        try {
            for (int scenario = 0; scenario < 4; scenario++) {
                boolean pages = scenario < 2; int theme = scenario % 2 == 0 ? 0 : 2;
                shell("wm size " + (scenario == 3 ? "740x360" : "430x932"));
                shell("settings put system font_scale " + (scenario >= 2 ? "2.0" : "1.0"));
                prefs.edit().putString("options", "{\"theme\":" + theme + ",\"size\":21,\"pages\":" + pages + "}").commit();
                MainActivity screen = startStableMain(context);
                AlertDialog[] dialog = {null};
                try {
                    awaitField(screen, "librarySearch");
                    runOnMainSync(() -> invoke(screen, "open", new Class[]{Books.Book.class, boolean.class}, book, false));
                    awaitField(screen, "reading"); if (pages) awaitPages(screen); else awaitField(screen, "body"); waitForIdleSync();
                    int anchor = (int) field(screen, "anchor");
                    View viewport = (View) field(screen, pages ? "pageReader" : "body");
                    runOnMainSync(() -> dialog[0] = (AlertDialog) call(screen, "quickAppearance")); waitForIdleSync();
                    runOnMainSync(() -> {
                        assertReaderSheet(dialog[0]);
                        View decor = dialog[0].getWindow().getDecorView();
                        if (find(decor, "All books") == null && find(decor, "Text size · All books") == null)
                            throw new AssertionError("Quick text size must show that the setting applies to all books");
                    });
                    long pressed = android.os.SystemClock.uptimeMillis();
                    float[] sliderPosition = {0f};
                    runOnMainSync(() -> {
                        TextView preview = dialog[0].getWindow().getDecorView().findViewWithTag("text-size-preview");
                        SeekBar slider = findSeekBar(dialog[0].getWindow().getDecorView());
                        if (preview == null || slider == null || preview.getText().length() == 0) throw new AssertionError("Missing live book excerpt");
                        float track = slider.getWidth() - slider.getPaddingLeft() - slider.getPaddingRight();
                        sliderPosition[0] = slider.getPaddingLeft() + track * 24 / slider.getMax();
                        moveSizeSlider(slider, pressed, MotionEvent.ACTION_DOWN,
                                slider.getPaddingLeft() + track * slider.getProgress() / slider.getMax());
                        moveSizeSlider(slider, pressed, MotionEvent.ACTION_MOVE, sliderPosition[0]);
                    });
                    Thread.sleep(220);
                    boolean[] live = {false};
                    for (int attempt = 0; attempt < 50 && !live[0]; attempt++) {
                        runOnMainSync(() -> {
                            float expected = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,
                                    34, screen.getResources().getDisplayMetrics());
                            ReaderPages reader = (ReaderPages) field(screen, "pageReader");
                            float actual = pages ? reader.visiblePages().get(0).layout().getPaint().getTextSize()
                                    : ((TextView) field(screen, "body")).getTextSize();
                            live[0] = Math.abs(actual - expected) < .1f;
                        });
                        if (!live[0]) Thread.sleep(40);
                    }
                    if (!live[0]) throw new AssertionError("The book behind the slider did not preview the new size");
                    runOnMainSync(() -> {
                        View decor = dialog[0].getWindow().getDecorView();
                        View panel = decor.findViewWithTag("dialog-panel");
                        View preview = decor.findViewWithTag("text-size-preview");
                        if (panel.getBackground().getAlpha() != 0 || preview.isShown()
                                || !findSeekBar(decor).isShown()
                                || ((ReaderOptions) field(screen, "options")).number("size", 0) != 21
                                || (int) field(screen, "anchor") != anchor)
                            throw new AssertionError("A held slider must reveal the page without saving or moving the anchor");
                    });
                    capture("type-drag-" + scenario);
                    runOnMainSync(() -> moveSizeSlider(findSeekBar(dialog[0].getWindow().getDecorView()),
                            pressed, MotionEvent.ACTION_UP, sliderPosition[0]));
                    waitForIdleSync();
                    if (((ReaderOptions) field(screen, "options")).number("size", 0) != 34)
                        throw new AssertionError("Releasing the slider did not apply the preview");
                    runOnMainSync(() -> {
                        if (field(screen, pages ? "pageReader" : "body") != viewport || !viewport.isAttachedToWindow())
                            throw new AssertionError("Committing text size replaced the visible reader");
                    });
                    clickSystem("Increase Text size"); waitForIdleSync();
                    if (((ReaderOptions) field(screen, "options")).number("size", 0) != 35) throw new AssertionError("Size not applied");
                    runOnMainSync(() -> {
                        View preview = dialog[0].getWindow().getDecorView().findViewWithTag("text-size-preview");
                        View slider = findSeekBar(dialog[0].getWindow().getDecorView());
                        for (View view : new View[]{preview, slider}) {
                            android.graphics.Rect visible = new android.graphics.Rect();
                            if (!view.getGlobalVisibleRect(visible) || visible.height() < view.getHeight()) throw new AssertionError("Text and slider must both be visible");
                        }
                        ViewGroup controls = (ViewGroup) slider.getParent();
                        int spacing = Math.round(8 * context.getResources().getDisplayMetrics().density);
                        if (slider.getLeft() - controls.getChildAt(0).getRight() < spacing
                                || controls.getChildAt(controls.getChildCount() - 1).getLeft() - slider.getRight() < spacing)
                            throw new AssertionError("Size step buttons touch the slider");
                        if (dialog[0].getWindow().getAttributes().dimAmount != 0) throw new AssertionError("Book darkened behind size panel");
                    });
                    capture("type-preview-" + scenario);
                    if (scenario == 0) {
                        clickSystem("Sepia");
                        awaitFocusedControl("theme-swatch-3");
                        if (ReaderOptions.load(prefs, null).themeIndex() != 3)
                            throw new AssertionError("Sheet theme did not persist");
                        capture("type-preview-sepia");
                    }
                    clickSystem(scenario == 0 ? "All reading settings" : "Done");
                    if (scenario == 0) click(screen, "Font & size");
                    if ((int) field(screen, "anchor") != anchor) throw new AssertionError("Size preview moved reading position");
                    if (scenario != 0) runOnMainSync(() -> invoke(screen, "settings", new Class[]{boolean.class}, false));
                    waitForIdleSync();
                    TextView[] preview = {null};
                    runOnMainSync(() -> {
                        if (find(screen.getWindow().getDecorView(), "Font & size") == null) throw new AssertionError("Text settings heading missing");
                        preview[0] = screen.getWindow().getDecorView().findViewWithTag("text-size-preview");
                        View panel = find(screen.getWindow().getDecorView(), "Decrease Text size");
                        panel.requestRectangleOnScreen(new android.graphics.Rect(0, 0, panel.getWidth(), panel.getHeight()), true);
                    }); waitForIdleSync();
                    clickSystem("Decrease Text size"); waitForIdleSync();
                    if (screen.getWindow().getDecorView().findViewWithTag("text-size-preview") != preview[0]) throw new AssertionError("Settings rebuilt while adjusting size");
                    if (((ReaderOptions) field(screen, "options")).number("size", 0) != 34) throw new AssertionError("Settings size not saved");
                    capture("type-settings-" + scenario);
                } finally {
                    runOnMainSync(() -> { if (dialog[0] != null) dialog[0].dismiss(); screen.finish(); });
                }
            }
        } finally {
            prefs.edit().putString("options", saved).commit();
            shell("wm size 430x932"); shell("settings put system font_scale 1.0");
        }
    }
    private void focusChapterCheck(MainActivity activity, Books.Book book) throws Exception {
        int chapterStart = book.chapters().get(1).offset();
        int before = (int) field(activity, "anchor");
        switchMode(activity, true);
        runOnMainSync(() -> invoke(activity, "jump", new Class[]{int.class}, chapterStart));
        waitForIdleSync();
        runOnMainSync(() -> {
            var decor = activity.getWindow().getDecorView();
            SeekBar seek = decor.findViewWithTag("rsvp-chapter-seek");
            TextView word = (TextView) field(activity, "counter");
            ReadingText text = (ReadingText) field(activity, "reading");
            int total = (int) text.offsets.stream().filter(offset -> offset >= chapterStart).count();
            if (seek.getMax() != total - 1 || seek.getProgress() != 0
                    || !word.getText().toString().equals("Word 1 of " + total))
                throw new AssertionError("RSVP chapter controls used whole-book progress");
            long pressed = android.os.SystemClock.uptimeMillis();
            moveSizeSlider(seek, pressed, MotionEvent.ACTION_DOWN, seek.getWidth() - 1);
            moveSizeSlider(seek, pressed, MotionEvent.ACTION_UP, seek.getWidth() - 1);
            if ((int) field(activity, "anchor") != text.offsets.get(text.words.size() - 1)
                    || !word.getText().toString().equals("Word " + total + " of " + total))
                throw new AssertionError("RSVP seek did not reach the chapter's final word");
        });
        switchMode(activity, false);
        runOnMainSync(() -> invoke(activity, "jump", new Class[]{int.class}, before));
    }
    private void moveSizeSlider(SeekBar slider, long pressed, int action, float x) {
        MotionEvent event = MotionEvent.obtain(pressed, android.os.SystemClock.uptimeMillis(), action, x, slider.getHeight() / 2f, 0);
        slider.dispatchTouchEvent(event);
        event.recycle();
    }
    private SeekBar findSeekBar(View view) {
        if (view instanceof SeekBar slider) return slider;
        if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) {
            SeekBar found = findSeekBar(group.getChildAt(i)); if (found != null) return found;
        }
        return null;
    }
    private void awaitDialogKeyboard(View decor) throws Exception {
        int[] previous = null; int stable = 0;
        // A cold CI keyboard can start after the dialog's first layout. Its animation
        // moves the entire window; only compare scrolling after that movement settles.
        for (int retry = 0; retry < 100; retry++) {
            int[] geometry = new int[5];
            runOnMainSync(() -> {
                android.view.WindowInsets insets = decor.getRootWindowInsets();
                geometry[0] = insets != null && insets.isVisible(android.view.WindowInsets.Type.ime()) ? 1 : 0;
                int[] location = new int[2]; decor.getLocationOnScreen(location);
                geometry[1] = location[0]; geometry[2] = location[1];
                geometry[3] = decor.getWidth(); geometry[4] = decor.getHeight();
            });
            stable = geometry[0] == 1 && java.util.Arrays.equals(previous, geometry) ? stable + 1 : 0;
            if (stable >= 5) return;
            previous = geometry; Thread.sleep(50);
        }
        throw new AssertionError("Dialog keyboard did not become visible with stable bounds");
    }
    private void pinnedDialogCloseCheck() throws Exception {
        Context context = getTargetContext();
        try {
            for (int scenario = 0; scenario < 4; scenario++) {
                shell("wm size " + (scenario == 2 ? "740x360" : scenario == 3 ? "320x747" : "360x840"));
                shell("settings put system font_scale " + (scenario == 1 || scenario == 2 ? "2.0" : "1.0"));
                MainActivity screen = startStableMain(context);
                AlertDialog[] dialog = {null}; boolean[] action = {false}; int[] dismissed = {0};
                int mode = scenario;
                try {
                    awaitField(screen, "librarySearch");
                    runOnMainSync(() -> {
                        ReaderDialogs builder = new ReaderDialogs(screen, new ReaderOptions("{\"theme\":" + (mode % 2 == 0 ? 0 : 2) + "}"))
                                .setTitle("A long book title and a long list of chapters")
                                .setMessage("Long content must scroll independently of the close button. ".repeat(120));
                        if (mode == 0 || mode == 1) builder.setNegativeButton("Delete", (d, w) -> action[0] = true)
                                .setPositiveButton("Save", (d, w) -> action[0] = true);
                        else if (mode == 2) builder.setNegativeButton("Cancel", null);
                        else { EditText input = new EditText(screen); input.setText("Search draft"); builder.setView(input); }
                        dialog[0] = builder.show(); dialog[0].setOnDismissListener(d -> dismissed[0]++);
                    });
                    waitForIdleSync(); Thread.sleep(300);
                    View decor = dialog[0].getWindow().getDecorView();
                    if (scenario == 3) awaitDialogKeyboard(decor);
                    if ((dialog[0].getWindow().getAttributes().gravity & Gravity.VERTICAL_GRAVITY_MASK) != Gravity.BOTTOM)
                        throw new AssertionError("App modals must open from the bottom");
                    View close = decor.findViewWithTag("dialog-close");
                    ScrollView scroll = decor.findViewWithTag("dialog-scroll");
                    int[] before = new int[2]; runOnMainSync(() -> close.getLocationOnScreen(before));
                    runOnMainSync(() -> scroll.scrollTo(0, scroll.getChildAt(0).getHeight())); waitForIdleSync();
                    runOnMainSync(() -> {
                        int[] after = new int[2]; close.getLocationOnScreen(after);
                        android.graphics.Rect visible = new android.graphics.Rect();
                        if (!close.getGlobalVisibleRect(visible) || visible.height() != close.getHeight()
                                || visible.width() != close.getWidth() || before[1] != after[1])
                            throw new AssertionError("Close button moved or was clipped while scrolling: scenario=" + mode
                                    + " before=" + java.util.Arrays.toString(before) + " after=" + java.util.Arrays.toString(after)
                                    + " visible=" + visible + " size=" + close.getWidth() + "x" + close.getHeight());
                        if (scroll.getScrollY() <= 0) throw new AssertionError("Dialog body did not scroll");
                        if (close.getContentDescription() == null) throw new AssertionError("Close has no accessible name");
                        if (mode == 0 || mode == 1) {
                            Button secondary = dialog[0].getButton(DialogInterface.BUTTON_NEGATIVE);
                            Button primary = dialog[0].getButton(DialogInterface.BUTTON_POSITIVE);
                            if (primary.getTop() <= secondary.getBottom()) throw new AssertionError("Compact dialog must stack confirmation last");
                        }
                        assertTouchTargets(close);
                    });
                    capture("dialog-pinned-close-" + scenario);
                    // Click without an accessibility helper that could scroll the action into view.
                    runOnMainSync(close::performClick); waitForIdleSync();
                    if (dialog[0].isShowing() || dismissed[0] != 1 || action[0])
                        throw new AssertionError("Close must dismiss once, without saving or deleting");
                } finally { runOnMainSync(() -> { if (dialog[0] != null) dialog[0].dismiss(); screen.finish(); }); }
            }
        } finally {
            shell("wm size 430x932"); shell("settings put system font_scale 1.0");
        }
    }
    private void noticeCheck() throws Exception {
        // Accessibility clicks do not switch the emulator out of the previous suite's keyboard mode.
        // Start with touch, then explicitly acquire keyboard focus and check the extended lifetime.
        setInTouchMode(true);
        Context context = getTargetContext();
        var prefs = context.getSharedPreferences("reader", 0);
        String longTitle = "A very long title ".repeat(20);
        var before = prefs.getAll();
        MainActivity activity = null;
        try {
            prefs.edit().putString("title.demo-ru", longTitle).putBoolean("grid", false)
                    .remove("deleted.demo-ru").remove("deleted.demo-en").commit();
            MainActivity first = startStableMain(context);
            activity = first;
            awaitField(first, "librarySearch");
            click(first, "View & sort");
            clickSystem("Cover grid");
            clickSystem("Date added");
            waitForIdleSync();
            if (!prefs.getBoolean("grid", false) || prefs.getInt("sort", -1) != 2
                    || first.getWindow().getDecorView().findViewWithTag("book-poster") == null)
                throw new AssertionError("Quick layout and sorting did not apply together");
            click(first, "Book actions for The Quiet Orbit");
            clickSystem("Move to Trash");
            assertUndo(first, "demo-en", "The Quiet Orbit");
            View original = first.getWindow().getDecorView().findViewWithTag("library-notice");
            click(first, "Book actions for " + longTitle);
            clickSystem("Move to Trash");
            assertUndo(first, "demo-ru", longTitle);
            if (original != first.getWindow().getDecorView().findViewWithTag("library-notice"))
                throw new AssertionError("Repeated moves must update the same notice");
            long deadline = ((LibraryNotice) field(first, "libraryNotice")).deadline();
            ActivityMonitor monitor = addMonitor(MainActivity.class.getName(), null, false);
            runOnMainSync(first::recreate);
            MainActivity second = (MainActivity) waitForMonitorWithTimeout(monitor, 5000);
            removeMonitor(monitor);
            if (second == null) throw new AssertionError("Missing recreated library");
            activity = second;
            awaitField(second, "librarySearch");
            assertUndo(second, "demo-ru", longTitle);
            if (((LibraryNotice) field(second, "libraryNotice")).deadline() != deadline)
                throw new AssertionError("Recreation restarted the undo deadline");
            capture("undo-recreated");
            click(second, "Undo");
            if (!prefs.getBoolean("deleted.demo-en", false) || prefs.getBoolean("deleted.demo-ru", false))
                throw new AssertionError("Undo must restore only the latest ID");
            click(second, "Book actions for " + longTitle);
            clickSystem("Move to Trash");
            assertUndo(second, "demo-ru", longTitle);
            View action = second.getWindow().getDecorView().findViewWithTag("library-undo");
            runOnMainSync(() -> {
                if (!action.requestFocusFromTouch()) throw new AssertionError("Cannot focus Undo with keyboard");
            });
            Thread.sleep(6300);
            if (!action.isShown() || !action.hasFocus()) throw new AssertionError("Focused Undo expired");
            runOnMainSync(() -> second.getWindow().getDecorView().findViewWithTag(ReaderNavigation.Tab.HOME).requestFocus());
            for (int i = 0; i < 30 && action.isShown(); i++) Thread.sleep(100);
            if (action.isShown() || !prefs.getBoolean("deleted.demo-ru", false))
                throw new AssertionError("Expired notice changed deletion or remained visible");
            click(second, "Shelves");
            clickSystem("Trash");
            click(second, "Restore: " + longTitle);
            if (((EditText) field(second, "librarySearch")).isShown()) throw new AssertionError("Redundant search for a single short row");
            click(second, "Restore: The Quiet Orbit");
            awaitText(second, "Books you remove from your library will appear here.");
        } finally {
            if (activity != null) runOnMainSync(activity::finish);
            setInTouchMode(true);
            var editor = prefs.edit();
            for (String key : new String[]{"title.demo-ru", "grid", "sort", "deleted.demo-en", "deleted.demo-ru"}) {
                Object value = before.get(key);
                if (value instanceof String text) editor.putString(key, text);
                else if (value instanceof Integer number) editor.putInt(key, number);
                else if (value instanceof Boolean flag) editor.putBoolean(key, flag);
                else editor.remove(key);
            }
            editor.commit();
        }
    }
    private void visualCheck() throws Exception {
        libraryConvenienceCheck();
        noticeCheck();
        textSizePreviewCheck();
        pinnedDialogCloseCheck();
        Context context = getTargetContext();
        android.content.SharedPreferences prefs = context.getSharedPreferences("reader", 0);
        prefs.edit().putBoolean("grid", true).putBoolean("favorite.demo-en", true).putBoolean("favorite.demo-ru", true).apply();
        MainActivity activity = startStableMain(context);
        awaitField(activity, "librarySearch");
        for (int theme : new int[]{0, 2}) {
            runOnMainSync(() -> {
                ReaderOptions options = (ReaderOptions) field(activity, "options");
                options.put("theme", theme);
                invoke(activity, "changedOptions");
                setField(activity, "filter", "favorite");
                invoke(activity, "library");
            });
            waitForIdleSync(); Thread.sleep(250);
            capture("visual-library-" + theme);
            if (find(activity.getWindow().getDecorView(), "Read") != null) throw new AssertionError("Redundant Read button");
            runOnMainSync(() -> invoke(activity, "filterDialog"));
            waitForIdleSync(); Thread.sleep(250);
            capture("visual-menu-" + theme);
            getUiAutomation().performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK);
            waitForIdleSync();
            runOnMainSync(() -> invoke(activity, "settings", new Class[]{boolean.class}, false));
            waitForIdleSync(); Thread.sleep(250);
            capture("visual-settings-" + theme);
            String font = context.getResources().getConfiguration().getLocales().get(0).getLanguage().equals("ru") ? "С засечками" : "Serif";
            boolean russian = context.getResources().getConfiguration().getLocales().get(0).getLanguage().equals("ru");
            click(activity, russian ? "Без засечек" : "Sans serif");
            capture("visual-selector-" + theme);
            if (((ReaderOptions) field(activity, "options")).number("font", 0) != 1) throw new AssertionError("Selector did not apply");
            click(activity, font);
            runOnMainSync(activity::onBackPressed);
            final boolean[] accepted = {false};
            runOnMainSync(() -> new ReaderDialogs(activity, (ReaderOptions) field(activity, "options"))
                    .setTitle("Collection settings").setMessage("Long labels and large system text must leave every action reachable. ".repeat(5))
                    .setPositiveButton("Save changes", (dialog, which) -> accepted[0] = true)
                    .setNeutralButton("Create collection", null).setNegativeButton("Cancel", null).show());
            waitForIdleSync(); Thread.sleep(200);
            capture("visual-dialog-" + theme);
            clickSystem("Save changes");
            if (!accepted[0]) throw new AssertionError("Dialog action inaccessible");
        }
        runOnMainSync(() -> invoke(activity, "settings", new Class[]{boolean.class}, true));
        waitForIdleSync();
        runOnMainSync(() -> ((ScrollView) field(activity, "settingsScroll")).scrollTo(0, 200));
        int settingsScrollY = ((ScrollView) field(activity, "settingsScroll")).getScrollY();
        ActivityMonitor monitor = addMonitor(MainActivity.class.getName(), null, false);
        runOnMainSync(activity::recreate);
        MainActivity restored = (MainActivity) waitForMonitorWithTimeout(monitor, 5000);
        removeMonitor(monitor);
        if (restored == null) throw new AssertionError("Activity not recreated");
        awaitField(restored, "settingsScroll");
        waitForIdleSync();
        if (!(boolean) field(restored, "settingsOpen") || !field(restored, "settingsSection").toString().equals("RSVP"))
            throw new AssertionError("Settings route lost on recreation");
        if (((ScrollView) field(restored, "settingsScroll")).getScrollY() != settingsScrollY)
            throw new AssertionError("Settings scroll lost");
        runOnMainSync(restored::onBackPressed);
        awaitField(restored, "librarySearch");
        runOnMainSync(restored::finish);
        chromeVisualCheck();
    }
    private void chromeVisualCheck() throws Exception {
        Context context = getTargetContext();
        var prefs = context.getSharedPreferences("reader", 0);
        String oldOptions = prefs.getString("options", "{}");
        String oldCatalog = prefs.getString("catalog", null);
        prefs.edit().putString("catalog", "https://localhost:1/opds").commit();
        try {
            for (int scenario = 0; scenario < 4; scenario++) {
                int theme = scenario % 2 == 0 ? 0 : 2;
                shell("wm size " + (scenario == 3 ? "740x360" : "430x932"));
                shell("settings put system font_scale " + (scenario >= 2 ? "2.0" : "1.0"));
                shell("settings put global animator_duration_scale " + (scenario >= 2 ? "0" : "1"));
                prefs.edit().putString("options", "{\"theme\":" + theme + "}").commit();
                MainActivity library = startStableMain(context);
                try {
                    awaitField(library, "librarySearch"); waitForIdleSync();
                    assertChrome(library, (ListView) field(library, "libraryList"));
                    assertTouchTargets(library.getWindow().getDecorView());
                    capture("chrome-library-" + scenario);
                    Books.Book book = new Books(context).list().stream().filter(item -> item.id().equals("demo-en")).findFirst().orElseThrow();
                    runOnMainSync(() -> invoke(library, "bookMenu", new Class[]{Books.Book.class}, book));
                    clickSystem("Move to Trash");
                    assertUndo(library, book.id(), book.title());
                    capture("chrome-undo-" + scenario);
                    click(library, "Undo");
                } finally { runOnMainSync(library::finish); }
                CatalogActivity catalog = (CatalogActivity) startActivitySync(new Intent(context, CatalogActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                try {
                    var book = new Flibusta.Entry("Станция «Тишина»", "MJReader Originals", "История о маяке на орбите. A new chapter begins. ".repeat(12),
                            "https://example.test/orbit.epub", "epub", true,
                            new Flibusta.Details("ru", "MJReader Originals", "2026", "urn:mjreader:orbit", java.util.List.of("Научная фантастика"), "564 Kb", 1234));
                    runOnMainSync(() -> {
                        ((java.util.List<Flibusta.Entry>) field(catalog, "entries")).add(book);
                        invoke(catalog, "render");
                    });
                    waitForIdleSync();
                    assertTouchTargets(catalog.getWindow().getDecorView());
                    capture("chrome-catalog-" + scenario);
                    boolean russian = context.getResources().getConfiguration().getLocales().get(0).getLanguage().equals("ru");
                    awaitDestination(catalog, ReaderNavigation.Tab.SEARCH);
                    click(catalog, book.title());
                    waitForIdleSync();
                    AccessibilityNodeInfo window = getUiAutomation().getRootInActiveWindow();
                    String choose = russian ? "Выбрать издание" : "Choose edition";
                    if (window == null || window.findAccessibilityNodeInfosByText(choose).stream()
                            .noneMatch(node -> node.isClickable() && node.isVisibleToUser()))
                        throw new AssertionError("Book details must keep Choose edition visible without scrolling");
                    assertTouchTargets(catalog.getWindow().getDecorView());
                    capture("chrome-book-details-" + scenario);
                    clickSystem(choose);
                    if (!russian) clickSystem("All languages · 1");
                    waitForIdleSync();
                    View format = catalog.getWindow().getDecorView().findViewWithTag("file:" + book.url());
                    if (format == null || !format.isClickable() || !format.getContentDescription().toString().contains("EPUB"))
                        throw new AssertionError("The only advertised EPUB must have its own accessible button");
                    assertTouchTargets(catalog.getWindow().getDecorView());
                    capture("chrome-editions-" + scenario);
                    clickSystem(russian ? "Назад" : "Back");
                    awaitText(catalog, choose);
                    clickSystem(russian ? "Назад" : "Back");
                    if (usesCatalogScaffold(catalog)) awaitCatalogTab(catalog, ReaderNavigation.Tab.DOWNLOADS);
                    else if (catalog.getWindow().getDecorView().findViewWithTag(ReaderNavigation.Tab.DOWNLOADS) == null)
                        throw new AssertionError("Downloads missing from top-level navigation");
                } finally { runOnMainSync(catalog::finish); }
            }
        } finally {
            prefs.edit().putString("options", oldOptions).putString("catalog", oldCatalog).commit();
            shell("wm size 430x932");
            shell("settings put system font_scale 1.0");
            shell("settings put global animator_duration_scale 1");
        }
    }
    private void showcase() throws Exception {
        Context context = getTargetContext();
        var prefs = context.getSharedPreferences("reader", 0);
        String oldOptions = prefs.getString("options", "{}"); boolean oldGrid = prefs.getBoolean("grid", true);
        java.util.List<Books.Book> books = new Books(context).list();
        Books.Book ru = books.stream().filter(b -> b.id().equals("demo-ru")).findFirst().orElseThrow();
        Books.Book en = books.stream().filter(b -> b.id().equals("demo-en")).findFirst().orElseThrow();
        java.util.List<Books.Book> demo = java.util.Arrays.asList(
                new Books.Book("showcase-ru", ru.title(), "MJReader Originals", ru.text(), ru.chapters(), null),
                new Books.Book("showcase-en", en.title(), "MJReader Originals", en.text(), en.chapters(), null),
                new Books.Book("showcase-moon", "Письма с Луны", "MJReader Originals", ru.text()),
                new Books.Book("showcase-stars", "Город между звёздами", "MJReader Originals", ru.text()));
        MainActivity activity = null;
        try {
            prefs.edit().putString("options", "{\"theme\":0,\"size\":21,\"countdown\":false,\"pages\":true}").putBoolean("grid", context.getResources().getConfiguration().screenWidthDp >= 600)
                    .putLong("opened.showcase-ru", System.currentTimeMillis()).putString("status.showcase-ru", "reading").putInt("anchor.showcase-ru", ru.text().length() / 3).apply();
            activity = startStableMain(context);
            awaitField(activity, "librarySearch"); MainActivity screen = activity;
            runOnMainSync(() -> { setField(screen, "books", demo); setField(screen, "sort", 2); invoke(screen, "library"); });
            if (screen.getResources().getConfiguration().screenWidthDp >= 740) {
                waitForIdleSync(); capture("showcase-fold");
                runOnMainSync(() -> invoke(screen, "settingsOverview"));
                capture("showcase-settings-wide");
                return;
            }
            waitForIdleSync(); capture("showcase-library-dark");
            runOnMainSync(() -> { ((ReaderOptions) field(screen, "options")).put("theme", 2); invoke(screen, "changedOptions"); invoke(screen, "library"); });
            waitForIdleSync(); capture("showcase-library-light");
            if (captureReaderPanel) {
                LinearLayout root = (LinearLayout) field(screen, "root");
                panelStates((LinearLayout) root.findViewWithTag(ReaderNavigation.TAG), 0, 1, "navigation-light",
                        "home", "search", "library", "settings");
                panelStates((LinearLayout) root.getChildAt(0), 1, 1, "standard-light", "add");
            }
            runOnMainSync(() -> invoke(screen, "open", new Class[]{Books.Book.class, boolean.class}, demo.get(0), false));
            awaitPages(screen); waitForIdleSync();
            TextView duplicate = ((View) field(screen, "header")).findViewWithTag("reader-book-title");
            if (duplicate != null && duplicate.getVisibility() != View.GONE)
                throw new AssertionError("Book and chapter title are repeated");
            runOnMainSync(() -> {
                ((ReaderOptions) field(screen, "options")).put("theme", 0);
                ((ReaderOptions) field(screen, "options")).put("pages", false);
                invoke(screen, "changedOptions");
                invoke(screen, "jump", new Class[]{int.class}, 0);
            });
            awaitField(screen, "body"); waitForIdleSync(); capture("showcase-reading-dark");
            if (captureReaderPanel) {
                readerPanelStates(screen, "dark");
                runOnMainSync(() -> { ((ReaderOptions) field(screen, "options")).put("theme", 2); invoke(screen, "changedOptions"); });
                awaitField(screen, "body"); waitForIdleSync();
                readerPanelStates(screen, "light");
            }
            runOnMainSync(() -> { ReaderOptions options = (ReaderOptions) field(screen, "options"); options.put("theme", 3); invoke(screen, "changedOptions"); invoke(screen, "jump", new Class[]{int.class}, 0); });
            waitForIdleSync(); capture("showcase-reading");
            runOnMainSync(() -> { ((ReaderOptions) field(screen, "options")).put("theme", 0); invoke(screen, "changedOptions"); setField(screen, "focus", true); invoke(screen, "reader"); });
            waitForIdleSync(); capture("showcase-rsvp");
            runOnMainSync(() -> invoke(screen, "settingsOverview"));
            waitForIdleSync(); capture("showcase-settings");
            runOnMainSync(() -> invoke(screen, "library"));
            runOnMainSync(() -> invoke(screen, "settingsOverview"));
            capture("showcase-settings-home");
            for (SettingsMenu.Section section : new SettingsMenu.Section[]{SettingsMenu.Section.TEXT, SettingsMenu.Section.LAYOUT,
                    SettingsMenu.Section.DISPLAY, SettingsMenu.Section.PAGING, SettingsMenu.Section.RSVP, SettingsMenu.Section.LIBRARY}) {
                runOnMainSync(() -> screen.getWindow().getDecorView().findViewWithTag(section).performClick());
                if (section == SettingsMenu.Section.PAGING)
                    runOnMainSync(() -> screen.getWindow().getDecorView().findViewWithTag("choice-SEGMENT-1").performClick());
                capture("showcase-settings-" + section.name().toLowerCase(Locale.ROOT));
                if (section == SettingsMenu.Section.PAGING) {
                    previewGesture(screen, .9f, .9f);
                    TextView excerpt = screen.getWindow().getDecorView().findViewWithTag("reading-mode-sample");
                    View sample = screen.getWindow().getDecorView().findViewWithTag("reading-mode-preview");
                    if (!excerpt.isShown() || !sample.getContentDescription().toString().contains("2 / 3"))
                        throw new AssertionError("Showcase did not turn a sample page");
                    capture("showcase-settings-page-turn");
                }
                runOnMainSync(screen::onBackPressed);
            }
        } finally {
            if (activity != null) { MainActivity end = activity; runOnMainSync(end::finish); }
            var editor = prefs.edit().putString("options", oldOptions).putBoolean("grid", oldGrid);
            for (String key : prefs.getAll().keySet()) if (key.contains("showcase-")) editor.remove(key);
            editor.apply();
        }
    }
    private void readerPanelStates(MainActivity screen, String theme) throws Exception {
        LinearLayout footer = (LinearLayout) field(screen, "footer");
        View actions = footer.findViewWithTag("reader-panel-actions");
        if (actions instanceof LinearLayout row) panelStates(row, 1, 2, "reader-panel-" + theme, "bookmark", "rsvp");
        else panelStates((LinearLayout) footer.getChildAt(0), 2, 2, "reader-panel-" + theme, "bookmark", "rsvp");
    }
    private void panelStates(LinearLayout tools, int first, int stride, String prefix, String... actions) throws Exception {
        setInTouchMode(true);
        capture(prefix + "-idle");
        for (int index = 0; index < actions.length; index++) {
            View button = tools.getChildAt(first + index * stride);
            int[] point = new int[2];
            runOnMainSync(() -> {
                button.getLocationOnScreen(point);
                point[0] += button.getWidth() / 2;
                point[1] += button.getHeight() / 2;
            });
            String name = prefix + "-" + actions[index];
            long now = android.os.SystemClock.uptimeMillis();
            panelPointer(now, MotionEvent.ACTION_HOVER_MOVE, point[0], point[1], InputDevice.SOURCE_MOUSE);
            runOnMainSync(() -> { if (!button.isHovered()) throw new AssertionError("Hover did not reach " + name); });
            capture(name + "-hover");
            int away = point[1] < 110 ? point[1] + 110 : point[1] - 110;
            panelPointer(now, MotionEvent.ACTION_HOVER_MOVE, point[0], away, InputDevice.SOURCE_MOUSE);
            now = android.os.SystemClock.uptimeMillis();
            panelPointer(now, MotionEvent.ACTION_DOWN, point[0], point[1], InputDevice.SOURCE_TOUCHSCREEN);
            android.os.SystemClock.sleep(ViewConfiguration.getTapTimeout() + 30);
            runOnMainSync(() -> { if (!button.isPressed()) throw new AssertionError("Press did not reach " + name); });
            capture(name + "-pressed");
            panelPointer(now, MotionEvent.ACTION_CANCEL, point[0], point[1], InputDevice.SOURCE_TOUCHSCREEN);
            sendKeyDownUpSync(KeyEvent.KEYCODE_TAB);
            waitForIdleSync();
            runOnMainSync(() -> { if (!button.requestFocus()) throw new AssertionError("Could not focus " + name); });
            capture(name + "-focus");
            setInTouchMode(true);
        }
    }
    private void panelPointer(long down, int action, int x, int y, int source) {
        MotionEvent event = MotionEvent.obtain(down, android.os.SystemClock.uptimeMillis(), action, x, y, 0);
        event.setSource(source);
        try {
            if (!getUiAutomation().injectInputEvent(event, true)) throw new AssertionError("Reader panel input injection failed");
        } finally { event.recycle(); }
    }
    private void narrowScreenCheck() throws Exception {
        Context context = getTargetContext(); var prefs = context.getSharedPreferences("reader", 0);
        String saved = prefs.getString("options", "{}");
        try {
            for (int scenario = 0; scenario < 4; scenario++) {
                boolean large = scenario == 3;
                // 1080x2520 is the Flip 7 inner-panel resolution; 420 dpi is a test density, not an OEM default.
                shell("wm size " + (scenario == 1 ? "1080x2520" : scenario == 2 ? "320x747" : "360x840"));
                shell("wm density " + (scenario == 1 ? "420" : "160"));
                shell("settings put system font_scale " + (large ? "2.0" : "1.0"));
                shell("cmd locale set-app-locales com.mjreader --locales " + (scenario == 1 ? "en-US" : "ru"));
                prefs.edit().putString("options", "{\"theme\":" + (scenario == 1 || scenario == 2 ? 2 : 0) + ",\"pages\":true}").commit();
                MainActivity screen = startStableMain(context);
                try {
                    awaitField(screen, "librarySearch"); waitForIdleSync();
                    assertChrome(screen, (ListView) field(screen, "libraryList"));
                    assertShelvesButton(screen, scenario == 1 ? "Shelves" : "Полки");
                    if (scenario == 0) {
                        assertFloatingInsets(screen, true);
                        checkHiddenSystemNavigation(screen);
                    }
                    assertTouchTargets(screen.getWindow().getDecorView());
                    runOnMainSync(() -> assertIconActions(screen.getWindow().getDecorView().findViewWithTag(ReaderNavigation.TAG),
                            ReaderNavigation.Tab.values().length));
                    capture("narrow-library-" + scenario);
                    Books.Book book = new Books(context).list().stream().filter(b -> b.id().equals("demo-en")).findFirst().orElseThrow();
                    runOnMainSync(() -> invoke(screen, "open", new Class[]{Books.Book.class, boolean.class}, book, false));
                    ReaderPages pages = awaitPages(screen); waitForIdleSync();
                    if (pages.columns() != 1) throw new AssertionError("Narrow reader must show one page");
                    if (scenario == 0) assertFloatingInsets(screen, false);
                    assertTouchTargets(screen.getWindow().getDecorView());
                    assertReadableActions((View) field(screen, "footer"));
                    capture("narrow-reader-" + scenario);
                    int anchor = (int) field(screen, "anchor");
                    runOnMainSync(() -> { ((ReaderOptions) field(screen, "options")).put("pages", false); invoke(screen, "changedOptions"); });
                    awaitField(screen, "body"); waitForIdleSync();
                    if ((int) field(screen, "anchor") != anchor) throw new AssertionError("Narrow reading mode switch moved anchor");
                    capture("narrow-scroll-" + scenario);
                    runOnMainSync(() -> invoke(screen, "settingsOverview")); waitForIdleSync();
                    assertTouchTargets(screen.getWindow().getDecorView());
                    String textSection = scenario == 1 ? "Font & size" : "Шрифт и интервалы";
                    click(screen, textSection);
                    View settings = screen.getWindow().getDecorView();
                    assertTouchTargets(settings);
                    if (settings.findViewWithTag("text-size-preview") == null || settings.findViewWithTag("updates-entry") != null)
                        throw new AssertionError("Narrow reader settings have the wrong controls");
                    capture("narrow-settings-" + scenario);
                    runOnMainSync(screen::onBackPressed);
                    runOnMainSync(screen::onBackPressed);
                    runOnMainSync(screen::onBackPressed);
                    clickTab(screen, ReaderNavigation.Tab.SETTINGS);
                    Thread.sleep(300); waitForIdleSync();
                    runOnMainSync(() -> {
                        ScrollView scroll = (ScrollView) field(screen, "settingsScroll");
                        scroll.scrollTo(0, scroll.getChildAt(0).getHeight());
                    });
                    waitForIdleSync(); capture("narrow-updates-" + scenario);
                    View updates = screen.getWindow().getDecorView().findViewWithTag("updates-entry");
                    android.graphics.Rect visible = new android.graphics.Rect();
                    if (updates == null || !updates.isClickable()) throw new AssertionError("Updates entry missing on scenario " + scenario);
                    if (!updates.getGlobalVisibleRect(visible) || visible.height() < updates.getHeight())
                        throw new AssertionError("Updates entry clipped on scenario " + scenario + ": " + visible + ", height=" + updates.getHeight());
                    assertTouchTargets(updates);
                } finally { runOnMainSync(screen::finish); }
                CatalogActivity catalog = (CatalogActivity) startActivitySync(new Intent(context, CatalogActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                try {
                    runOnMainSync(() -> {
                        ((java.util.List<Flibusta.Entry>) field(catalog, "entries")).add(new Flibusta.Entry("Станция «Тишина»", "MJReader Originals",
                                "История о маяке на орбите. A new chapter begins.", "https://example.test/orbit.epub", "epub", true));
                        invoke(catalog, "render");
                    }); waitForIdleSync();
                    assertChrome(catalog, (ListView) field(catalog, "resultsList"));
                    assertTouchTargets(catalog.getWindow().getDecorView());
                    assertReadableActions(catalog.getWindow().getDecorView());
                    runOnMainSync(() -> {
                        ViewGroup root = (ViewGroup) field(catalog, "root");
                        boolean russian = catalog.getResources().getConfiguration().getLocales().get(0).getLanguage().equals("ru");
                        View options = find(root, russian ? "Параметры поиска" : "Search options");
                        if (options == null || !options.isClickable()) throw new AssertionError("Search options unreachable");
                    });
                    capture("narrow-catalog-" + scenario);
                    runOnMainSync(() -> invoke(catalog, "switchTab", new Class[]{boolean.class}, true)); waitForIdleSync();
                    assertReadableActions(catalog.getWindow().getDecorView()); capture("narrow-downloads-" + scenario);
                } finally { runOnMainSync(catalog::finish); }
            }
        } finally {
            prefs.edit().putString("options", saved).commit();
            shell("wm size 430x932"); shell("wm density 160"); shell("settings put system font_scale 1.0");
            shell("cmd locale set-app-locales com.mjreader --locales en-US");
        }
    }
    private void assertReadableActions(View view) {
        if (!view.isShown()) return;
        if (view instanceof Button button && button.getText().length() > 0) {
            android.graphics.Rect visible = new android.graphics.Rect();
            if (button.getGlobalVisibleRect(visible) && visible.height() == button.getHeight()) {
                android.text.Layout layout = button.getLayout(); String text = button.getText().toString();
                for (int line = 0; line < layout.getLineCount(); line++) {
                    int end = layout.getLineEnd(line);
                    if (layout.getEllipsisCount(line) > 0 || end > 0 && end < text.length()
                            && Character.isLetterOrDigit(text.charAt(end - 1)) && Character.isLetterOrDigit(text.charAt(end)))
                        throw new AssertionError("Action label split or clipped: " + text);
                }
            }
        }
        if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) assertReadableActions(group.getChildAt(i));
    }
    private void adaptiveCheck() throws Exception {
        Context context = getTargetContext();
        var prefs = context.getSharedPreferences("reader", 0);
        String oldOptions = prefs.getString("options", "{}"); boolean oldGrid = prefs.getBoolean("grid", true);
        java.util.List<Books.Book> fixtures = new java.util.ArrayList<>();
        MainActivity screen = null; CatalogActivity catalog = null;
        try {
            prefs.edit().putString("options", "{\"theme\":0}").putBoolean("grid", true).commit();
            Books store = new Books(context);
            for (int i = 0; i < 24; i++) {
                File source = new File(context.getCacheDir(), String.format(java.util.Locale.ROOT, "QA Fold %02d.txt", i));
                String title = "QA Fold " + i + (i % 2 == 0 ? " with a much longer book title" : "");
                java.nio.file.Files.write(source.toPath(), (title + "\n" + "История начинается здесь. A new chapter begins. ".repeat(180)).getBytes(StandardCharsets.UTF_8));
                fixtures.add(store.importBook(source)); source.delete();
            }
            screen = startStableMain(context);
            awaitField(screen, "librarySearch");
            MainActivity first = screen;
            var deleted = prefs.edit();
            for (Books.Book book : fixtures) deleted.putBoolean("deleted." + book.id(), true);
            deleted.commit();
            runOnMainSync(() -> invoke(first, "showShelf", new Class[]{String.class}, "trash"));
            waitForIdleSync();
            if (!((EditText) field(first, "librarySearch")).isShown()) throw new AssertionError("Missing Trash search in long list");
            runOnMainSync(() -> ((EditText) field(first, "librarySearch")).setText("missing result"));
            awaitText(first, "No matching books");
            if (!((EditText) field(first, "librarySearch")).isShown()) throw new AssertionError("Zero matches hid the active search");
            click(first, "Clear search");
            var restored = prefs.edit();
            for (Books.Book book : fixtures) restored.remove("deleted." + book.id());
            restored.commit();
            click(first, "Back");
            runOnMainSync(() -> ((EditText) field(first, "librarySearch")).setText("QA Fold")); waitForIdleSync(); Thread.sleep(500);
            for (String size : new String[]{"360x840", "540x840", "800x900", "900x900", "1040x720", "360x840"}) {
                screen = resize(screen, size); awaitField(screen, "librarySearch"); waitForIdleSync();
                MainActivity current = screen;
                ListView list = (ListView) field(current, "libraryList");
                runOnMainSync(() -> list.setSelectionFromTop(2, -24)); waitForIdleSync();
                assertChrome(current, list);
                int columns = (int) call(field(current, "adapter"), "columns");
                int width = context.getResources().getConfiguration().screenWidthDp;
                if (width >= 720 && columns < 4 || width < 500 && columns != 2) throw new AssertionError("Adaptive grid: " + width + " / " + columns);
                if (width >= 500 && width < 600 && columns != 3 || width >= 900 && width < 1000 && columns < 5) throw new AssertionError("Grid did not adapt without recreation");
                View row = list.getChildAt(0);
                if (row == null || row.getHeight() < 150) throw new AssertionError("Collapsed book cards");
                runOnMainSync(() -> {
                    ViewGroup posters = (ViewGroup) row;
                    int height = posters.getChildAt(0).getHeight();
                    for (int slot = 0; slot < columns; slot++) {
                        View poster = posters.getChildAt(slot * 2);
                        View art = poster.findViewWithTag("book-artwork");
                        if (!"book-poster".equals(poster.getTag()) || poster.getHeight() != height
                                || height != Math.round(poster.getWidth() * 1.5f) || art.getHeight() != height)
                            throw new AssertionError("Library posters must use equal 2:3 frames with full-height covers");
                    }
                });
                int bookIndex = (int) field(current, "libraryBookIndex");
                ActivityMonitor monitor = addMonitor(MainActivity.class.getName(), null, false); runOnMainSync(current::recreate);
                screen = (MainActivity) waitForMonitorWithTimeout(monitor, 5000); removeMonitor(monitor); awaitField(screen, "librarySearch"); waitForIdleSync();
                if ((int) field(screen, "libraryBookIndex") != bookIndex) throw new AssertionError("Library position lost on recreation");
                assertTouchTargets(screen.getWindow().getDecorView()); capture("adaptive-library-" + size);
            }
            MainActivity folded = screen;
            int index = (int) field(folded, "libraryBookIndex");
            int offset = (int) field(folded, "libraryOffset");
            Books.Book moved = ((java.util.List<Books.Book>) field(field(folded, "adapter"), "visible")).get(index);
            click(folded, "Book actions for " + moved.title());
            clickSystem("Move to Trash");
            assertUndo(folded, moved.id(), moved.title());
            if ((int) field(folded, "libraryBookIndex") != index || (int) field(folded, "libraryOffset") != offset)
                throw new AssertionError("Move jumped in scrolled filtered grid");
            screen = resize(folded, "800x900");
            assertUndo(screen, moved.id(), moved.title());
            capture("adaptive-undo");
            click(screen, "Undo");
            if (!field(screen, "query").equals("QA Fold") || prefs.getBoolean("deleted." + moved.id(), false))
                throw new AssertionError("Undo lost the active search or did not restore the book after unfolding");
            screen = resize(screen, "360x840");
            MainActivity current = screen;
            runOnMainSync(() -> invoke(current, "open", new Class[]{Books.Book.class, boolean.class}, fixtures.get(0), false));
            awaitField(current, "body"); waitForIdleSync();
            runOnMainSync(() -> { invoke(current, "jump", new Class[]{int.class}, 3000); invoke(current, "setFullscreen", new Class[]{boolean.class}, true); });
            waitForIdleSync(); int anchor = (int) field(current, "anchor");
            screen = resize(current, "800x900"); awaitField(screen, "body"); waitForIdleSync();
            if (Math.abs((int) field(screen, "anchor") - anchor) > 100 || !(boolean) field(screen, "fullscreen")) throw new AssertionError("Reading position/fullscreen lost on unfold");
            if (field(screen, "pageReader") != null || ((TextView) field(screen, "body")).getWidth() > 710 * context.getResources().getDisplayMetrics().density) throw new AssertionError("Default scrolling or bounded width lost");
            capture("adaptive-reader-wide");
            screen = resize(screen, "740x900"); awaitField(screen, "body"); waitForIdleSync();
            if (Math.abs((int) field(screen, "anchor") - anchor) > 100 || !(boolean) field(screen, "fullscreen")) throw new AssertionError("Reader anchor lost on small resize");
            MainActivity opened = screen; runOnMainSync(opened::finish); screen = null;
            catalog = (CatalogActivity) startActivitySync(new Intent(context, CatalogActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); waitForIdleSync();
            CatalogActivity initial = catalog;
            runOnMainSync(() -> {
                java.util.List<Flibusta.Entry> entries = (java.util.List<Flibusta.Entry>) field(initial, "entries");
                for (int i = 0; i < 40; i++) entries.add(new Flibusta.Entry("Орбита · глава " + i, "MJReader", "История о новых мирах. A journey through distant worlds.", "https://example.test/book/" + i, "epub", true));
                setField(initial, "currentUrl", "https://example.test/opds"); setField(initial, "message", "Каталог · 40"); invoke(initial, "render");
                ((EditText) field(initial, "input")).setText("Черновик запроса");
                ((ListView) field(initial, "resultsList")).setSelectionFromTop(4, -20);
            }); waitForIdleSync();
            assertChrome(initial, (ListView) field(initial, "resultsList"));
            capture("adaptive-catalog-wide");
            ActivityMonitor monitor = addMonitor(CatalogActivity.class.getName(), null, false);
            shell("wm size 360x840"); catalog = (CatalogActivity) waitForMonitorWithTimeout(monitor, 5000); removeMonitor(monitor); waitForIdleSync();
            if (catalog == null || (boolean) field(catalog, "busy") || ((java.util.List<?>) field(catalog, "entries")).size() != 40) throw new AssertionError("Catalog refetched on fold");
            if (!((EditText) field(catalog, "input")).getText().toString().equals("Черновик запроса")) throw new AssertionError("Search draft lost");
            if (((ListView) field(catalog, "resultsList")).getFirstVisiblePosition() < 5) throw new AssertionError("Catalog scroll lost on fold");
            for (int theme : new int[]{0, 2}) {
                ReaderOptions options = new ReaderOptions("{\"theme\":" + theme + "}");
                android.graphics.drawable.GradientDrawable normal = new android.graphics.drawable.GradientDrawable(); normal.setColor(options.accent());
                android.graphics.drawable.Drawable states = options.feedback(normal, 1);
                states.setState(new int[]{android.R.attr.state_enabled}); Object idle = states.getCurrent();
                for (int state : new int[]{android.R.attr.state_pressed, android.R.attr.state_hovered, android.R.attr.state_focused}) {
                    states.setState(new int[]{android.R.attr.state_enabled, state}); if (states.getCurrent() == idle) throw new AssertionError("Missing interaction feedback");
                }
                states.setState(new int[]{}); if (states.getCurrent() == idle) throw new AssertionError("Missing disabled feedback");
            }
        } finally {
            if (screen != null) { MainActivity end = screen; runOnMainSync(end::finish); }
            if (catalog != null) { CatalogActivity end = catalog; runOnMainSync(end::finish); }
            for (Books.Book book : fixtures) {
                prefs.edit().remove("deleted." + book.id()).apply();
                new File(context.getFilesDir(), "books/" + book.id() + ".json").delete();
            }
            prefs.edit().putString("options", oldOptions).putBoolean("grid", oldGrid).commit();
            shell("wm size 430x932");
        }
    }
    private ReaderPages awaitPages(MainActivity activity) throws Exception {
        waitForIdleSync();
        for (int i = 0; i < 100; i++) {
            ReaderPages[] found = {null};
            runOnMainSync(() -> { ReaderPages view = (ReaderPages) field(activity, "pageReader"); if (view != null && view.ready()) found[0] = view; });
            if (found[0] != null) return found[0];
            Thread.sleep(50);
        }
        throw new AssertionError("Pages were not laid out");
    }
    @Override public void callActivityOnCreate(Activity activity, Bundle state) {
        var gate = holdLibrary;
        if (gate != null && activity instanceof MainActivity) {
            ((java.util.concurrent.ExecutorService) field(activity, "worker")).execute(() -> {
                try { gate.await(10, java.util.concurrent.TimeUnit.SECONDS); }
                catch (InterruptedException error) { Thread.currentThread().interrupt(); }
            });
        }
        super.callActivityOnCreate(activity, state);
        // A fast swipe may finish before waitForMonitorWithTimeout returns.
        var arrival = catalogArrival;
        if (arrival != null && activity instanceof CatalogActivity) {
            View decor = activity.getWindow().getDecorView();
            decor.getViewTreeObserver().addOnDrawListener(new ViewTreeObserver.OnDrawListener() {
                @Override public void onDraw() {
                    if (arrival.getCount() == 0 || !hasSwipeArrival(activity, 1)) return;
                    arrival.countDown();
                    decor.post(() -> decor.getViewTreeObserver().removeOnDrawListener(this));
                }
            });
        }
        if (!watchStartup || !(activity instanceof MainActivity)) return;
        View decor = activity.getWindow().getDecorView();
        decor.getViewTreeObserver().addOnDrawListener(new ViewTreeObserver.OnDrawListener() {
            @Override public void onDraw() {
                StartupBanner banner = (StartupBanner) field(activity, "startup");
                if (banner == null || !(field(banner, "reveal") instanceof android.animation.ValueAnimator reveal)) return;
                if (startupReveal == null) {
                    reveal.pause();
                    startupReveal = reveal;
                    // OnDrawListener cannot be removed during draw dispatch.
                    decor.post(() -> decor.getViewTreeObserver().removeOnDrawListener(this));
                }
            }
        });
    }
    private void startupCheck(Context context) throws Exception {
        runOnMainSync(() -> {
            StartupBanner early = new StartupBanner(context);
            boolean[] complete = {false};
            android.animation.ValueAnimator entrance = (android.animation.ValueAnimator) field(early, "entrance");
            if (entrance.getDuration() != 700) throw new AssertionError("The light orbit must play once for 700 ms");
            if (find(early, "MJ Reader") == null || find(early, context.getString(R.string.loading_books)) != null)
                throw new AssertionError("Splash must show the MJ Reader wordmark without a loading caption");
            entrance.start();
            early.reveal(() -> complete[0] = true);
            if (entrance.isRunning() || field(early, "entrance") != null)
                throw new AssertionError("A ready library must interrupt the orbit");
            if (!(field(early, "reveal") instanceof android.animation.ValueAnimator reveal)
                    || reveal.getDuration() != 160)
                throw new AssertionError("A ready library needs only the short reveal");
            reveal.end();
            if (!complete[0]) throw new AssertionError("Startup never completed");
            for (int theme = 0; theme < 4; theme++) {
                ReaderOptions legacy = new ReaderOptions("{\"accent\":0,\"theme\":" + theme + ",\"size\":26}");
                ReaderOptions defaults = new ReaderOptions("{\"theme\":" + theme + "}");
                if (legacy.accent() != (legacy.light() ? 0xFF8B276B : 0xFFFFA4E2)
                        || defaults.accent() != defaults.brand() || legacy.number("size", 0) != 26)
                    throw new AssertionError("Legacy index zero must become pink without resetting reading options");
            }
        });
        Intent launch = new Intent(Intent.ACTION_MAIN).setClass(context, MainActivity.class)
                .addCategory(Intent.CATEGORY_LAUNCHER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        watchStartup = true;
        MainActivity activity;
        try { activity = (MainActivity) startActivitySync(launch); }
        finally { watchStartup = false; }
        try {
            boolean[] paused = {false};
            for (int attempt = 0; attempt < 200 && !paused[0]; attempt++) {
                runOnMainSync(() -> paused[0] = startupReveal != null);
                if (!paused[0]) Thread.sleep(10);
            }
            if (!paused[0]) throw new AssertionError("Missing animated startup reveal on a drawn frame");
            boolean[] checked = {false};
            for (int attempt = 0; attempt < 200 && !checked[0]; attempt++) {
                runOnMainSync(() -> {
                    StartupBanner banner = (StartupBanner) field(activity, "startup");
                    if (banner == null || startupReveal == null) return;
                    android.animation.ValueAnimator reveal = startupReveal;
                    View library = (View) field(activity, "root");
                    if (!library.isLaidOut()) return;
                    reveal.setCurrentFraction(.5f);
                    if (banner.getAlpha() <= 0f || banner.getAlpha() >= 1f
                            || field(banner, "entrance") != null
                            || banner.getChildAt(0).getAlpha() != 0f || banner.getChildAt(1).getAlpha() != 0f
                            || banner.getChildAt(0).getScaleX() <= 1f || banner.getChildAt(0).getScaleX() > 1.08f
                            || library.getParent() != banner.getParent() || library.getAlpha() != 1f || library.getScaleX() != 1f
                            || library.getImportantForAccessibility() != View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS)
                        throw new AssertionError("Startup must reveal the positioned library beneath the fading splash");
                    reveal.end();
                    if (banner.getParent() != null || field(activity, "startup") != null || field(activity, "root") != library
                            || library.getImportantForAccessibility() != View.IMPORTANT_FOR_ACCESSIBILITY_AUTO)
                        throw new AssertionError("Startup must remove the overlay and expose the same library");
                    checked[0] = true;
                });
                if (!checked[0]) Thread.sleep(10);
            }
            if (!checked[0]) throw new AssertionError("Missing animated startup reveal on a drawn frame");
        } finally { runOnMainSync(() -> { startupReveal = null; activity.finish(); }); }
        MainActivity warm = (MainActivity) startActivitySync(launch);
        try {
            runOnMainSync(() -> {
                if (field(warm, "startup") != null) throw new AssertionError("Warm launch replayed the startup animation");
            });
        } finally { runOnMainSync(warm::finish); }
        runOnMainSync(() -> setField(activity, "activityCreated", false));
        var gate = new java.util.concurrent.CountDownLatch(1);
        holdLibrary = gate;
        MainActivity slow;
        try { slow = (MainActivity) startActivitySync(launch); }
        finally { holdLibrary = null; }
        try {
            boolean[] loading = {false};
            for (int attempt = 0; attempt < 125 && !loading[0]; attempt++) {
                runOnMainSync(() -> loading[0] = field(slow, "startup") == null
                        && find(slow.getWindow().getDecorView(), context.getString(R.string.loading_books)) != null
                        && slow.getWindow().getDecorView().findViewWithTag("reader-loading-skeleton") instanceof ReaderSkeleton skeleton
                        && skeleton.isLaidOut());
                if (!loading[0]) Thread.sleep(20);
            }
            if (!loading[0]) throw new AssertionError("Slow startup must use the normal library loading indicator");
            checkSkeletonPulse(slow);
            capture("startup-slow-loading");
            gate.countDown();
            awaitField(slow, "libraryList");
        } finally { gate.countDown(); runOnMainSync(slow::finish); }
    }

    private void checkSkeletonPulse(MainActivity activity) throws Exception {
        ReaderSkeleton skeleton = activity.getWindow().getDecorView().findViewWithTag("reader-loading-skeleton");
        int initial = skeletonCoverColor(skeleton);
        boolean changed = false;
        for (int attempt = 0; attempt < 15 && !changed; attempt++) {
            Thread.sleep(100);
            changed = skeletonCoverColor(skeleton) != initial;
        }
        if (!changed) throw new AssertionError("The loading skeleton must pulse");

        try {
            shell("settings put global animator_duration_scale 0");
            awaitAnimatorState(false);
            int base = ((ReaderOptions) field(activity, "options")).surfaceHigh();
            if (skeletonCoverColor(skeleton) != base)
                throw new AssertionError("The loading skeleton must use its resting tone with animations disabled");
        } finally {
            shell("settings put global animator_duration_scale 1");
            awaitAnimatorState(true);
        }
    }

    private int skeletonCoverColor(ReaderSkeleton skeleton) {
        int[] color = new int[1];
        runOnMainSync(() -> {
            int height = skeleton.getHeight();
            int cover = (int) Math.min(height * .66f, skeleton.getWidth() * .36f);
            var bitmap = android.graphics.Bitmap.createBitmap(skeleton.getWidth(), height,
                    android.graphics.Bitmap.Config.ARGB_8888);
            try {
                skeleton.draw(new android.graphics.Canvas(bitmap));
                int start = skeleton.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? bitmap.getWidth() - cover : 0;
                color[0] = bitmap.getPixel(start + cover / 4, height / 2);
                if (color[0] != bitmap.getPixel(start + cover * 3 / 4, height / 2))
                    throw new AssertionError("The skeleton must pulse evenly across the whole cover shape");
            } finally {
                bitmap.recycle();
            }
        });
        return color[0];
    }

    private void bookTransitionCheck(Context context) throws Exception {
        var prefs = context.getSharedPreferences("reader", 0);
        boolean grid = prefs.getBoolean("grid", true);
        prefs.edit().putBoolean("grid", true).commit();
        try {
            for (int scale : new int[]{1, 0}) {
                shell("settings put global animator_duration_scale " + scale);
                awaitAnimatorState(scale != 0);
                MainActivity activity = startStableMain(context);
                try {
                    View library = (View) field(activity, "root");
                    runOnMainSync(() -> {
                        View poster = activity.getWindow().getDecorView().findViewWithTag("book-poster");
                        if (poster == null || !poster.performClick()) throw new AssertionError("Book poster is not ready to open");
                        BookTransition opening = (BookTransition) field(activity, "bookTransition");
                        if ((opening != null) != (scale != 0))
                            throw new AssertionError("Book opening did not follow Android's animation setting");
                        if (opening != null) {
                            View next = (View) field(activity, "root");
                            if (!library.isAttachedToWindow() || library.getParent() != next.getParent()
                                    || library.getAlpha() != 1f || next.getAlpha() != 0f)
                                throw new AssertionError("The library must stay visible while preparing the reader");
                        }
                    });
                    awaitField(activity, "reading");
                    awaitBookTransition(activity);
                    runOnMainSync(() -> {
                        View next = (View) field(activity, "root");
                        if (library.isAttachedToWindow() || !next.isAttachedToWindow()
                                || next.getAlpha() != 1f || next.getTranslationX() != 0f)
                            throw new AssertionError("The completed opening must leave the reader fully visible");
                    });
                    View initialReader = (View) field(activity, "root");
                    ViewGroup footer = (ViewGroup) field(activity, "footer");
                    Button rsvp = (Button) find(footer, context.getString(R.string.rsvp_action));
                    if (rsvp == null) throw new AssertionError("Missing RSVP action");
                    runOnMainSync(() -> {
                        ViewGroup row = (ViewGroup) rsvp.getParent();
                        if ("reader-panel-actions".equals(row.getTag())) {
                            if (footer.getChildCount() != 2 || row.getChildCount() != 4
                                    || row.getChildAt(1) != find(footer, "Add bookmark")
                                    || row.getChildAt(3) != rsvp || rsvp.getHeight() < Math.round(48 * activity.getResources().getDisplayMetrics().density))
                                throw new AssertionError("Expanded reader dock must keep the progress row and four accessible actions");
                        } else {
                            if (footer.getChildCount() != 1 || row.getChildAt(row.getChildCount() - 3) != find(footer, "Add bookmark"))
                                throw new AssertionError("Compact reader dock must keep RSVP beside the bookmark");
                            assertIconButton(rsvp);
                        }
                        rsvp.performClick();
                    });
                    waitForIdleSync();
                    runOnMainSync(() -> {
                        ViewGroup header = (ViewGroup) field(activity, "header");
                        Button back = (Button) ((ViewGroup) header.getChildAt(0)).getChildAt(0);
                        if (!context.getString(R.string.back_to_text).equals(back.getContentDescription()))
                            throw new AssertionError("RSVP must return to text from the standard header position");
                        assertIconButton(back);
                        back.performClick();
                    });
                    waitForIdleSync();
                    runOnMainSync(() -> {
                        View reader = (View) field(activity, "root");
                        if (reader == initialReader || (boolean) field(activity, "focus"))
                            throw new AssertionError("RSVP back must return to the book");
                        View outgoingText = (View) field(activity, "body");
                        if (scale == 0) activity.onBackPressed();
                        else {
                            View back = find(reader, context.getString(R.string.back));
                            if (back == null || !back.performClick()) throw new AssertionError("Missing reader back action");
                        }
                        BookTransition closing = (BookTransition) field(activity, "bookTransition");
                        View next = (View) field(activity, "root");
                        if ((closing != null) != (scale != 0) || reader.isAttachedToWindow() != (scale != 0)
                                || next.getTranslationX() != 0f || next.getAlpha() != 1f)
                            throw new AssertionError("Closing must reveal a stationary library and respect reduced motion");
                        if (outgoingText != null && closing != null) {
                            // Accessibility prefetch can still reach the outgoing text before the slide ends.
                            var node = outgoingText.createAccessibilityNodeInfo();
                            if (node != null) node.recycle();
                            if (outgoingText.performAccessibilityAction(ReaderText.NOTE_ACTION, null))
                                throw new AssertionError("Outgoing text must not open a note after leaving");
                        }
                    });
                    awaitBookTransition(activity);
                    runOnMainSync(() -> {
                        View next = (View) field(activity, "root");
                        if (field(activity, "current") != null || !next.isAttachedToWindow()
                                || next.getImportantForAccessibility() == View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS)
                            throw new AssertionError("Closing must leave the library accessible");
                    });
                } finally { runOnMainSync(activity::finish); }
            }
        } finally {
            prefs.edit().putBoolean("grid", grid).commit();
            shell("settings put global animator_duration_scale 1");
        }
    }
    private void awaitBookTransition(MainActivity activity) throws Exception {
        for (int retry = 0; retry < 100; retry++) {
            boolean[] cleared = {false};
            runOnMainSync(() -> cleared[0] = field(activity, "bookTransition") == null);
            if (cleared[0]) return;
            Thread.sleep(20);
        }
        throw new AssertionError("Book transition outlived navigation");
    }
    private void navigationMotionCheck(Context context) throws Exception {
        setInTouchMode(true);
        MainActivity activity = startStableMain(context);
        try {
            runOnMainSync(() -> {
                View root = (View) field(activity, "root");
                root.findViewWithTag(ReaderNavigation.Tab.SETTINGS).performClick();
                View next = (View) field(activity, "root");
                View dock = next.findViewWithTag(ReaderNavigation.TAG);
                View content = (View) field(activity, "settingsScroll");
                if (content.getTranslationY() <= 0 || content.getAlpha() >= 1
                        || next.getAlpha() != 1 || next.getTranslationY() != 0
                        || dock.getAlpha() != 1 || dock.getTranslationY() != 0)
                    throw new AssertionError("Tab entrance must animate only the incoming content");
                dock.findViewWithTag(ReaderNavigation.Tab.HOME).performClick();
                View library = (View) field(activity, "root");
                if (!library.findViewWithTag(ReaderNavigation.Tab.HOME).isSelected())
                    throw new AssertionError("A rapid tab switch left the wrong destination selected");
            });
            try {
                runOnMainSync(() -> {
                    View root = (View) field(activity, "root");
                    root.findViewWithTag(ReaderNavigation.Tab.SETTINGS).performClick();
                });
                waitForIdleSync();
                checkInterruptedSettingsEntrance(activity);
                sendKeyDownUpSync(KeyEvent.KEYCODE_TAB);
                waitForIdleSync();
                Object[] sectionTag = {null};
                runOnMainSync(() -> {
                    TextView section = find((View) field(activity, "settingsScroll"), "Theme & screen");
                    View link = (View) section.getParent().getParent();
                    sectionTag[0] = link.getTag();
                    if (!link.requestFocus() || !link.performClick()) throw new AssertionError("Could not open a settings section with focus");
                    View page = (View) field(activity, "settingsScroll");
                    if (page.getTranslationY() != 0 || page.getAlpha() != 1)
                        throw new AssertionError("A keyboard destination must appear immediately");
                });
                waitForIdleSync();
                runOnMainSync(activity::onBackPressed);
                waitForIdleSync();
                runOnMainSync(() -> {
                    View restored = ((View) field(activity, "settingsScroll")).findViewWithTag(sectionTag[0]);
                    if (restored == null || !restored.isFocused()) throw new AssertionError("Back did not return keyboard focus to the settings section");
                });
            } finally { setInTouchMode(true); }
            swipeNavigationCheck(activity);
            AlertDialog[] picker = {null};
            String[] chapters = new String[36];
            for (int i = 0; i < chapters.length; i++) chapters[i] = "Chapter " + (i + 1);
            int currentChapter = 27;
            int[] choice = {-1};
            setInTouchMode(true);
            runOnMainSync(() -> {
                picker[0] = new ReaderDialogs(activity, (ReaderOptions) field(activity, "options"))
                        .setTitle("Contents").setItems(chapters, currentChapter, (dialog, which) -> choice[0] = which)
                        .setNegativeButton(android.R.string.cancel, null).show();
                View panel = picker[0].getWindow().getDecorView().findViewWithTag("dialog-panel");
                if (panel.getTranslationY() <= 0 || panel.getAlpha() >= 1)
                    throw new AssertionError("A dimmed touch sheet must enter from below");
            });
            try {
                waitForIdleSync();
                capture("contents-current-chapter");
                runOnMainSync(() -> {
                    View decor = picker[0].getWindow().getDecorView();
                    View panel = decor.findViewWithTag("dialog-panel");
                    if (panel.getTranslationY() != 0 || panel.getAlpha() != 1)
                        throw new AssertionError("The sheet did not settle");
                    Button current = decor.findViewWithTag("dialog-item-" + currentChapter);
                    var info = current.createAccessibilityNodeInfo();
                    var bounds = new android.graphics.Rect();
                    if (!current.getText().toString().equals(chapters[currentChapter]) || !info.isCheckable() || !info.isChecked()
                            || !current.getGlobalVisibleRect(bounds) || bounds.height() != current.getHeight())
                        throw new AssertionError("The current chapter must open fully visible and announce its selection");
                    current.performClick();
                    if (choice[0] != currentChapter || picker[0].isShowing())
                        throw new AssertionError("Contents did not preserve the source chapter index");
                });
            } finally { runOnMainSync(picker[0]::dismiss); }
        } finally { runOnMainSync(activity::finish); }
    }
    private void checkInterruptedSettingsEntrance(MainActivity activity) throws Exception {
        View content = (View) field(activity, "settingsScroll");
        runOnMainSync(() -> {
            ViewGroup stage = (ViewGroup) content.getParent();
            ReaderNavigation.enter(content);
            long time = android.os.SystemClock.uptimeMillis();
            for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_CANCEL}) {
                float x = stage.getWidth() * .45f + (action == MotionEvent.ACTION_DOWN ? 0 : stage.getWidth() * .1f);
                MotionEvent event = MotionEvent.obtain(time, time + action * 10L, action, x, stage.getHeight() * .5f, 0);
                event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
                if (action == MotionEvent.ACTION_DOWN) stage.onInterceptTouchEvent(event);
                else stage.onTouchEvent(event);
                event.recycle();
                if (action == MotionEvent.ACTION_MOVE && content.getTranslationX() <= 0)
                    throw new AssertionError("The settings drag must take over horizontal motion");
            }
        });
        for (int i = 0; i < 50; i++) {
            boolean[] settled = {false};
            runOnMainSync(() -> settled[0] = content.getTranslationX() == 0 && content.getTranslationY() == 0
                    && content.getAlpha() == 1 && content.isAttachedToWindow());
            if (settled[0]) return;
            Thread.sleep(20);
        }
        throw new AssertionError("Cancelling a swipe froze the settings entrance");
    }
    private volatile java.util.concurrent.CountDownLatch catalogArrival;
    private void swipeNavigationCheck(MainActivity library) throws Exception {
        clickTab(library, ReaderNavigation.Tab.HOME);
        swipeDestination(library, 0, .33f);
        awaitDestination(library, ReaderNavigation.Tab.HOME);
        ActivityMonitor monitor = addMonitor(CatalogActivity.class.getName(), null, false);
        CatalogActivity catalog;
        var opened = new java.util.concurrent.CountDownLatch(1);
        catalogArrival = opened;
        try {
            swipeDestination(library, -.50f, 0);
            catalog = (CatalogActivity) waitForMonitorWithTimeout(monitor, 5000);
        } finally {
            catalogArrival = null;
            removeMonitor(monitor);
        }
        if (catalog == null) throw new AssertionError("A left swipe did not open Search from Home");
        try {
            if (!opened.await(5, java.util.concurrent.TimeUnit.SECONDS))
                throw new AssertionError("No directional arrival was drawn in the catalog");
            awaitDestination(catalog, ReaderNavigation.Tab.SEARCH);
            interactiveCatalogSwipeCheck(catalog);
            runOnMainSync(() -> ((EditText) field(catalog, "input")).setText("A draft from Search"));
            swipeDestination(catalog, -.50f, 0);
            awaitDestination(catalog, ReaderNavigation.Tab.DOWNLOADS);
            swipeDestination(catalog, .50f, 0);
            awaitDestination(catalog, ReaderNavigation.Tab.SEARCH);
            CatalogActivity restored = catalog;
            try {
                if (!((EditText) field(restored, "input")).getText().toString().equals("A draft from Search"))
                    throw new AssertionError("A destination swipe lost the search draft");
                View decor = library.getWindow().getDecorView();
                var arrival = new java.util.concurrent.CountDownLatch(1);
                ViewTreeObserver.OnPreDrawListener watch = () -> {
                    if (hasSwipeArrival(library, -1)) arrival.countDown();
                    return true;
                };
                runOnMainSync(() -> decor.getViewTreeObserver().addOnPreDrawListener(watch));
                try {
                    swipeDestination(restored, .50f, 0);
                    if (!arrival.await(5, java.util.concurrent.TimeUnit.SECONDS))
                        throw new AssertionError("No directional arrival was drawn in the library");
                } finally {
                    runOnMainSync(() -> decor.getViewTreeObserver().removeOnPreDrawListener(watch));
                }
                awaitDestination(library, ReaderNavigation.Tab.HOME);
            } finally { runOnMainSync(() -> { if (!restored.isFinishing()) restored.finish(); }); }
        } finally { runOnMainSync(() -> { if (!catalog.isFinishing()) catalog.finish(); }); }
    }
    private boolean hasSwipeArrival(Activity activity, int direction) {
        View root = (View) field(activity, "root");
        if (root == null || !root.isAttachedToWindow()) return false;
        View dock = activity.getWindow().getDecorView().findViewWithTag(ReaderNavigation.TAG);
        if (dock == null) return false;
        View content = activity instanceof CatalogActivity ? root : ((ViewGroup) dock.getParent()).getChildAt(0);
        if (direction * content.getTranslationX() <= 1) return false;
        if (dock.getTranslationX() != 0 || content.getAlpha() != 1)
            throw new AssertionError("A swipe must move opaque content behind a stationary dock");
        return true;
    }
    private void interactiveCatalogSwipeCheck(CatalogActivity catalog) throws Exception {
        if (!usesCatalogScaffold(catalog)) throw new AssertionError("Compact catalog must use the shared scaffold");
        // The selected tab is already accessible while its page is still translating.
        // Measure the full heading only once the incoming page has reached its resting position.
        boolean[] settled = {false};
        for (int i = 0; i < 100 && !settled[0]; i++) {
            runOnMainSync(() -> settled[0] = ((View) field(catalog, "root")).getTranslationX() == 0f);
            if (!settled[0]) Thread.sleep(20);
        }
        if (!settled[0]) throw new AssertionError("Search arrival did not settle");
        getUiAutomation().waitForIdle(300, 5000);
        android.graphics.Rect heading = new android.graphics.Rect();
        runOnMainSync(() -> {
            View view = catalog.getWindow().getDecorView().findViewWithTag("catalog-heading");
            int[] location = new int[2];
            view.getLocationOnScreen(location);
            heading.set(location[0], location[1], location[0] + view.getWidth(), location[1] + view.getHeight());
        });
        int[] original = capturePixels(heading);
        checkCatalogSwipeBeforeRelease(catalog, heading, original, MotionEvent.ACTION_UP, true);
        checkCatalogSwipeBeforeRelease(catalog, heading, original, MotionEvent.ACTION_CANCEL, true);

        runOnMainSync(() -> {
            EditText input = (EditText) field(catalog, "input");
            input.requestFocus();
            input.getWindowInsetsController().show(WindowInsets.Type.ime());
        });
        awaitCatalogIme(catalog, true);
        getUiAutomation().waitForIdle(300, 5000);
        swipeDestination(catalog, -.50f, 0);
        awaitCatalogIme(catalog, true);
        if (currentCatalogTab(catalog, ReaderNavigation.Tab.DOWNLOADS) != null)
            throw new AssertionError("The compact dock must be hidden while the keyboard is open");
        if (!getUiAutomation().performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK))
            throw new AssertionError("Could not dispatch system Back to the keyboard");
        awaitCatalogIme(catalog, false);
        awaitDestination(catalog, ReaderNavigation.Tab.SEARCH);

        shell("settings put global animator_duration_scale 0");
        try {
            awaitAnimatorState(false);
            getUiAutomation().waitForIdle(300, 5000);
            checkCatalogSwipeBeforeRelease(catalog, heading, capturePixels(heading), MotionEvent.ACTION_UP, false);
            swipeDestination(catalog, -.50f, 0);
            awaitDestination(catalog, ReaderNavigation.Tab.DOWNLOADS);
            if (!getUiAutomation().performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK))
                throw new AssertionError("Could not dispatch system Back from Downloads");
            awaitDestination(catalog, ReaderNavigation.Tab.SEARCH);
        } finally {
            shell("settings put global animator_duration_scale 1");
            awaitAnimatorState(true);
        }
    }
    private void checkCatalogSwipeBeforeRelease(CatalogActivity catalog, android.graphics.Rect heading,
            int[] original, int endAction, boolean motionEnabled) throws Exception {
        long down = android.os.SystemClock.uptimeMillis();
        float x = heading.exactCenterX(), y = heading.exactCenterY();
        float distance = (endAction == MotionEvent.ACTION_CANCEL ? 96 : 32)
                * catalog.getResources().getDisplayMetrics().density;
        sendCatalogTouch(down, MotionEvent.ACTION_DOWN, x, y);
        try {
            for (int step = 1; step <= 4; step++) {
                Thread.sleep(40);
                sendCatalogTouch(down, MotionEvent.ACTION_MOVE, x - distance * step / 4, y);
            }
            Thread.sleep(120);
            boolean moved = !java.util.Arrays.equals(original, capturePixels(heading));
            if (moved != motionEnabled)
                throw new AssertionError("The catalog must follow a held swipe only when animations are enabled");
        } finally {
            sendCatalogTouch(down, endAction, x - distance, y);
        }
        awaitDestination(catalog, ReaderNavigation.Tab.SEARCH);
        for (int attempt = 0; attempt < 50; attempt++) {
            if (java.util.Arrays.equals(original, capturePixels(heading))) return;
            Thread.sleep(30);
        }
        throw new AssertionError("Cancelled catalog swipe did not restore its position");
    }
    private void sendCatalogTouch(long down, int action, float x, float y) {
        MotionEvent.PointerProperties finger = new MotionEvent.PointerProperties();
        finger.id = 0;
        finger.toolType = MotionEvent.TOOL_TYPE_FINGER;
        MotionEvent.PointerCoords point = new MotionEvent.PointerCoords();
        point.x = x;
        point.y = y;
        point.pressure = 1;
        point.size = 1;
        MotionEvent event = MotionEvent.obtain(down, android.os.SystemClock.uptimeMillis(), action,
                1, new MotionEvent.PointerProperties[]{finger}, new MotionEvent.PointerCoords[]{point},
                0, 0, 1, 1, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        try { sendPointerSync(event); }
        finally { event.recycle(); }
    }
    private int[] capturePixels(android.graphics.Rect bounds) {
        android.graphics.Bitmap screenshot = getUiAutomation().takeScreenshot();
        if (screenshot == null) throw new AssertionError("Could not capture catalog swipe position");
        try {
            int[] pixels = new int[bounds.width() * bounds.height()];
            screenshot.getPixels(pixels, 0, bounds.width(), bounds.left, bounds.top, bounds.width(), bounds.height());
            return pixels;
        } finally { screenshot.recycle(); }
    }
    private void awaitCatalogIme(CatalogActivity catalog, boolean visible) throws InterruptedException {
        for (int attempt = 0; attempt < 100; attempt++) {
            WindowInsets insets = catalog.getWindow().getDecorView().getRootWindowInsets();
            if (insets != null && insets.isVisible(WindowInsets.Type.ime()) == visible) return;
            Thread.sleep(30);
        }
        throw new AssertionError("Catalog keyboard visibility did not become " + visible);
    }
    private void swipeDestination(Activity activity, float horizontal, float vertical) {
        float[] gesture = new float[4];
        runOnMainSync(() -> {
            View dock = activity.getWindow().getDecorView().findViewWithTag(ReaderNavigation.TAG);
            View stage = usesCatalogScaffold(activity) ? dock : (View) dock.getParent();
            int[] position = new int[2]; stage.getLocationOnScreen(position);
            // Destination swipes on Search start above the recommendation carousel.
            float centerY = activity instanceof CatalogActivity ? .25f : .65f;
            gesture[0] = position[0] + stage.getWidth() * (.5f - horizontal / 2);
            gesture[1] = position[1] + stage.getHeight() * (centerY - vertical / 2);
            gesture[2] = stage.getWidth() * horizontal;
            gesture[3] = stage.getHeight() * vertical;
        });
        sendSwipe(gesture);
    }
    private void sendSwipe(float[] gesture) {
        long down = android.os.SystemClock.uptimeMillis();
        for (int step = 0; step <= 6; step++) {
            float fraction = step / 6f;
            int action = step == 0 ? MotionEvent.ACTION_DOWN : step == 6 ? MotionEvent.ACTION_UP : MotionEvent.ACTION_MOVE;
            sendCatalogTouch(down, action,
                    gesture[0] + fraction * gesture[2], gesture[1] + fraction * gesture[3]);
            android.os.SystemClock.sleep(12);
        }
    }
    private void awaitDestination(Activity activity, ReaderNavigation.Tab tab) throws Exception {
        for (int i = 0; i < 100; i++) {
            if (usesCatalogScaffold(activity) && activity.hasWindowFocus()) {
                AccessibilityNodeInfo item = currentCatalogTab(activity, tab);
                if (item != null && item.isSelected()) { waitForIdleSync(); return; }
            }
            boolean[] selected = {false};
            runOnMainSync(() -> {
                View item = activity.getWindow().getDecorView().findViewWithTag(tab);
                selected[0] = item != null && item.isSelected() && item.isLaidOut() && item.hasWindowFocus();
            });
            if (selected[0]) { waitForIdleSync(); return; }
            Thread.sleep(20);
        }
        if (activity instanceof CatalogActivity) {
            capture("catalog-navigation-failure");
            AccessibilityNodeInfo node = currentCatalogTab(activity, tab);
            throw new AssertionError("Swipe did not settle on " + tab + ": downloads=" + field(activity, "downloads")
                    + ", active node=" + node + ", window focused=" + activity.hasWindowFocus());
        }
        throw new AssertionError("Swipe did not settle on " + tab);
    }
    private void pagesCheck() throws Exception {
        IllustrationCheck.run();
        Context context = getTargetContext();
        var prefs = context.getSharedPreferences("reader", 0);
        String oldOptions = prefs.getString("options", "{}");
        Books store = new Books(context);
        Books.Book book = null;
        MainActivity screen = null;
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(buffer)) {
                entry(zip, "META-INF/container.xml", "<container><rootfiles><rootfile full-path='OPS/book.opf'/></rootfiles></container>");
                entry(zip, "OPS/book.opf", "<package><metadata><title>Illustrated Orbit</title></metadata><manifest><item id='a' href='chapter.xhtml'/></manifest><spine><itemref idref='a'/></spine></package>");
                entry(zip, "OPS/chapter.xhtml", "<html><body><h1><img src='art.png' alt='The observatory'/></h1><p>" +
                        "Maya opened the observatory. Stars filled the window. ".repeat(240) + "</p><p><img src='art.png' alt='The stars'/></p><p>The last page.</p></body></html>");
                android.graphics.Bitmap art = android.graphics.Bitmap.createBitmap(600, 240, android.graphics.Bitmap.Config.ARGB_8888);
                // Black ink on a transparent PNG, as in printed chapter ornaments.
                android.graphics.Canvas canvas = new android.graphics.Canvas(art);
                android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                paint.setStyle(android.graphics.Paint.Style.STROKE);
                paint.setStrokeWidth(5);
                canvas.drawCircle(300, 120, 82, paint);
                canvas.rotate(-18, 300, 120);
                canvas.drawOval(122, 88, 478, 152, paint);
                paint.setStyle(android.graphics.Paint.Style.FILL);
                canvas.drawCircle(140, 134, 12, paint);
                canvas.drawCircle(426, 59, 5, paint);
                canvas.drawCircle(206, 22, 4, paint);
                zip.putNextEntry(new ZipEntry("OPS/art.png")); art.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, zip); zip.closeEntry(); art.recycle();
            }
            book = checkImport(store, "illustrated-orbit.epub", buffer.toByteArray(), "Maya opened");
            if (!book.chapters().get(0).title().equals("The observatory") || book.illustrations().size() != 2)
                throw new AssertionError("Image heading / inline images lost");
            for (Books.Illustration image : book.illustrations()) if (book.text().charAt(image.offset()) != '\uFFFC') throw new AssertionError("Image offset changed");
            File stored = new File(context.getFilesDir(), "books/" + book.id() + ".json");
            JSONObject legacy = new JSONObject(new String(java.nio.file.Files.readAllBytes(stored.toPath()), StandardCharsets.UTF_8));
            legacy.remove("images"); legacy.remove("illustrations");
            legacy.getJSONArray("chapters").getJSONObject(0).put("title", "\uFFFC");
            java.nio.file.Files.write(stored.toPath(), legacy.toString().getBytes(StandardCharsets.UTF_8));
            prefs.edit().putInt("anchor." + book.id(), 73).putString("bookmarks." + book.id(), "[{\"offset\":73,\"note\":\"Saved\"}]").commit();
            Books.Book repaired = checkImport(store, "illustrated-repair.epub", buffer.toByteArray(), "Maya opened");
            if (!repaired.id().equals(book.id()) || !repaired.text().equals(book.text()) || repaired.illustrations().size() != 2
                    || prefs.getInt("anchor." + book.id(), 0) != 73 || !prefs.getString("bookmarks." + book.id(), "").contains("Saved"))
                throw new AssertionError("Repair changed identity/progress or lost images");
            book = repaired;
            prefs.edit().putString("options", "{\"pages\":true,\"size\":21,\"volumePages\":true}").putInt("anchor." + book.id(), 0).commit();
            screen = startStableMain(context);
            awaitField(screen, "librarySearch");
            MainActivity opened = screen; Books.Book fixture = book;
            runOnMainSync(() -> invoke(opened, "open", new Class[]{Books.Book.class, boolean.class}, fixture, false));
            ReaderPages pages = awaitPages(screen);
            if (pages.columns() != 1) throw new AssertionError("Phone should show one page");
            android.text.Spanned first = (android.text.Spanned) pages.visiblePages().get(0).layout().getText();
            ReaderText.Picture[] pictures = first.getSpans(0, pages.visiblePages().get(0).end(), ReaderText.Picture.class);
            if (pictures.length == 0 || pictures[0].bitmap == null) throw new AssertionError("Visible illustration not decoded");
            int gap = pages.visiblePages().get(0).layout().getLineBottom(0) - pictures[0].height;
            if (gap < 0 || gap > 10 * context.getResources().getDisplayMetrics().density)
                throw new AssertionError("Image cropped or text spacing applied to the picture: " + gap);
            capture("pages-illustration-dark");
            if (motionOnly) checkThemeTransition(opened, pages.start());
            checkRotationLock(opened, fixture, prefs);
            pages = awaitPages(screen);
            checkReadingGestures(opened);
            checkPageCommands(opened);
            int original = pages.start();
            ReaderPages rapid = pages;
            runOnMainSync(() -> rapid.turn(1));
            android.animation.ValueAnimator forward = awaitPageAnimation(rapid);
            runOnMainSync(() -> {
                forward.pause();
                forward.setCurrentFraction(.5f);
                rapid.turn(-1);
                if (rapid.start() == original) throw new AssertionError("A queued turn interrupted the visible slide");
                forward.end();
            });
            if (awaitPages(opened).start() != original) throw new AssertionError("Rapid reverse turn was dropped");

            for (int theme : new int[]{2, 0}) {
                runOnMainSync(() -> {
                    ((ReaderOptions) field(opened, "options")).put("theme", theme); invoke(opened, "changedOptions");
                }); awaitPages(screen);
                runOnMainSync(() -> {
                    ViewGroup dock = (ViewGroup) field(opened, "footer");
                    if (dock.getChildCount() != 1) throw new AssertionError("Reading footer must stay on one row");
                    ViewGroup actions = (ViewGroup) dock.getChildAt(0);
                    assertIconActions(actions, 4);
                    if (find(actions, opened.getString(R.string.rsvp_action)) == null)
                        throw new AssertionError("Reading footer lost its labeled RSVP action");
                    assertTouchTargets(actions);
                    for (int i = 0; i < actions.getChildCount(); i++) actions.getChildAt(i).setHovered(true);
                });
                capture("pages-hover-" + theme);
                checkPageAnimation(opened, "phone-" + theme);
            }
            // Every forward turn starts exactly after the last displayed line; back returns exactly.
            for (int i = 0; i < 12; i++) {
                pages = awaitPages(screen); int start = pages.start(), stop = pages.end();
                if (stop >= book.text().length()) break;
                ReaderPages view = pages;
                runOnMainSync(() -> view.turn(1)); pages = awaitPages(screen);
                if (pages.start() != stop || pages.end() <= stop) throw new AssertionError("Skipped/repeated page seam");
                runOnMainSync(() -> view.turn(-1)); pages = awaitPages(screen);
                if (pages.start() != start) throw new AssertionError("Back page changed anchor");
                runOnMainSync(() -> view.turn(1)); awaitPages(screen);
            }
            int saved = (int) field(screen, "anchor");
            screen = resize(screen, "800x900"); pages = awaitPages(screen);
            if (pages.columns() != 2 || pages.start() != saved || pages.visiblePages().size() != 2
                    || pages.visiblePages().get(0).end() != pages.visiblePages().get(1).start()) throw new AssertionError("Broken unfolded spread");
            awaitSpreadOnDisplay(screen);
            capture("pages-spread-dark");
            checkReadingGestures(screen);
            checkPageAnimation(screen, "spread-dark");
            ReaderPages unfolded = pages;
            runOnMainSync(() -> unfolded.turn(-1)); pages = awaitPages(screen);
            if (pages.end() != saved) throw new AssertionError("Backward reflow must end at former anchor");
            runOnMainSync(() -> unfolded.turn(1)); pages = awaitPages(screen);
            if (pages.start() != saved) throw new AssertionError("Forward after reflow lost former anchor");
            runOnMainSync(() -> unfolded.turn(-1));
            android.animation.ValueAnimator interrupted = awaitPageAnimation(unfolded);
            runOnMainSync(interrupted::pause);
            saved = unfolded.start();
            screen = resize(screen, "740x900"); pages = awaitPages(screen);
            if (pages.start() != saved || pages.columns() != 2) throw new AssertionError("Small resize lost spread position");
            screen = resize(screen, "430x932"); pages = awaitPages(screen);
            if (pages.start() != saved || pages.columns() != 1) throw new AssertionError("Fold lost position");
            MainActivity normal = screen;
            runOnMainSync(() -> { invoke(normal, "setFullscreen", new Class[]{boolean.class}, true); }); awaitPages(screen);
            runOnMainSync(() -> { invoke(normal, "setFullscreen", new Class[]{boolean.class}, false); }); awaitPages(screen);
            if ((int) field(screen, "anchor") != saved) throw new AssertionError("Fullscreen lost page position");
            runOnMainSync(() -> invoke(normal, "settingsOverview"));
            click(normal, "Reading mode");
            previewGesture(normal, .9f, .9f);
            if ((int) field(normal, "anchor") != saved) throw new AssertionError("Preview moved the book");
            click(normal, "Scroll");
            if (find(normal.getWindow().getDecorView(), "Tap page edges to turn") != null)
                throw new AssertionError("Scroll settings show the Pages-only edge-tap control");
            runOnMainSync(normal::onBackPressed);
            runOnMainSync(normal::onBackPressed); waitForIdleSync();
            awaitField(normal, "body"); Thread.sleep(200); waitForIdleSync();
            if (field(normal, "pageReader") != null || (int) field(normal, "anchor") != saved)
                throw new AssertionError("Switch to scroll lost position");
            runOnMainSync(() -> {
                View footer = (View) field(normal, "footer");
                if (find(footer, normal.getString(R.string.next_page)) != null || find(footer, normal.getString(R.string.previous_page)) != null)
                    throw new AssertionError("Scroll must not show page arrows");
                ScrollView scroll = (ScrollView) field(normal, "textScroll");
                scroll.scrollBy(0, 200);
            }); waitForIdleSync();
            checkControlsMotion(normal);
            capture("scroll-no-arrows-dark");
            int scrolled = (int) field(normal, "anchor");
            if (scrolled <= saved) throw new AssertionError("Continuous scrolling no longer works");
            runOnMainSync(() -> invoke(normal, "settingsOverview"));
            click(normal, "Reading mode");
            click(normal, "Pages");
            runOnMainSync(normal::onBackPressed);
            runOnMainSync(normal::onBackPressed); pages = awaitPages(normal);
            if (pages.start() != scrolled) throw new AssertionError("Switch to pages lost position");
            runOnMainSync(() -> invoke(normal, "settingsOverview"));
            click(normal, "Reading mode");
            click(normal, "Tap page edges to turn");
            runOnMainSync(normal::onBackPressed);
            runOnMainSync(normal::onBackPressed);
            awaitPages(normal);
            tapReading(normal, .9f);
            if (awaitPages(normal).start() != scrolled) throw new AssertionError("Disabled edge tap turned a page");
            runOnMainSync(normal::finish); screen = null;
            // Large text, paper theme, short landscape and reduced motion.
            for (String size : new String[]{"430x932", "740x360"}) {
                shell("wm size " + size); shell("settings put system font_scale 2.0"); shell("settings put global animator_duration_scale 0");
                awaitAnimatorState(false);
                prefs.edit().putString("options", "{\"pages\":true,\"theme\":2,\"size\":21}").putInt("anchor." + book.id(), 0).commit();
                screen = startStableMain(context, true);
                awaitField(screen, "librarySearch"); MainActivity large = screen;
                runOnMainSync(() -> invoke(large, "open", new Class[]{Books.Book.class, boolean.class}, fixture, false));
                pages = awaitPages(screen);
                if (pages.columns() != 1 || pages.end() <= pages.start()) throw new AssertionError("Large-text pagination failed");
                assertTouchTargets(screen.getWindow().getDecorView());
                if (size.equals("740x360")) {
                    View header = (View) field(large, "header"), footer = (View) field(large, "footer");
                    int target = Math.round(48 * large.getResources().getDisplayMetrics().density);
                    if (header.getHeight() != target || footer.getHeight() != target)
                        throw new AssertionError("Short-window reader panels must each fit one 48 dp row");
                    TextView progress = (TextView) field(large, "counter");
                    if (progress.getLineCount() != 1 || !progress.getContentDescription().toString().contains("chapter"))
                        throw new AssertionError("Compact progress lost its full accessible description");
                }
                int beforeFullscreen = pages.getHeight(), anchorBeforeFullscreen = pages.start();
                runOnMainSync(() -> {
                    boolean[] startupReady = {false};
                    new StartupBanner(large).reveal(() -> startupReady[0] = true);
                    if (!startupReady[0]) throw new AssertionError("Startup waits for animation with reduced motion");
                    invoke(large, "setFullscreen", new Class[]{boolean.class}, true);
                    if (field(large, "controlsAnimation") != null)
                        throw new AssertionError("Controls ignore reduced motion");
                });
                waitForIdleSync();
                pages = awaitPages(large);
                if (pages.getHeight() <= beforeFullscreen || pages.start() != anchorBeforeFullscreen)
                    throw new AssertionError("Reduced-motion fullscreen must expand the page at the same anchor");
                runOnMainSync(() -> {
                    invoke(large, "setFullscreen", new Class[]{boolean.class}, false);
                    if (field(large, "controlsAnimation") != null || (int) field(large, "anchor") != anchorBeforeFullscreen)
                        throw new AssertionError("Reduced-motion controls changed position");
                });
                waitForIdleSync();
                pages = awaitPages(large);
                capture("pages-large-light-" + size);
                int nextPage = pages.end();
                float distance = 56 * large.getResources().getDisplayMetrics().density / pages.getWidth();
                // Cross touch slop on the first move, then continue slowly to avoid a long press.
                swipeReading(large, .6f, .5f, .6f - distance, .5f, 1500, 12, .3f);
                pages = awaitPages(large);
                if (field(pages, "pageTurn") != null || pages.start() != nextPage)
                    throw new AssertionError("A slow swipe must switch pages immediately in reduced motion at " + size
                            + ": expected " + nextPage + ", found " + pages.start()
                            + ", selection=" + (field(large, "readingSelection") != null));
                runOnMainSync(() -> invoke(large, "settingsOverview"));
                click(large, "Margins & paragraphs");
                ScrollView controls = (ScrollView) field(large, "settingsScroll");
                SeekBar slider = findSeekBar(controls);
                runOnMainSync(() -> slider.requestRectangleOnScreen(new android.graphics.Rect(0, 0, slider.getWidth(), slider.getHeight()), true));
                waitForIdleSync();
                int offset = controls.getScrollY();
                click(large, "Increase Margins");
                runOnMainSync(() -> {
                    TextView sample = large.getWindow().getDecorView().findViewWithTag("paragraph-preview");
                    android.graphics.Rect visible = new android.graphics.Rect();
                    int second = sample.getLayout().getLineForOffset(sample.getText().toString().indexOf("\n\n") + 2);
                    if (!sample.getGlobalVisibleRect(visible)
                            || sample.getPaddingTop() + sample.getLayout().getLineBottom(second) > visible.height()
                            || !slider.getGlobalVisibleRect(visible)
                            || visible.height() < slider.getHeight() || field(large, "settingsScroll") != controls
                            || controls.getScrollY() != offset)
                        throw new AssertionError("Slider and live sample must stay visible together at " + size);
                });
                capture("paragraphs-large-" + size);
                runOnMainSync(large::finish); screen = null;
            }
        } finally {
            if (screen != null) { MainActivity end = screen; runOnMainSync(end::finish); }
            if (book != null) new File(context.getFilesDir(), "books/" + book.id() + ".json").delete();
            prefs.edit().putString("options", oldOptions).commit();
            shell("wm size 430x932"); shell("settings put system font_scale 1.0"); shell("settings put global animator_duration_scale 1");
        }
    }

    private void checkPageCommands(MainActivity activity) throws Exception {
        ReaderPages pages = awaitPages(activity);
        int start = pages.start();
        int[] anchors = new int[3];
        for (int i = 0; i < anchors.length; i++) {
            int next = pages.end();
            // Inject through Android so leaving touch mode cannot silently consume a key.
            setInTouchMode(true);
            sendKeyDownUpSync(KeyEvent.KEYCODE_PAGE_DOWN);
            anchors[i] = awaitPages(activity).start();
            if (anchors[i] != next) throw new AssertionError("Keyboard page seam changed");
        }
        for (int key : new int[]{KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_VOLUME_UP}) {
            runOnMainSync(() -> {
                for (int i = 0; i < anchors.length; i++) {
                    activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, key));
                    activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, key));
                }
            });
            int expected = key == KeyEvent.KEYCODE_PAGE_DOWN ? anchors[2] : start;
            if (awaitPages(activity).start() != expected) throw new AssertionError("A burst of three keys lost a page turn");
        }
        setInTouchMode(true);
    }
    private void checkParagraphPreview(MainActivity activity) throws Exception {
        click(activity, "Margins & paragraphs");
        ScrollView controls = (ScrollView) field(activity, "settingsScroll");
        TextView sample = activity.getWindow().getDecorView().findViewWithTag("paragraph-preview");
        if (sample == null || !sample.getText().toString().contains("\n\n")) throw new AssertionError("Missing paragraph sample");
        capture("paragraphs-sepia");
        int top = controls.getTop(), y = controls.getScrollY(), left = sample.getPaddingLeft();
        SeekBar margins = findSeekBar(controls);
        long time = android.os.SystemClock.uptimeMillis();
        runOnMainSync(() -> {
            float track = margins.getWidth() - margins.getPaddingLeft() - margins.getPaddingRight();
            moveSizeSlider(margins, time, MotionEvent.ACTION_DOWN, margins.getPaddingLeft() + track * .2f);
            moveSizeSlider(margins, time, MotionEvent.ACTION_MOVE, margins.getPaddingLeft() + track * .75f);
            if (sample.getPaddingLeft() <= left || sample.getPaddingRight() != sample.getPaddingLeft())
                throw new AssertionError("Margins must preview before release");
            moveSizeSlider(margins, time, MotionEvent.ACTION_UP, margins.getPaddingLeft() + track * .75f);
        });
        click(activity, "Increase Paragraph indent");
        click(activity, "Increase Paragraph spacing");
        click(activity, "Centered");
        waitForIdleSync();
        runOnMainSync(() -> {
            ReaderOptions actual = (ReaderOptions) field(activity, "options");
            if (field(activity, "settingsScroll") != controls || controls.getTop() != top || controls.getScrollY() != y
                    || !sample.isAttachedToWindow() || !sample.isShown())
                throw new AssertionError("Paragraph controls jumped or were rebuilt");
            if (actual.number("margin", -1) != margins.getProgress() || actual.number("indent", -1) != 21
                    || actual.number("paragraphGap", -1) != 9 || actual.number("alignment", -1) != 2
                    || (sample.getGravity() & Gravity.HORIZONTAL_GRAVITY_MASK) != Gravity.CENTER_HORIZONTAL)
                throw new AssertionError("Paragraph settings and preview disagree");
        });
        capture("paragraphs-centered");
        click(activity, "Start");
        runOnMainSync(activity::onBackPressed);
        waitForIdleSync();
    }

    private void checkThemeTransition(MainActivity activity, int anchor) throws Exception {
        View decor = activity.getWindow().getDecorView();
        ThemeTransition[] wipe = {null};
        runOnMainSync(() -> decor.findViewWithTag("reader-menu").performClick());
        View menuChoice = awaitFocusedControl("dialog-item-2");
        runOnMainSync(() -> wipe[0] = assertThemeSource(activity, menuChoice, 3));
        if (awaitPages(activity).start() != anchor) throw new AssertionError("Theme menu moved the page anchor");
        awaitThemeWipe(activity, wipe[0]);
        capture("pages-illustration-sepia");

        runOnMainSync(() -> decor.findViewWithTag("reader-menu").performClick());
        View settings = awaitFocusedControl("dialog-item-3");
        runOnMainSync(() -> {
            settings.performClick();
            if (((View) field(activity, "settingsScroll")).getTranslationY() <= 0)
                throw new AssertionError("Opening settings from the book skipped the content entrance");
        });
        waitForIdleSync();
        checkParagraphPreview(activity);
        click(activity, "Theme & screen");
        View light = decor.findViewWithTag("choice-THEME-2");
        runOnMainSync(() -> wipe[0] = assertThemeSource(activity, light, 2));
        awaitThemeWipe(activity, wipe[0]);
        shell("settings put global animator_duration_scale 0");
        try {
            awaitAnimatorState(false);
            View dark = decor.findViewWithTag("choice-THEME-0");
            runOnMainSync(() -> {
                dark.performClick();
                if (field(activity, "themeTransition") != null
                        || ((ReaderOptions) field(activity, "options")).number("theme", -1) != 0)
                    throw new AssertionError("Reduced motion must apply the theme directly");
            });
        } finally {
            shell("settings put global animator_duration_scale 1");
        }
        awaitAnimatorState(true);
        runOnMainSync(activity::onBackPressed);
        runOnMainSync(activity::onBackPressed);
        if (awaitPages(activity).start() != anchor) throw new AssertionError("Theme settings moved the page anchor");

        runOnMainSync(() -> {
            ((ReaderOptions) field(activity, "options")).put("pages", false);
            invoke(activity, "reader");
        });
        View footerTheme = awaitFocusedControl("theme-control");
        if (!"Switch to sepia".contentEquals(footerTheme.getContentDescription()))
            throw new AssertionError("Theme shortcut must announce sepia");
        runOnMainSync(() -> wipe[0] = assertThemeSource(activity, footerTheme, 3));
        awaitThemeWipe(activity, wipe[0]);
        if ((int) field(activity, "anchor") != anchor) throw new AssertionError("Theme button moved the scroll anchor");
        View backToDark = awaitFocusedControl("theme-control");
        if (!"Switch to dark theme".contentEquals(backToDark.getContentDescription()))
            throw new AssertionError("Theme shortcut must announce dark");
        runOnMainSync(() -> wipe[0] = assertThemeSource(activity, backToDark, 0));
        awaitThemeWipe(activity, wipe[0]);
        if ((int) field(activity, "anchor") != anchor) throw new AssertionError("Restoring dark moved the scroll anchor");
        capture("scroll-illustration-dark");
        runOnMainSync(() -> {
            ReaderOptions options = (ReaderOptions) field(activity, "options");
            options.put("pages", true);
            invoke(activity, "changedOptions");
        });
        awaitPages(activity);
    }

    private void awaitThemeWipe(MainActivity activity, ThemeTransition wipe) throws Exception {
        awaitField(wipe, "motion");
        for (int attempt = 0; attempt < 30 && field(activity, "themeTransition") != null; attempt++) Thread.sleep(50);
        if (field(activity, "themeTransition") != null) throw new AssertionError("Theme wipe overlay did not clear");
    }

    private void awaitAnimatorState(boolean enabled) throws InterruptedException {
        boolean[] matched = {false};
        for (int attempt = 0; attempt < 60; attempt++) {
            runOnMainSync(() -> matched[0] = android.animation.ValueAnimator.areAnimatorsEnabled() == enabled);
            if (matched[0]) return;
            Thread.sleep(50);
        }
        throw new AssertionError("Android animator setting did not change to " + enabled);
    }

    View awaitFocusedControl(String tag) throws InterruptedException {
        View[] result = {null};
        for (int attempt = 0; attempt < 60; attempt++) {
            runOnMainSync(() -> result[0] = android.view.inspector.WindowInspector.getGlobalWindowViews().stream()
                    .map(window -> window.<View>findViewWithTag(tag))
                    .filter(view -> view != null && view.isShown() && view.isLaidOut() && view.hasWindowFocus())
                    .findFirst().orElse(null));
            if (result[0] != null) return result[0];
            Thread.sleep(50);
        }
        throw new AssertionError("Control did not gain window focus: " + tag);
    }

    private ThemeTransition assertThemeSource(MainActivity activity, View control, int theme) {
        if (control == null) throw new AssertionError("Missing theme control");
        View decor = activity.getWindow().getDecorView();
        int[] location = new int[2], window = new int[2];
        control.getLocationOnScreen(location);
        decor.getLocationOnScreen(window);
        control.performClick();
        ThemeTransition transition = (ThemeTransition) field(activity, "themeTransition");
        if (transition == null || ((ReaderOptions) field(activity, "options")).number("theme", -1) != theme)
            throw new AssertionError("Theme action did not start a transition to the chosen palette");
        android.graphics.PointF origin = (android.graphics.PointF) field(transition, "origin");
        if (origin.x != location[0] - window[0] + control.getWidth() / 2f
                || origin.y != location[1] - window[1] + control.getHeight() / 2f)
            throw new AssertionError("Theme wipe did not start at the chosen control");
        return transition;
    }

    private void assertIconActions(ViewGroup actions, int expected) {
        int buttons = 0;
        for (int i = 0; i < actions.getChildCount(); i++) if (actions.getChildAt(i) instanceof Button button) {
            buttons++;
            assertIconButton(button);
        }
        if (buttons != expected) throw new AssertionError("Expected " + expected + " icon actions, found " + buttons);
    }
    private void assertShelvesButton(MainActivity screen, String title) {
        runOnMainSync(() -> {
            Button button = screen.getWindow().getDecorView().findViewWithTag("library-shelf");
            if (button == null || !title.contentEquals(button.getText()) || !button.isFocusable()
                    || !button.isClickable() || button.getLineCount() != 1)
                throw new AssertionError("Shelves must have a readable single-line label and support keyboard focus");
            int target = Math.round(48 * screen.getResources().getDisplayMetrics().density);
            if (button.getWidth() < target || button.getHeight() < target)
                throw new AssertionError("Shelves target is smaller than 48 dp");
            ReaderOptions options = (ReaderOptions) field(screen, "options");
            var icons = button.getCompoundDrawablesRelative();
            if (icons[0] != null || !(icons[2] instanceof ReaderIcon) || button.getCurrentTextColor() != options.accent())
                throw new AssertionError("Shelves must show an accent label and a trailing icon");
        });
    }

    private void assertIconButton(Button button) {
        int target = Math.round(48 * button.getResources().getDisplayMetrics().density);
        if (button.getText().length() != 0 || TextUtils.isEmpty(button.getContentDescription())
                || button.getWidth() < target || button.getHeight() < target
                || !(button.getBackground() instanceof android.graphics.drawable.LayerDrawable indicator))
            throw new AssertionError("Expected an icon-only control with an accessible name and 48 dp target");
        android.graphics.Rect icon = indicator.getDrawable(1).getBounds(), bounds = indicator.getBounds();
        if (Math.abs(icon.centerX() - bounds.centerX()) > 1 || Math.abs(icon.centerY() - bounds.centerY()) > 1)
            throw new AssertionError("Action icon is outside the center of its target");
    }
    private void awaitSpreadOnDisplay(MainActivity activity) {
        int background = ((ReaderOptions) field(activity, "options")).background();
        // A resized view can be ready while Android still displays the previous phone frame.
        for (int attempt = 0; attempt < 40; attempt++) {
            android.graphics.Bitmap frame = getUiAutomation().takeScreenshot();
            if (frame != null) {
                boolean visible = frame.getWidth() == 800 && frame.getHeight() == 900
                        && frame.getPixel(frame.getWidth() - 8, frame.getHeight() / 2) == background;
                frame.recycle();
                if (visible) return;
            }
            android.os.SystemClock.sleep(100);
        }
        throw new AssertionError("Resized spread did not reach the display");
    }
    private void checkRotationLock(MainActivity activity, Books.Book book, SharedPreferences prefs) throws Exception {
        if (activity.getRequestedOrientation() != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
            throw new AssertionError("Unlocked reading must follow Android's orientation setting");
        runOnMainSync(() -> invoke(activity, "settingsOverview"));
        click(activity, "Theme & screen");
        click(activity, "Lock screen rotation");
        if (activity.getRequestedOrientation() != ActivityInfo.SCREEN_ORIENTATION_LOCKED
                || !ReaderOptions.load(prefs, null).flag("lockRotation", false))
            throw new AssertionError("Rotation lock was not applied and saved");
        runOnMainSync(() -> invoke(activity, "library"));
        if (activity.getRequestedOrientation() != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
            throw new AssertionError("Rotation lock stayed active after leaving the book");
        runOnMainSync(() -> invoke(activity, "open", new Class[]{Books.Book.class, boolean.class}, book, false));
        awaitPages(activity);
        if (activity.getRequestedOrientation() != ActivityInfo.SCREEN_ORIENTATION_LOCKED)
            throw new AssertionError("Reopening the book lost the rotation lock");
        runOnMainSync(() -> invoke(activity, "settingsOverview"));
        click(activity, "Theme & screen");
        click(activity, "Lock screen rotation");
        if (activity.getRequestedOrientation() != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                || ReaderOptions.load(prefs, null).flag("lockRotation", true))
            throw new AssertionError("Disabling rotation lock did not restore Android's orientation setting");
        runOnMainSync(activity::onBackPressed);
        runOnMainSync(activity::onBackPressed);
    }
    private void checkReadingGestures(MainActivity activity) throws Exception {
        checkControlsMotion(activity);
        for (boolean fullscreen : new boolean[]{false, true}) {
            awaitControlsMotion(activity);
            ReaderPages pages = awaitPages(activity);
            int start = pages.start(), end = pages.end();
            swipeReading(activity, .85f, .5f, .15f, .5f, 250);
            ReaderPages turned = awaitPages(activity);
            boolean fullAfterSwipe = (boolean) field(activity, "fullscreen");
            if (turned.start() != end || fullAfterSwipe != fullscreen)
                throw new AssertionError("Left swipe must turn forward without toggling panels, columns=" + turned.columns()
                        + ", start=" + turned.start() + " expected " + end + ", fullscreen=" + fullAfterSwipe + " expected " + fullscreen);
            // The up event can carry the drag when intermediate moves are coalesced.
            swipeReading(activity, .15f, .5f, .85f, .5f, 250, 1);
            if (awaitPages(activity).start() != start || (boolean) field(activity, "fullscreen") != fullscreen)
                throw new AssertionError("Right swipe must return without toggling panels");
            swipeReading(activity, .62f, .28f, .38f, .72f, 250);
            if (awaitPages(activity).start() != start || (boolean) field(activity, "fullscreen") != fullscreen)
                throw new AssertionError("A mostly vertical drag must keep the page and controls in place");
            tapReading(activity, .9f); pages = awaitPages(activity);
            if (pages.start() != end || (boolean) field(activity, "fullscreen") != fullscreen)
                throw new AssertionError("Right edge must turn forward without toggling panels");
            tapReading(activity, .1f); pages = awaitPages(activity);
            if (pages.start() != start || (boolean) field(activity, "fullscreen") != fullscreen)
                throw new AssertionError("Left edge must return without toggling panels");
            tapReading(activity, .5f); pages = awaitPages(activity);
            if (pages.start() != start || (boolean) field(activity, "fullscreen") == fullscreen)
                throw new AssertionError("Center must toggle panels without turning a page");
        }
    }
    private void swipeReading(MainActivity activity, float fromX, float fromY, float toX, float toY, int duration) {
        swipeReading(activity, fromX, fromY, toX, toY, duration, 12);
    }
    private void swipeReading(MainActivity activity, float fromX, float fromY, float toX, float toY, int duration, int steps) {
        swipeReading(activity, fromX, fromY, toX, toY, duration, steps, 0);
    }
    private void swipeReading(MainActivity activity, float fromX, float fromY, float toX, float toY,
                              int duration, int steps, float initialDragFraction) {
        int[] bounds = readingViewport(activity);
        long down = android.os.SystemClock.uptimeMillis();
        for (int step = 0; step <= steps; step++) {
            long time = down + duration * step / steps;
            android.os.SystemClock.sleep(Math.max(0, time - android.os.SystemClock.uptimeMillis()));
            float fraction = step == 0 ? 0 : initialDragFraction + (1 - initialDragFraction) * step / steps;
            float x = bounds[0] + bounds[2] * (fromX + (toX - fromX) * fraction);
            float y = bounds[1] + bounds[3] * (fromY + (toY - fromY) * fraction);
            int action = step == 0 ? MotionEvent.ACTION_DOWN : step == steps ? MotionEvent.ACTION_UP : MotionEvent.ACTION_MOVE;
            MotionEvent event = MotionEvent.obtain(down, android.os.SystemClock.uptimeMillis(), action, x, y, 0);
            sendPointerSync(event);
            event.recycle();
        }
    }
    private void checkControlsMotion(MainActivity activity) throws Exception {
        int anchor = (int) field(activity, "anchor");
        boolean scrolling = field(activity, "textScroll") != null;
        int[] viewport = readingViewport(activity);
        runOnMainSync(() -> {
            View header = (View) field(activity, "header"), footer = (View) field(activity, "footer");
            int[] top = new int[2], bottom = new int[2];
            header.getLocationOnScreen(top);
            footer.getLocationOnScreen(bottom);
            if (viewport[1] < top[1] + header.getHeight() || viewport[1] + viewport[3] > bottom[1])
                throw new AssertionError("The controls cover text inside the reading viewport");
            invoke(activity, "setFullscreen", new Class[]{boolean.class}, true);
            if (field(activity, "controlsAnimation") == null)
                throw new AssertionError("Center toggle should animate controls");
            android.animation.ValueAnimator animation = (android.animation.ValueAnimator) field(activity, "controlsAnimation");
            animation.pause(); animation.setCurrentFraction(.5f);
            float alpha = ((View) field(activity, "header")).getAlpha();
            if (alpha <= 0f || alpha >= 1f) throw new AssertionError("Controls have no intermediate fade frame");
            if (!scrolling) {
                ReaderPages pages = (ReaderPages) field(activity, "pageReader");
                if (header.getTranslationY() >= 0 || footer.getTranslationY() <= 0 || field(pages, "panelFrame") == null
                        || Math.abs(header.getTranslationY() + header.getHeight() * (1f - alpha)) > 1)
                    throw new AssertionError("Panels and page ink must move together without waiting for a final relayout");
            }
        });
        waitForIdleSync();
        if (scrolling) {
            int[] intermediate = readingViewport(activity);
            if (intermediate[1] >= viewport[1] || intermediate[3] <= viewport[3] || intermediate[4] != viewport[4])
                throw new AssertionError("Scroll viewport must expand during the fade without shifting the scroll offset");
            runOnMainSync(() -> {
                ScrollView scroll = (ScrollView) field(activity, "textScroll");
                if (scroll.getHeight() != viewport[3] || scroll.getClipBounds() == null)
                    throw new AssertionError("Scroll motion must reveal lines without resizing the layout every frame");
            });
            capture("scroll-intermediate");
        } else if (!java.util.Arrays.equals(viewport, readingViewport(activity)))
            throw new AssertionError("Page viewport moved during the control fade");
        if (!scrolling) {
            String columns = Integer.toString(((ReaderPages) field(activity, "pageReader")).columns());
            capture("panels-transition-" + columns);
            runOnMainSync(() -> ((android.animation.ValueAnimator) field(activity, "controlsAnimation")).setCurrentFraction(.12f));
            capture("panels-early-" + columns);
        }
        runOnMainSync(() -> ((android.animation.ValueAnimator) field(activity, "controlsAnimation")).resume());
        awaitControlsMotion(activity);
        if (!scrolling) awaitPages(activity);
        if (!scrolling) capture("panels-hidden-" + ((ReaderPages) field(activity, "pageReader")).columns());
        int[] hiddenViewport = readingViewport(activity);
        runOnMainSync(() -> {
            if (((View) field(activity, "header")).getVisibility() != View.GONE
                    || ((View) field(activity, "footer")).getVisibility() != View.GONE)
                throw new AssertionError("Reader panels have the wrong hidden visibility");
            View root = (View) field(activity, "root");
            int[] location = new int[2];
            root.getLocationOnScreen(location);
            if (hiddenViewport[1] != location[1] + root.getPaddingTop()
                    || hiddenViewport[3] != root.getHeight() - root.getPaddingTop() - root.getPaddingBottom()
                    || (scrolling ? hiddenViewport[4] != viewport[4] : hiddenViewport[4] <= viewport[4])
                    || (int) field(activity, "anchor") != anchor)
                throw new AssertionError("Fullscreen must use the available height at the same reading position");
            // Reverse from an actual intermediate alpha, without snapping to either endpoint.
            invoke(activity, "setFullscreen", new Class[]{boolean.class}, false);
            android.animation.ValueAnimator entering = (android.animation.ValueAnimator) field(activity, "controlsAnimation");
            entering.pause(); entering.setCurrentFraction(.5f);
            float alpha = ((View) field(activity, "header")).getAlpha();
            float shift = ((View) field(activity, "header")).getTranslationY();
            invoke(activity, "setFullscreen", new Class[]{boolean.class}, true);
            if (shift != ((View) field(activity, "header")).getTranslationY())
                throw new AssertionError("Interrupted panel motion snapped position");
            if (((View) field(activity, "header")).getAlpha() != alpha)
                throw new AssertionError("Interrupted fade snapped opacity");
            invoke(activity, "setFullscreen", new Class[]{boolean.class}, false);
        });
        awaitControlsMotion(activity);
        if (!scrolling) awaitPages(activity);
        if (!java.util.Arrays.equals(viewport, readingViewport(activity)))
            throw new AssertionError("Reader viewport or page seam changed after showing controls");
        runOnMainSync(() -> {
            for (String name : new String[]{"header", "footer"}) {
                View panel = (View) field(activity, name);
                if (!panel.isShown() || panel.getAlpha() != 1f || panel.getTranslationY() != 0f)
                    throw new AssertionError("Interrupted control animation left a displaced panel");
            }
            if ((int) field(activity, "anchor") != anchor)
                throw new AssertionError("Control animation moved the reading anchor");
        });
    }
    private int[] readingViewport(MainActivity activity) {
        int[] bounds = new int[5];
        runOnMainSync(() -> {
            ReaderPages pages = (ReaderPages) field(activity, "pageReader");
            ScrollView scroll = (ScrollView) field(activity, "textScroll");
            View view = pages != null ? pages : scroll;
            view.getLocationOnScreen(bounds);
            bounds[2] = view.getWidth(); bounds[3] = view.getHeight();
            if (scroll != null && scroll.getClipBounds() != null) bounds[3] = scroll.getClipBounds().height();
            bounds[4] = pages != null ? pages.end() : scroll.getScrollY();
        });
        return bounds;
    }
    private MainActivity startStableMain(Context context) throws Exception {
        return startStableMain(context, false);
    }
    private MainActivity startStableMain(Context context, boolean launcher) throws Exception {
        Intent intent = new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(CatalogActivity.EXTRA_LIBRARY, true);
        if (launcher) intent.setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        MainActivity initial = (MainActivity) startActivitySync(intent);
        MainActivity previous = null;
        int stable = 0;
        for (int i = 0; i < 200; i++) {
            MainActivity[] current = {null};
            runOnMainSync(() -> {
                MainActivity candidate = (MainActivity) ((java.lang.ref.WeakReference<?>) field(initial, "active")).get();
                if (candidate != null && !candidate.isDestroyed() && !candidate.isFinishing()
                        && candidate.hasWindowFocus() && field(candidate, "librarySearch") != null)
                    current[0] = candidate;
            });
            if (current[0] != null && current[0] == previous) {
                if (++stable >= 5) return current[0];
            } else { previous = current[0]; stable = 0; }
            Thread.sleep(50);
        }
        throw new AssertionError("MainActivity did not settle after display/font configuration change");
    }
    private void awaitControlsMotion(MainActivity activity) throws Exception {
        waitForIdleSync();
        for (int i = 0; i < 100; i++) {
            boolean[] done = {false};
            runOnMainSync(() -> done[0] = field(activity, "controlsAnimation") == null);
            if (done[0]) { waitForIdleSync(); return; }
            Thread.sleep(20);
        }
        throw new AssertionError("Controls transition did not finish");
    }
    private android.animation.ValueAnimator awaitPageAnimation(ReaderPages pages) throws Exception {
        for (int i = 0; i < 100; i++) {
            android.animation.ValueAnimator[] animation = {null};
            runOnMainSync(() -> {
                Object turn = field(pages, "pageTurn");
                if (turn != null) animation[0] = (android.animation.ValueAnimator) field(turn, "animator");
            });
            if (animation[0] != null) return animation[0];
            Thread.sleep(10);
        }
        throw new AssertionError("Missing page slide animation");
    }
    private void checkPageAnimation(MainActivity activity, String name) throws Exception {
        ReaderPages view = awaitPages(activity);
        int start = view.start(), end = view.end();
        for (int direction : new int[]{1, -1}) {
            runOnMainSync(() -> {
                String label = activity.getString(direction > 0 ? R.string.next_page : R.string.previous_page);
                TextView arrow = find((View) field(activity, "footer"), label);
                if (arrow == null || !arrow.performClick()) throw new AssertionError("Missing page arrow");
            });
            android.animation.ValueAnimator animation = awaitPageAnimation(view);
            android.graphics.Bitmap[] frames = new android.graphics.Bitmap[2];
            runOnMainSync(() -> {
                animation.pause();
                if (animation.getDuration() != 180) throw new AssertionError("Expected short slide");
                for (int i = 0; i < 2; i++) {
                    animation.setCurrentFraction(i == 0 ? 0f : .42f);
                    frames[i] = android.graphics.Bitmap.createBitmap(view.getWidth(), view.getHeight(), android.graphics.Bitmap.Config.ARGB_8888);
                    view.draw(new android.graphics.Canvas(frames[i]));
                }
            });
            if (frames[0].sameAs(frames[1]) || view.ready()) throw new AssertionError("Turn has no visible intermediate frame");
            if (view.columns() == 2) {
                int x = frames[0].getWidth() / 2;
                int rule = frames[0].getPixel(x, frames[0].getHeight() / 2);
                int matching = 0;
                for (int y = 12; y < frames[1].getHeight() - 12; y++)
                    if (frames[1].getPixel(x, y) == rule) matching++;
                if (rule == 0 || matching <= frames[1].getHeight() / 2)
                    throw new AssertionError("The spread divider moved with the page text");
            }
            frames[0].recycle(); frames[1].recycle();
            capture("page-turn-" + name + "-" + direction);
            runOnMainSync(animation::resume); awaitPages(activity);
            if (view.start() != (direction > 0 ? end : start)) throw new AssertionError("Animated turn changed page seam");
        }
    }
    private MainActivity resize(MainActivity activity, String size) throws Exception {
        boolean library = field(activity, "current") == null && !(boolean) field(activity, "settingsOpen");
        int before = (int) field(activity, "libraryBookIndex");
        ActivityMonitor monitor = addMonitor(MainActivity.class.getName(), null, false);
        shell("wm size " + size);
        MainActivity resized = (MainActivity) waitForMonitorWithTimeout(monitor, 1500); removeMonitor(monitor);
        if (resized == null && !activity.isDestroyed()) resized = activity;
        if (resized == null) throw new AssertionError("No activity after resize to " + size);
        waitForIdleSync();
        if (library) {
            awaitField(resized, "librarySearch"); waitForIdleSync();
            int columns = (int) call(field(resized, "adapter"), "columns");
            int expected = before < 0 ? -1 : before / columns * columns;
            if ((int) field(resized, "libraryBookIndex") != expected) throw new AssertionError("Library anchor lost resizing to " + size);
        }
        return resized;
    }
    private void shell(String command) throws Exception {
        try (android.os.ParcelFileDescriptor descriptor = getUiAutomation().executeShellCommand(command);
             FileInputStream input = new FileInputStream(descriptor.getFileDescriptor())) { input.readAllBytes(); }
    }
    private Object call(Object object, String method) {
        try { var member = object.getClass().getDeclaredMethod(method); member.setAccessible(true); return member.invoke(object); }
        catch (Exception error) { throw new RuntimeException(error); }
    }
    private void assertChrome(Activity activity, ListView list) throws Exception {
        if (usesCatalogScaffold(activity)) {
            AccessibilityNodeInfo action = awaitCatalogTab(activity, ReaderNavigation.Tab.SEARCH);
            android.graphics.Rect bounds = new android.graphics.Rect();
            action.getBoundsInScreen(bounds);
            runOnMainSync(() -> {
                int[] listPosition = new int[2];
                list.getLocationOnScreen(listPosition);
                View heading = activity.getWindow().getDecorView().findViewWithTag("catalog-heading");
                if (!heading.isShown() || listPosition[1] + list.getHeight() > bounds.top
                        || bounds.height() < 48 * activity.getResources().getDisplayMetrics().density)
                    throw new AssertionError("Compact navigation must reserve space below the list");
            });
            return;
        }
        runOnMainSync(() -> {
            View decor = activity.getWindow().getDecorView();
            TextView title = activity instanceof MainActivity ? decor.findViewWithTag("library-heading")
                    : decor.findViewWithTag("catalog-heading");
            android.graphics.Rect visible = new android.graphics.Rect();
            if (title == null || !title.getGlobalVisibleRect(visible) || visible.height() < title.getHeight())
                throw new AssertionError("Masthead scrolled away");
            int[] top = new int[2], body = new int[2], bottom = new int[2];
            title.getLocationOnScreen(top); list.getLocationOnScreen(body);
            ViewGroup root = (ViewGroup) field(activity, "root");
            View dock = root.findViewWithTag(ReaderNavigation.TAG); dock.getLocationOnScreen(bottom);
            if (ReaderNavigation.railWidth(activity) > 0) {
                if (body[1] < top[1] + title.getHeight() || body[0] < bottom[0] + dock.getWidth()
                        || dock.getVisibility() != View.VISIBLE || dock.getHeight() <= dock.getWidth()) {
                    throw new AssertionError("Wide navigation must reserve a rail beside both heading and list. Title bottom="
                            + (top[1] + title.getHeight()) + ", list=" + java.util.Arrays.toString(body)
                            + ", rail=" + java.util.Arrays.toString(bottom) + " " + dock.getWidth() + "×" + dock.getHeight()
                            + ", visibility=" + dock.getVisibility());
                }
                for (ReaderNavigation.Tab tab : ReaderNavigation.Tab.values()) {
                    View action = dock.findViewWithTag(tab);
                    if (action == null || !action.isFocusable() || action.getContentDescription() == null)
                        throw new AssertionError("Tablet rail lost destination " + tab);
                }
                return;
            }
            int listBottom = body[1] + list.getHeight();
            if (body[1] < top[1] + title.getHeight() || listBottom <= bottom[1] + dock.getHeight()
                    || list.getClipToPadding() || listBottom - list.getPaddingBottom() >= bottom[1])
                throw new AssertionError("List must draw behind the dock and scroll its last row clear of the actions");
        });
    }
    private void assertFloatingInsets(Activity activity, boolean navigation) {
        runOnMainSync(() -> {
            View root = (View) field(activity, "root");
            View dock = root.findViewWithTag(ReaderNavigation.TAG);
            float density = activity.getResources().getDisplayMetrics().density;
            try {
                for (int dp : new int[]{0, 24, 48}) {
                    int pixels = Math.round(dp * density);
                    var bars = android.graphics.Insets.of(0, 0, 0, pixels);
                    var insets = new WindowInsets.Builder()
                            .setInsets(WindowInsets.Type.navigationBars(), bars)
                            .setInsetsIgnoringVisibility(WindowInsets.Type.navigationBars(), bars)
                            .setVisible(WindowInsets.Type.navigationBars(), dp != 0)
                            .build();
                    root.dispatchApplyWindowInsets(insets);
                    int bottom = navigation ? ((ViewGroup.MarginLayoutParams) dock.getLayoutParams()).bottomMargin : root.getPaddingBottom();
                    if (bottom != Math.round(Math.max(8, dp) * density)
                            || navigation && dock.getVisibility() != View.VISIBLE)
                        throw new AssertionError("Floating panel did not use the larger of 8 dp and the bottom inset");
                }
                if (navigation) {
                    root.dispatchApplyWindowInsets(new WindowInsets.Builder()
                            .setInsets(WindowInsets.Type.ime(), android.graphics.Insets.of(0, 0, 0, Math.round(280 * density)))
                            .setVisible(WindowInsets.Type.ime(), true)
                            .build());
                    if (dock.getVisibility() != View.GONE)
                        throw new AssertionError("The navigation dock must hide with the keyboard");
                    if (android.os.Build.VERSION.SDK_INT >= 35 && root.getPaddingBottom() != Math.round(280 * density))
                        throw new AssertionError("Content viewport extends under the keyboard");
                }
            } finally { root.requestApplyInsets(); }
        });
        waitForIdleSync();
    }
    private void checkHiddenSystemNavigation(MainActivity activity) throws Exception {
        int bars = WindowInsets.Type.navigationBars();
        runOnMainSync(() -> activity.getWindow().getInsetsController().hide(bars));
        try {
            boolean[] ready = {false};
            for (int i = 0; i < 50 && !ready[0]; i++) {
                runOnMainSync(() -> {
                    View root = (View) field(activity, "root");
                    WindowInsets insets = root.getRootWindowInsets();
                    if (insets != null && !insets.isVisible(bars) && insets.getSystemWindowInsetBottom() == 0) {
                        int gap = Math.round(8 * activity.getResources().getDisplayMetrics().density);
                        View dock = root.findViewWithTag(ReaderNavigation.TAG);
                        int[] rootPosition = new int[2], dockPosition = new int[2];
                        root.getLocationOnScreen(rootPosition);
                        dock.getLocationOnScreen(dockPosition);
                        ready[0] = rootPosition[1] + root.getHeight() - dockPosition[1] - dock.getHeight() == gap;
                    }
                });
                if (!ready[0]) Thread.sleep(100);
            }
            if (!ready[0]) throw new AssertionError("Hidden system navigation did not leave an 8 dp library gap");
            capture("library-inset-zero");
        } finally { runOnMainSync(() -> activity.getWindow().getInsetsController().show(bars)); }
        waitForIdleSync();
    }
    private void previewGesture(MainActivity screen, float from, float to) {
        View preview = screen.getWindow().getDecorView().findViewWithTag("reading-mode-preview");
        int[] point = new int[2];
        runOnMainSync(() -> preview.getLocationOnScreen(point));
        float y = point[1] + preview.getHeight() / 2f;
        touchRange(new float[]{point[0] + preview.getWidth() * from, y},
                new float[]{point[0] + preview.getWidth() * to, y}, 120, 6);
    }

    private void settingsCheck(Context context) throws Exception {
        SharedPreferences prefs = context.getSharedPreferences("reader", 0);
        String saved = prefs.getString("options", null);
        int sort = prefs.getInt("sort", 0);
        boolean hasGrid = prefs.contains("grid"), grid = prefs.getBoolean("grid", false);
        try {
            prefs.edit().putString("options", new JSONObject().put("size", 21).put("speed", 300).toString())
                    .putBoolean("grid", false).putInt("sort", 0).commit();
            shell("wm size 412x892");
            MainActivity phone = startStableMain(context);
            try {
                runOnMainSync(() -> invoke(phone, "settingsOverview"));
                capture("preferences-home");
                View decor = phone.getWindow().getDecorView();
                assertTouchTargets(decor);
                TextView quick = decor.findViewWithTag("quick-example");
                float initial = quick.getTextSize();
                click(phone, "Increase text size");
                if (quick.getTextSize() <= initial || ReaderOptions.load(prefs, null).number("size", 0) != 22)
                    throw new AssertionError("Quick size must preview and persist");
                click(phone, "Font & size");
                click(phone, "Sans serif");
                click(phone, "Increase Line height");
                capture("preferences-font");
                assertTouchTargets(decor);
                TextView sample = decor.findViewWithTag("text-size-preview");
                if (!sample.getTypeface().equals(android.graphics.Typeface.SANS_SERIF)
                        || ReaderOptions.load(prefs, null).number("line", 0) != 155)
                    throw new AssertionError("Live typography did not follow the controls");
                runOnMainSync(phone::onBackPressed);
                click(phone, "One word at a time");
                capture("preferences-pace");
                int position = (int) field(phone, "position");
                click(phone, "Next word");
                click(phone, "Try speed");
                awaitText(phone, "Stop");
                click(phone, "Pauses & startup");
                click(phone, "Punctuation pauses");
                capture("preferences-pauses");
                runOnMainSync(phone::onBackPressed);
                awaitText(phone, "Try speed");
                if ((int) field(phone, "position") != position || ReaderOptions.load(prefs, null).flag("punctuation", true))
                    throw new AssertionError("Trial moved reader position or failed to save pause preferences");
                runOnMainSync(phone::onBackPressed);
                click(phone, "Reading mode");
                capture("preferences-scroll");
                View cue = decor.findViewWithTag("swipe-up-cue");
                float density = decor.getResources().getDisplayMetrics().density;
                if (cue == null || cue.getWidth() != Math.round(52 * density) || cue.getHeight() != Math.round(122 * density)
                        || !decor.findViewWithTag("choice-SEGMENT-0").isSelected())
                    throw new AssertionError("Scroll preview lost its swipe cue");
                click(phone, "Pages");
                capture("preferences-controls");
                TextView excerpt = decor.findViewWithTag("reading-mode-sample");
                String first = excerpt.getText().toString();
                previewGesture(phone, .9f, .9f);
                capture("preferences-page-turn");
                if (!excerpt.isShown() || first.contentEquals(excerpt.getText()))
                    throw new AssertionError("Right edge did not advance the sample");
                previewGesture(phone, .1f, .1f);
                if (!first.contentEquals(excerpt.getText())) throw new AssertionError("Left edge did not return");
                previewGesture(phone, .5f, .5f);
                if (excerpt.isShown()) throw new AssertionError("Center did not restore the diagram");
                click(phone, "Tap page edges to turn");
                previewGesture(phone, .9f, .9f);
                if (!excerpt.isShown() || !first.contentEquals(excerpt.getText()))
                    throw new AssertionError("Disabled edge changed the example");
                previewGesture(phone, .8f, .2f);
                if (first.contentEquals(excerpt.getText())) throw new AssertionError("Swipe did not advance");
                previewGesture(phone, .2f, .8f);
                if (!first.contentEquals(excerpt.getText()) || (int) field(phone, "position") != position)
                    throw new AssertionError("Swipe back lost sample or book position");
                click(phone, "Tap page edges to turn");
                runOnMainSync(phone::onBackPressed);
                click(phone, "Decrease text size");
                awaitText(phone, "Sans serif · 21 sp · 155%");
                runOnMainSync(() -> decor.findViewWithTag("theme-swatch-2").performClick());
                Thread.sleep(500);
                if (ReaderOptions.load(prefs, null).themeIndex() != 2) throw new AssertionError("Quick theme not saved");
                click(phone, "Theme & screen");
                click(phone, "System brightness");
                click(phone, "Increase Brightness");
                capture("preferences-display");
                click(phone, "System brightness");
                if (ReaderOptions.load(prefs, null).number("brightness", -1) != 0)
                    throw new AssertionError("System brightness not restored");
                click(phone, "System brightness");
                if (ReaderOptions.load(prefs, null).number("brightness", -1) != 60)
                    throw new AssertionError("Manual brightness lost");
                runOnMainSync(phone::onBackPressed);
                runOnMainSync(() -> decor.findViewWithTag(SettingsMenu.Section.LIBRARY).performClick());
                click(phone, "Grid");
                click(phone, "Title");
                capture("preferences-library");
                if (!prefs.getBoolean("grid", false) || prefs.getInt("sort", 0) != 1)
                    throw new AssertionError("Library settings not persisted");
            } finally { runOnMainSync(phone::finish); }
            shell("wm size 880x764");
            MainActivity wide = startStableMain(context);
            try {
                runOnMainSync(() -> invoke(wide, "settingsOverview"));
                click(wide, "Margins & paragraphs");
                click(wide, "Centered");
                capture("preferences-wide");
                View decor = wide.getWindow().getDecorView();
                if (field(wide, "settingsIndex") == field(wide, "settingsScroll")
                        || !decor.findViewWithTag(SettingsMenu.Section.LAYOUT).isSelected()
                        || decor.findViewWithTag("paragraph-preview") == null)
                    throw new AssertionError("Wide settings lost selection or preview");
                assertTouchTargets(decor);
                click(wide, "Reading mode");
                capture("preferences-mode-wide");
                if (!decor.findViewWithTag(SettingsMenu.Section.PAGING).isSelected()
                        || !decor.findViewWithTag("choice-SEGMENT-1").isSelected())
                    throw new AssertionError("Wide settings lost reading mode");
                ActivityMonitor monitor = addMonitor(UpdateActivity.class.getName(), null, false);
                try {
                    runOnMainSync(() -> decor.findViewWithTag("updates-entry").performClick());
                    UpdateActivity updates = (UpdateActivity) waitForMonitorWithTimeout(monitor, 5000);
                    if (updates == null) throw new AssertionError("Updates did not open");
                    awaitText(updates, "Font & size");
                    capture("preferences-updates-wide");
                    click(updates, "Theme & screen");
                    awaitText(wide, "Page theme");
                    if (!decor.findViewWithTag(SettingsMenu.Section.DISPLAY).isSelected())
                        throw new AssertionError("Updates did not return to the selected section");
                } finally { removeMonitor(monitor); }
            } finally { runOnMainSync(wide::finish); }
            for (boolean large : new boolean[]{false, true}) {
                shell("wm size " + (large ? "360x800" : "892x364"));
                shell("settings put system font_scale " + (large ? "2.0" : "1.0"));
                MainActivity mode = startStableMain(context);
                try {
                    runOnMainSync(() -> invoke(mode, "settingsOverview"));
                    click(mode, "Reading mode");
                    capture(large ? "preferences-mode-large" : "preferences-mode-short");
                    assertTouchTargets(mode.getWindow().getDecorView());
                } finally { runOnMainSync(mode::finish); }
            }
        } finally {
            shell("settings put system font_scale 1.0");
            SharedPreferences.Editor editor = prefs.edit().putString("options", saved).putInt("sort", sort);
            if (hasGrid) editor.putBoolean("grid", grid); else editor.remove("grid");
            editor.commit();
            shell("wm size 430x932");
        }
    }
    private void assertTouchTargets(View view) {
        boolean choice = view.getTag() instanceof String tag && tag.startsWith("choice-");
        if ((view instanceof Button || choice) && view.isShown() && (view.getWidth() + 1 < 48 * view.getResources().getDisplayMetrics().density
                || view.getHeight() + 1 < 48 * view.getResources().getDisplayMetrics().density)) throw new AssertionError("Small touch target: " + view.getContentDescription());
        if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i); assertTouchTargets(child);
            if (!(child instanceof Button) || !child.isShown()) continue;
            for (int j = i + 1; j < group.getChildCount(); j++) {
                View other = group.getChildAt(j);
                if (!(other instanceof Button) || !other.isShown()) continue;
                int horizontal = Math.max(child.getLeft() - other.getRight(), other.getLeft() - child.getRight());
                int vertical = Math.max(child.getTop() - other.getBottom(), other.getTop() - child.getBottom());
                if (Math.max(horizontal, vertical) + 1 < 8 * view.getResources().getDisplayMetrics().density)
                    throw new AssertionError("Adjacent actions lack spacing: " + ((Button) child).getText() + " / " + ((Button) other).getText());
            }
        }
    }
    private void setField(Object object, String name, Object value) {
        try {
            java.lang.reflect.Field field = object.getClass().getDeclaredField(name);
            field.setAccessible(true); field.set(object, value);
        } catch (Exception e) { throw new RuntimeException(e); }
    }
    private void capture(String name) throws Exception {
        Thread.sleep(350);
        try (FileOutputStream screenshot = new FileOutputStream(new File(getTargetContext().getFilesDir(), "qa-" + name + ".png"))) {
            getUiAutomation().takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, screenshot);
        }
    }
    private void assertNoSpinner(View view) {
        if (view instanceof Spinner) throw new AssertionError("Native dropdown remains");
        if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) assertNoSpinner(group.getChildAt(i));
    }
    private void verifyCoverVariants(byte[] cover) throws Exception {
        String[] declarations = {
            "<metadata><meta name='cover' content='art'/></metadata><manifest><item id='art' href='images/front%20art.png'/></manifest>",
            "<manifest><item id='wrapper' href='text/title.xhtml'/></manifest><guide><reference type='cover' href='text/title.xhtml'/></guide>",
            "<manifest><item id='first' href='text/title.xhtml'/></manifest><spine><itemref idref='first'/></spine>",
            "<manifest><item id='art' href='images/front%20art.png' properties='cover-image'/></manifest>"
        };
        for (String declaration : declarations) {
            java.util.Map<String, byte[]> entries = new java.util.HashMap<>();
            entries.put("OPS/images/front art.png", cover);
            entries.put("OPS/text/title.xhtml", "<html><body><svg><image xlink:href='../images/front%20art.png'/></svg></body></html>".getBytes(StandardCharsets.UTF_8));
            javax.xml.parsers.DocumentBuilderFactory factory = javax.xml.parsers.DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            org.w3c.dom.Document pack = factory.newDocumentBuilder().parse(new ByteArrayInputStream(
                    ("<package xmlns='http://www.idpf.org/2007/opf'>" + declaration + "</package>").getBytes(StandardCharsets.UTF_8)));
            if (!EpubCover.isImage(EpubCover.find(entries, pack, "OPS/book.opf"))) throw new AssertionError("Cover variant " + declaration);
        }
    }
    private String englishText(Books store) throws Exception {
        return store.list().stream().filter(book -> book.id().equals("demo-en")).findFirst().get().text();
    }
    private void typeSystem(int index, String text) throws Exception {
        for (int attempt = 0; attempt < 30; attempt++) {
            java.util.List<AccessibilityNodeInfo> fields = new java.util.ArrayList<>();
            collectInputs(getUiAutomation().getRootInActiveWindow(), fields);
            if (fields.size() > index) {
                Bundle arguments = new Bundle();
                arguments.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
                if (fields.get(index).performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)) { waitForIdleSync(); return; }
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Input not found");
    }
    private void collectInputs(AccessibilityNodeInfo node, java.util.List<AccessibilityNodeInfo> fields) {
        if (node == null) return;
        if ("android.widget.EditText".contentEquals(node.getClassName())) fields.add(node);
        for (int i = 0; i < node.getChildCount(); i++) collectInputs(node.getChild(i), fields);
    }
    private void clickSystemResult(String text) throws Exception {
        for (int attempt = 0; attempt < 30; attempt++) {
            AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
            if (root != null) for (AccessibilityNodeInfo node : root.findAccessibilityNodeInfosByText(text)) {
                if ("android.widget.EditText".contentEquals(node.getClassName())) continue;
                while (node != null && !node.isClickable()) node = node.getParent();
                if (node != null && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { waitForIdleSync(); return; }
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Search result missing");
    }
    private void switchMode(MainActivity activity, boolean focus) throws Exception {
        String label = getTargetContext().getString(focus ? R.string.rsvp_action : R.string.back_to_text);
        if (focus && getTargetContext().getResources().getConfiguration().screenHeightDp < 400) {
            runOnMainSync(() -> invoke(activity, "readerMenu"));
            clickSystem(label);
        } else click(activity, label);
    }
    private Object field(Object object, String name) {
        try {
            java.lang.reflect.Field field = object.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(object);
        } catch (Exception e) { throw new RuntimeException(e); }
    }
    private void invoke(Object object, String name) { invoke(object, name, new Class[0]); }
    private void invoke(Object object, String name, Class[] types, Object... arguments) {
        try {
            java.lang.reflect.Method method = object.getClass().getDeclaredMethod(name, types);
            method.setAccessible(true); method.invoke(object, arguments);
        } catch (Exception e) { throw new RuntimeException(e); }
    }
    private void awaitField(Object object, String name) throws Exception {
        for (int i = 0; i < 100; i++) {
            if (field(object, name) != null) return;
            Thread.sleep(100);
        }
        throw new AssertionError("Missing field " + name);
    }
    private Switch findSwitch(View view, String text) {
        if (view instanceof Switch control && control.getText().toString().equals(text)) return control;
        if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) {
            Switch found = findSwitch(group.getChildAt(i), text);
            if (found != null) return found;
        }
        return null;
    }
    private void clickSystem(String text) throws Exception {
        for (int attempt = 0; attempt < 30; attempt++) {
            AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
            if (root != null) for (AccessibilityNodeInfo node : root.findAccessibilityNodeInfosByText(text)) {
                if ((node.getText() != null && node.getText().toString().equalsIgnoreCase(text))
                        || (node.getContentDescription() != null && node.getContentDescription().toString().equalsIgnoreCase(text))) {
                    while (node != null && !node.isClickable()) node = node.getParent();
                    if (node != null && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        waitForIdleSync(); return;
                    }
                }
            }
            if (root != null) scrollSystem(root);
            Thread.sleep(100);
        }
        capture("missing-system-control");
        throw new AssertionError("Missing system control " + text);
    }
    private boolean scrollSystem(AccessibilityNodeInfo node) {
        if (node.isScrollable() && node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) return true;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null && scrollSystem(child)) return true;
        }
        return false;
    }
    private void noteBoundariesCheck() throws Exception {
        String[] layouts = {
            "<h1>Notes</h1><a name='n1'/>First note.<a name='n2'/>Second note.",
            "<div><h1>Notes</h1><span id='n1'>1</span><p>First note.</p><p>More detail.</p><span id='n2'>2</span><p>Second note.</p></div>",
            "<p><sup><a id='n1'>1</a></sup> First note. <sup><a id='n2'>2</a></sup> Second note.</p>",
            "<p><a xml:id='n1'>1</a></p><p>First note.</p><p>More detail.</p><p><a xml:id='n2'>2</a></p><p>Second note.</p>",
            "<aside id='n1'><p>First note.</p><p>More detail.</p></aside><aside id='n2'><p>Second note.</p></aside>",
            "<p id='n1'>First note.</p><p id='n2'>Second note.</p>"
        };
        for (String layout : layouts) {
            byte[] document = ("<html xmlns='http://www.w3.org/1999/xhtml'><body>" + layout + "</body></html>").getBytes(StandardCharsets.UTF_8);
            var links = android.text.Html.fromHtml("<p>Text <a href='notes.xhtml#n1'>[1]</a> then <a href='notes.xhtml#n2'>[2]</a>.</p>", 0);
            var notes = new BookNotes(java.util.Map.of("notes.xhtml", document)).read(links, "chapter.xhtml", 0);
            if (notes.size() != 2 || !notes.get(0).text().contains("First note.") || notes.get(0).text().contains("Second")
                    || notes.get(0).text().contains("Notes") || !notes.get(1).text().contains("Second note.") || notes.get(1).text().contains("First"))
                throw new AssertionError("Footnote boundary: " + layout + " -> " + notes);
            if (notes.get(0).text().contains("1First")) throw new AssertionError("Note number merged with paragraph");
            if (layout.contains("More detail.") && !notes.get(0).text().contains("\nMore detail.")) throw new AssertionError("Footnote paragraphs lost");
            for (int i = 0; i < notes.size(); i++) if (!links.toString().substring(notes.get(i).start(), notes.get(i).end()).equals("[" + (i + 1) + "]"))
                throw new AssertionError("Footnote range moved");
        }
    }
    private void noteSpotlightCheck() throws Exception {
        Context context = getTargetContext(); var prefs = context.getSharedPreferences("reader", 0);
        String saved = prefs.getString("options", "{}");
        try {
            for (int scenario = 0; scenario < 4; scenario++) {
                shell("wm size " + (scenario == 1 ? "800x900" : scenario == 3 ? "740x360" : "360x840"));
                shell("settings put system font_scale " + (scenario >= 2 ? "2.0" : "1.0"));
                shell("settings put global animator_duration_scale " + (scenario == 3 ? "0" : "1"));
                prefs.edit().putString("options", "{\"size\":19,\"theme\":" + (scenario % 2 * 2) + ",\"pages\":" + (scenario < 2) + "}").commit();
                String paragraph = "The evening was calm. Mira followed the distant light [1] across the quiet water until she reached the old lighthouse. Tomorrow she would return.\n\n";
                String text = paragraph.repeat(80);
                java.util.List<Books.Note> notes = new java.util.ArrayList<>();
                for (int at = text.indexOf("[1]"); at >= 0; at = text.indexOf("[1]", at + 3))
                    notes.add(new Books.Note(at, at + 3, "The lighthouse guided travelers safely home.\n\n".repeat(scenario >= 2 ? 30 : 1)));
                Books.Book book = new Books.Book("note-spotlight-" + scenario, "Lighthouse", "MJReader Originals", text,
                        java.util.List.of(new Books.Chapter("Lighthouse", 0)), null, java.util.List.of(), notes);
                MainActivity screen = startStableMain(context);
                try {
                    awaitField(screen, "librarySearch");
                    runOnMainSync(() -> invoke(screen, "open", new Class[]{Books.Book.class, boolean.class}, book, false));
                    int offset;
                    if (scenario < 2) {
                        ReaderPages pages = awaitPages(screen);
                        ReaderPages.Page page = pages.visiblePages().get(scenario == 1 ? 1 : 0);
                        offset = notes.stream().filter(n -> ReadingText.sentence(text, n.start(), n.end())[0] >= page.start() && n.end() < page.end()).findFirst().orElseThrow().start();
                        int[] sentence = ReadingText.sentence(text, offset, offset + 3);
                        android.graphics.RectF bounds = new android.graphics.RectF();
                        pages.selection(sentence[0], sentence[1]).computeBounds(bounds, true);
                        if (bounds.isEmpty() || scenario == 1 && bounds.left < pages.getWidth() / 2f)
                            throw new AssertionError("Sentence highlight missing from the second page");
                    } else { awaitField(screen, "body"); Thread.sleep(250); offset = notes.get(0).start(); }
                    int anchor = (int) field(screen, "anchor");
                    runOnMainSync(() -> invoke(screen, "showNote", new Class[]{int.class}, offset));
                    waitForIdleSync(); Thread.sleep(250);
                    AlertDialog dialog = (AlertDialog) field(screen, "notePopup");
                    View decor = dialog.getWindow().getDecorView();
                    View close = decor.findViewWithTag("dialog-close");
                    View backdrop = decor.findViewWithTag("note-spotlight");
                    ScrollView scroll = decor.findViewWithTag("dialog-scroll");
                    android.graphics.Rect visible = new android.graphics.Rect();
                    capture("note-spotlight-" + scenario);
                    if (backdrop == null || !backdrop.getContentDescription().toString().startsWith("Mira followed")
                            || !close.getGlobalVisibleRect(visible) || visible.height() != close.getHeight() || scroll.getHeight() < 24)
                        throw new AssertionError("Note context, close button or text viewport missing: scenario=" + scenario + " viewport=" + scroll.getHeight() + " close=" + visible + "/" + close.getHeight() + " header=" + ((View) close.getParent()).getHeight() + " card=" + decor.findViewWithTag("note-card").getHeight() + " context=" + (backdrop == null ? "null" : backdrop.getContentDescription()));
                    capture("note-spotlight-" + scenario);
                    if (scenario >= 2) {
                        runOnMainSync(() -> scroll.scrollTo(0, scroll.getChildAt(0).getHeight())); waitForIdleSync();
                        if (scroll.getScrollY() <= 0 || !close.getGlobalVisibleRect(visible) || visible.height() != close.getHeight())
                            throw new AssertionError("Long note cannot scroll with a pinned close button: scenario=" + scenario + " scroll=" + scroll.getScrollY() + " close=" + visible + "/" + close.getHeight());
                    }
                    if (scenario == 1) runOnMainSync(() -> invoke(screen, "shell"));
                    else if (scenario == 2) runOnMainSync(dialog::onBackPressed);
                    else runOnMainSync(backdrop::performClick);
                    waitForIdleSync();
                    if (dialog.isShowing() || field(screen, "notePopup") != null || (int) field(screen, "anchor") != anchor)
                        throw new AssertionError("Dismissing/rebuilding note changed reading position or retained snapshot");
                } finally { runOnMainSync(screen::finish); }
            }
        } finally {
            prefs.edit().putString("options", saved).commit();
            shell("wm size 430x932"); shell("settings put system font_scale 1.0"); shell("settings put global animator_duration_scale 1");
        }
    }
    private void noteHitCheck() {
        String text = "Mira [1] [2] follows the stars.";
        var notes = java.util.List.of(new Books.Note(5, 8, "First"), new Books.Note(9, 12, "Second"));
        Books.Book book = new Books.Book("hit-test", "Notes", "", text, java.util.List.of(), null, java.util.List.of(), notes);
        android.text.TextPaint paint = new android.text.TextPaint(); paint.setTextSize(10);
        android.text.StaticLayout layout = android.text.StaticLayout.Builder.obtain(text, 0, text.length(), paint, 300).build();
        for (Books.Note note : notes) {
            float x = (layout.getPrimaryHorizontal(note.start()) + layout.getPrimaryHorizontal(note.end())) / 2;
            if (ReaderText.noteHit(book, layout, 0, 0, text.length(), x, 0, 1) != note.start())
                throw new AssertionError("Overlapping hit targets chose the wrong note");
        }
        float right = layout.getPrimaryHorizontal(12);
        if (ReaderText.noteHit(book, layout, 0, 0, text.length(), right + 6, 3, 1) != 9
                || ReaderText.noteHit(book, layout, 0, 0, text.length(), 290, 3, 1) != -1)
            throw new AssertionError("Expanded note target bounds");
    }
    private void openingAndNotesCheck(Books store) throws Exception {
        noteBoundariesCheck();
        noteHitCheck();
        Context context = getTargetContext();
        var prefs = context.getSharedPreferences("reader", 0); String previous = prefs.getString("options", "{}");
        String fb2 = "<FictionBook xmlns='http://www.gribuser.ru/xml/fictionbook/2.0' xmlns:l='http://www.w3.org/1999/xlink'><description><title-info><book-title>Footnotes FB2</book-title></title-info></description>"
                + "<body><section><p>Mira saw the light <a l:href='#note-1'>[1]</a> and returned home.</p></section></body>"
                + "<body name='notes'><section id='note-1'><title><p>1</p></title><p>The original lighthouse note.</p></section></body></FictionBook>";
        Books.Book fiction = checkImport(store, "notes.fb2", fb2.getBytes(StandardCharsets.UTF_8), "[1]");
        if (fiction.notes().size() != 1 || !fiction.notes().get(0).text().contains("original lighthouse")
                || !fiction.text().substring(fiction.notes().get(0).start(), fiction.notes().get(0).end()).equals("[1]")) throw new AssertionError("FB2 footnote offsets");
        String inlineFb2 = fb2.replace("<section id='note-1'><title><p>1</p></title><p>The original lighthouse note.</p></section>",
                "<a id='note-1'/><p>The original lighthouse note.</p><a id='note-2'/><p>Another note.</p>");
        Books.Book inlineFiction = Fb2.read(inlineFb2.getBytes(StandardCharsets.UTF_8), "Inline notes");
        if (inlineFiction.notes().size() != 1 || !inlineFiction.notes().get(0).text().equals("The original lighthouse note."))
            throw new AssertionError("FB2 standalone anchor captured adjacent note");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            entry(zip, "META-INF/container.xml", "<container><rootfiles><rootfile full-path='book.opf'/></rootfiles></container>");
            entry(zip, "book.opf", "<package><metadata xmlns:dc='http://purl.org/dc/elements/1.1/'><dc:title>Footnotes EPUB</dc:title></metadata><manifest><item id='a' href='a.xhtml'/></manifest><spine><itemref idref='a'/></spine></package>");
            entry(zip, "a.xhtml", "<html xmlns='http://www.w3.org/1999/xhtml'><body><h1>The lighthouse</h1><p>Mira read <a href='notes.xhtml#n1'>[1]</a> before sunrise.</p><p>" + "A new day at the observatory. ".repeat(150) + "</p></body></html>");
            entry(zip, "notes.xhtml", "<html xmlns='http://www.w3.org/1999/xhtml'><body><h1>Notes</h1><a name='n1'/><p>A star helps Mira find the shore.</p><a name='n2'/><p>Another note must stay hidden.</p></body></html>");
        }
        Uri uri = createDocument("notes.epub", bytes.toByteArray());
        MainActivity screen = null;
        try {
            prefs.edit().putString("options", "{\"pages\":true,\"size\":10}").commit();
            Intent view = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/epub+zip").setPackage(context.getPackageName())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if (context.getPackageManager().resolveActivity(view, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY) == null)
                throw new AssertionError("EPUB Open with handler missing");
            for (String mime : new String[]{"application/epub+zip", "application/x-fictionbook+xml", "application/fb2+zip", "text/plain", "application/octet-stream"})
                if (context.getPackageManager().resolveActivity(new Intent(view).setDataAndType(uri, mime), android.content.pm.PackageManager.MATCH_DEFAULT_ONLY) == null)
                    throw new AssertionError("Open with handler missing: " + mime);
            screen = (MainActivity) startActivitySync(view); MainActivity active = screen;
            awaitField(screen, "current"); ReaderPages pages = awaitPages(screen);
            Books.Book book = (Books.Book) field(screen, "current");
            if (!book.title().equals("Footnotes EPUB") || book.notes().size() != 1) throw new AssertionError("External EPUB import / footnote");
            if (Math.abs(((android.text.TextPaint) field(pages, "paint")).getTextSize() / context.getResources().getDisplayMetrics().scaledDensity - 10) > .1)
                throw new AssertionError("10 sp pagination font");
            Books.Note note = book.notes().get(0);
            if (!note.text().equals("A star helps Mira find the shore.")) throw new AssertionError("Imported entire notes section: " + note.text());
            if (!book.text().substring(note.start(), note.end()).equals("[1]")) throw new AssertionError("EPUB footnote offsets");
            int count = store.list().size();
            for (int variant = 0; variant < 4; variant++) {
                boolean paged = variant % 2 == 0; int theme = variant / 2 * 2;
                runOnMainSync(() -> { ((ReaderOptions) field(active, "options")).put("theme", theme); ((ReaderOptions) field(active, "options")).put("pages", paged); invoke(active, "changedOptions"); });
                if (paged) awaitPages(screen); else { awaitField(screen, "body"); Thread.sleep(250); waitForIdleSync(); }
                // Exercise footnote taps with the controls hidden.
                if (!(boolean) field(screen, "fullscreen")) tapReading(screen, .5f);
                awaitControlsMotion(screen);
                // Hiding the panels changes the viewport and paginates again on the worker.
                if (paged) awaitPages(screen);
                int anchor = (int) field(screen, "anchor");
                float[] point = new float[2];
                runOnMainSync(() -> {
                    View textView = (View) field(active, paged ? "pageReader" : "body");
                    android.text.Layout layout; int from, top, margin;
                    if (paged) {
                        ReaderPages.Page page = ((ReaderPages) textView).visiblePages().get(0);
                        layout = page.layout(); from = page.sourceStart(); top = Math.round(12 * context.getResources().getDisplayMetrics().density) - page.top();
                        margin = Math.round(8 * context.getResources().getDisplayMetrics().density);
                    } else { layout = ((TextView) textView).getLayout(); from = (int) field(active, "textStart"); top = textView.getPaddingTop(); margin = textView.getPaddingLeft(); }
                    int at = note.end() - from, line = layout.getLineForOffset(at); int[] location = new int[2]; textView.getLocationOnScreen(location);
                    // Tap outside the printed marker, including at the 10 sp minimum.
                    point[0] = location[0] + margin + layout.getPrimaryHorizontal(at) + 6 * context.getResources().getDisplayMetrics().density;
                    point[1] = location[1] + top + (layout.getLineTop(line) + layout.getLineBottom(line)) / 2f;
                });
                long now = android.os.SystemClock.uptimeMillis();
                sendPointerSync(MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, point[0], point[1], 0));
                sendPointerSync(MotionEvent.obtain(now, now + 50, MotionEvent.ACTION_UP, point[0], point[1], 0)); waitForIdleSync();
                boolean shown = false;
                for (int retry = 0; retry < 40 && !shown; retry++) {
                    AccessibilityNodeInfo window = getUiAutomation().getRootInActiveWindow();
                    shown = window != null && !window.findAccessibilityNodeInfosByText("A star helps Mira").isEmpty();
                    if (!shown) Thread.sleep(50);
                }
                if (!shown) throw new AssertionError("Footnote tap did not open text in " + paged);
                capture((paged ? "note-pages-" : "note-scroll-") + theme); clickSystem("OK");
                // Accessibility clicks finish before the dialog window returns input focus.
                boolean focused = false;
                for (int retry = 0; retry < 100 && !focused; retry++) {
                    boolean[] reading = {false};
                    runOnMainSync(() -> reading[0] = active.getWindow().getDecorView().hasWindowFocus());
                    focused = reading[0];
                    if (!focused) Thread.sleep(50);
                }
                if (!focused) throw new AssertionError("Reader did not regain focus after closing the note");
                if ((int) field(screen, "anchor") != anchor || !(boolean) field(screen, "fullscreen")) throw new AssertionError("Note changed reading position/panels");
            }
            runOnMainSync(() -> {
                ((ReaderOptions) field(active, "options")).put("size", 12); invoke(active, "changedOptions");
                invoke(active, "quickAppearance");
            });
            clickSystem("Decrease Text size"); clickSystem("Decrease Text size"); clickSystem("Decrease Text size");
            if (((ReaderOptions) field(active, "options")).number("size", 0) != 10) throw new AssertionError("Quick appearance must reach and stop at 10 sp");
            clickSystem("Done");
            // Reimport restores links without replacing text or bookmarks.
            File file = new File(context.getFilesDir(), "books/" + book.id() + ".json");
            for (boolean missing : new boolean[]{false, true}) {
                JSONObject legacy = new JSONObject(new String(java.nio.file.Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
                if (missing) legacy.remove("notes");
                else legacy.getJSONArray("notes").getJSONObject(0).put("text", "Notes: first note, second note, entire section");
                java.nio.file.Files.write(file.toPath(), legacy.toString().getBytes(StandardCharsets.UTF_8));
                Books.Book repaired = store.importBook(uri, book.id());
                if (!repaired.id().equals(book.id()) || !repaired.text().equals(book.text()) || !repaired.notes().equals(book.notes()))
                    throw new AssertionError("Note repair changed original text or retained old note");
            }
            runOnMainSync(() -> invoke(active, "jump", new Class[]{int.class}, 400)); Thread.sleep(300); waitForIdleSync();
            int saved = (int) field(active, "anchor");
            runOnMainSync(() -> context.startActivity(new Intent(view).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)));
            Thread.sleep(500); waitForIdleSync(); awaitField(screen, "body");
            if (!((Books.Book) field(screen, "current")).id().equals(book.id()) || store.list().size() != count) throw new AssertionError("External duplicate created a new book");
            if ((int) field(screen, "anchor") != saved) throw new AssertionError("External duplicate lost progress");
            Intent share = new Intent(Intent.ACTION_SEND).setType("application/epub+zip").putExtra(Intent.EXTRA_STREAM, uri).setPackage(context.getPackageName())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if (context.getPackageManager().resolveActivity(share, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY) == null) throw new AssertionError("Share handler missing");
            runOnMainSync(() -> context.startActivity(share)); Thread.sleep(500); waitForIdleSync();
            if (store.list().size() != count) throw new AssertionError("Share created duplicate");
        } finally {
            if (screen != null) { MainActivity closing = screen; runOnMainSync(closing::finish); }
            context.getContentResolver().delete(uri, null, null); prefs.edit().putString("options", previous).commit();
        }
    }
    private void fb2Check(Books store, byte[] cover) throws Exception {
        String xml = "<?xml version='1.0' encoding='UTF-8'?><FictionBook xmlns='http://www.gribuser.ru/xml/fictionbook/2.0' xmlns:l='http://www.w3.org/1999/xlink'>"
                + "<description><title-info><book-title>Маяк FB2</book-title><author><first-name>Мира</first-name><middle-name>А.</middle-name><last-name>Лунная</last-name></author>"
                + "<author><nickname>MJReader</nickname></author><annotation><p>Not reading text</p></annotation><coverpage><image l:href='#cover'/></coverpage></title-info>"
                + "<document-info><author><nickname>Not the author</nickname></author></document-info></description>"
                + "<body><section><title><p>Первая глава</p></title><p>Мира <emphasis>увидела</emphasis> маяк &amp; звёзды.</p><image l:href='#cover' title='Маяк'/>"
                + "<section><title><p>Вторая глава</p></title><poem><stanza><v>Строка один</v><v>Строка два</v></stanza></poem><p>Конец истории.</p></section></section></body>"
                + "<body name='notes'><section><title><p>Примечания</p></title><p>Справка о маяке.</p></section></body><binary id='cover' content-type='image/png'>"
                + android.util.Base64.encodeToString(cover, android.util.Base64.NO_WRAP) + "</binary></FictionBook>";
        byte[] bytes = xml.getBytes(StandardCharsets.UTF_8);
        Books.Book book = checkImport(store, "original.fb2", bytes, "Мира увидела маяк & звёзды.");
        if (!book.title().equals("Маяк FB2") || !book.author().equals("Мира А. Лунная, MJReader")
                || !java.util.Arrays.equals(book.cover(), cover) || book.chapters().size() != 3 || book.illustrations().size() != 1
                || book.text().contains("Not reading") || !book.text().contains("Строка один\n\nСтрока два") || !book.text().contains("Справка о маяке."))
            throw new AssertionError("FB2 content/metadata/cover/chapters");
        for (Books.Chapter chapter : book.chapters())
            if (!book.text().substring(chapter.offset()).startsWith(chapter.title())) throw new AssertionError("FB2 chapter offset");
        Books.Illustration image = book.illustrations().get(0);
        if (book.text().charAt(image.offset()) != '\uFFFC' || !image.alt().equals("Маяк")) throw new AssertionError("FB2 image offset");
        Books.Book persisted = store.list().stream().filter(b -> b.id().equals(book.id())).findFirst().orElseThrow();
        if (!persisted.text().equals(book.text()) || persisted.illustrations().size() != 1) throw new AssertionError("FB2 persisted assets");
        try { checkImport(store, "duplicate.fb2", bytes, "Мира"); throw new AssertionError("FB2 duplicate accepted"); }
        catch (Books.DuplicateBook expected) { }
        ByteArrayOutputStream archive = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(archive)) { entry(zip, "book.fb2", xml); }
        try { checkImport(store, "duplicate.fb2.zip", archive.toByteArray(), "Мира"); throw new AssertionError("Zipped FB2 duplicate accepted"); }
        catch (Books.DuplicateBook expected) { }
        File stored = new File(getTargetContext().getFilesDir(), "books/" + book.id() + ".json");
        JSONObject legacy = new JSONObject(new String(java.nio.file.Files.readAllBytes(stored.toPath()), StandardCharsets.UTF_8));
        legacy.remove("cover"); legacy.remove("images"); legacy.remove("illustrations");
        java.nio.file.Files.write(stored.toPath(), legacy.toString().getBytes(StandardCharsets.UTF_8));
        var prefs = getTargetContext().getSharedPreferences("reader", 0);
        prefs.edit().putInt("anchor." + book.id(), 12).putString("bookmarks." + book.id(), "[{\"offset\":12}]").commit();
        Books.Book repaired = checkImport(store, "repair.fb2.zip", archive.toByteArray(), "Мира");
        if (!repaired.id().equals(book.id()) || !repaired.text().equals(book.text()) || repaired.cover() == null || repaired.illustrations().size() != 1
                || prefs.getInt("anchor." + book.id(), 0) != 12 || !prefs.getString("bookmarks." + book.id(), "").contains("12")) throw new AssertionError("FB2 repair changed position");
        for (String encoding : new String[]{"windows-1251", "UTF-16"}) {
            String encoded = xml.replace("UTF-8", encoding).replace("Конец истории.", "Конец истории. " + encoding);
            checkImport(store, "encoding.fb2", encoded.getBytes(Charset.forName(encoding)), "Мира увидела маяк & звёзды.");
        }
        int count = store.list().size();
        for (String invalid : new String[]{"<not-a-book/>", "<FictionBook><body/>",
                "<!DOCTYPE FictionBook [<!ENTITY bad SYSTEM 'file:///private'>]><FictionBook><body><p>&bad;</p></body></FictionBook>",
                "<FictionBook><body>" + "<section>".repeat(130) + "too deep" + "</section>".repeat(130) + "</body></FictionBook>"}) {
            try { checkImport(store, "invalid.fb2", invalid.getBytes(StandardCharsets.UTF_8), ""); throw new AssertionError("Invalid FB2 accepted"); }
            catch (IOException | org.xml.sax.SAXException | org.xmlpull.v1.XmlPullParserException expected) { }
        }
        if (store.list().size() != count) throw new AssertionError("Invalid FB2 altered library");
    }
    private Books.Book checkImport(Books store, String name, byte[] bytes, String expected) throws Exception {
        ContentResolver resolver = getTargetContext().getContentResolver();
        Uri uri = createDocument(name, bytes);
        try {
            Books.Book book = store.importBook(uri);
            if (!book.text().contains(expected)) throw new AssertionError("Import content " + name);
            return book;
        } finally { resolver.delete(uri, null, null); }
    }
    private Uri createDocument(String name, byte[] bytes) throws Exception {
        ContentResolver resolver = getTargetContext().getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.Downloads.DISPLAY_NAME, java.util.UUID.randomUUID() + "-" + name);
        values.put(MediaStore.Downloads.MIME_TYPE, name.endsWith(".epub") ? "application/epub+zip" : name.endsWith(".zip") ? "application/zip" : name.endsWith(".fb2") ? "application/x-fictionbook+xml" : "text/plain");
        Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        if (uri == null) throw new AssertionError("Download URI");
        try (OutputStream output = resolver.openOutputStream(uri)) { output.write(bytes); }
        return uri;
    }
    private void entry(ZipOutputStream zip, String path, String text) throws Exception {
        zip.putNextEntry(new ZipEntry(path));
        zip.write(text.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
    private TextView find(View view, String text) {
        if (view instanceof TextView label && !(view instanceof EditText) && (label.getText().toString().equals(text) || text.equals(label.getContentDescription()))) return label;
        if (view instanceof ViewGroup group)
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView found = find(group.getChildAt(i), text);
                if (found != null) return found;
            }
        return null;
    }
    private void awaitText(Activity activity, String text) throws Exception {
        for (int i = 0; i < 50; i++) {
            boolean[] found = {false};
            runOnMainSync(() -> found[0] = find(activity.getWindow().getDecorView(), text) != null);
            if (found[0]) return;
            Thread.sleep(100);
        }
        throw new AssertionError("Missing text " + text);
    }
    private void click(Activity activity, String text) {
        runOnMainSync(() -> {
            View view = find(activity.getWindow().getDecorView(), text);
            if (view == null) throw new AssertionError("Missing control " + text);
            while (!view.isClickable() && view.getParent() instanceof View parent) view = parent;
            if (!view.performClick()) throw new AssertionError("Cannot click " + text);
        });
        waitForIdleSync();
    }
}
