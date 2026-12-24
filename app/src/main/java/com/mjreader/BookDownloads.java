package com.mjreader;

import android.content.Context;
import android.util.AtomicFile;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;

final class BookDownloads {
    static final Object LOCK = new Object();
    static File root(Context context) { File dir = new File(context.getFilesDir(), "downloads"); dir.mkdirs(); return dir; }
    static File dir(Context context, String id) {
        if (id == null || !id.matches("[a-f0-9]{64}")) throw new IllegalArgumentException("Invalid download id");
        return new File(root(context), id);
    }
    static List<JSONObject> list(Context context) {
        synchronized (LOCK) {
            List<JSONObject> jobs = new ArrayList<>(); File[] dirs = root(context).listFiles(File::isDirectory);
            if (dirs != null) for (File directory : dirs) try { jobs.add(get(context, directory.getName())); } catch (Exception ignored) { }
            jobs.sort(Comparator.comparingLong((JSONObject j) -> j.optLong("created")).reversed()); return jobs;
        }
    }
    static JSONObject get(Context context, String id) throws Exception {
        synchronized (LOCK) { return new JSONObject(new String(new AtomicFile(new File(dir(context, id), "job.json")).readFully(), StandardCharsets.UTF_8)); }
    }
    static void save(Context context, JSONObject job) throws Exception {
        synchronized (LOCK) {
            File directory = dir(context, job.getString("id")); directory.mkdirs();
            AtomicFile file = new AtomicFile(new File(directory, "job.json")); FileOutputStream output = file.startWrite();
            try { output.write(job.toString().getBytes(StandardCharsets.UTF_8)); file.finishWrite(output); }
            catch (Exception error) { file.failWrite(output); throw error; }
        }
    }
    static String create(Context context, Flibusta.Entry entry) throws Exception {
        return create(context, entry, false);
    }
    static String create(Context context, Flibusta.Entry entry, boolean onTransferWorker) throws Exception {
        return create(context, entry, onTransferWorker, null);
    }
    static boolean available(Context context, JSONObject job) {
        String book = job.optString("book");
        if (book.matches("demo-(ru|en)")) return !context.getSharedPreferences("reader", 0).getBoolean("hiddenDemo." + book, false);
        if (!book.matches("[a-zA-Z0-9_-]+")) return false;
        File file = new File(context.getFilesDir(), "books/" + book + ".json");
        return file.isFile() || new File(file + ".bak").isFile();
    }
    static String edition(Flibusta.Details details) {
        String key = details.recordId().isBlank() ? details.identifier() : details.recordId();
        return details.source() + "\n" + key + "\n" + EditionSearch.language(details.language())
                + "\n" + details.publisher() + "\n" + details.issued() + "\n" + details.translator();
    }
    static String fileKey(JSONObject job) {
        if (job.has("alternatives") && !"complete".equals(job.optString("state"))) return "";
        if (job.has("alternatives") && !job.has("downloadUrl")) return "";
        return job.optString("edition", "") + "\n" + job.optString("downloadFormat", job.optString("format"))
                + "\n" + job.optString("downloadUrl", job.optString("url"));
    }
    private static String idFor(String key) throws Exception {
        StringBuilder hash = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8)))
            hash.append(String.format(Locale.ROOT, "%02x", b & 255));
        return hash.toString();
    }
    static String create(Context context, Flibusta.Entry entry, boolean onTransferWorker, String edition) throws Exception {
        boolean exact = edition != null;
        if (!entry.book() || !(entry.format().equals("epub") || entry.format().equals("txt") || entry.format().equals("fb2"))) throw new IOException("Нет EPUB, FB2 или TXT / No EPUB, FB2 or TXT available");
        Flibusta.https(entry.url());
        String id = idFor(entry.url());
        synchronized (LOCK) {
            if (exact) {
                // The original automatic job may have used a different format or edition.
                String file = "\n" + entry.format() + "\n" + entry.url();
                String key = edition + file;
                if (new File(dir(context, id), "job.json").exists()) {
                    JSONObject previous = get(context, id);
                    if (file.equals(fileKey(previous)) && !previous.has("alternatives")) {
                        previous.put("edition", edition);
                        save(context, previous);
                    }
                    if (!key.equals(fileKey(previous))) id = idFor(key);
                }
            }
            boolean exists = new File(dir(context, id), "job.json").exists();
            if (exact && exists) {
                JSONObject previous = get(context, id);
                if (previous.optString("state").equals("complete") && !available(context, previous)) exists = false;
            }
            JSONObject job = exists ? get(context, id) : new JSONObject().put("id", id).put("title", entry.title())
                    .put("author", entry.author()).put("url", entry.url()).put("format", entry.format())
                    .put("state", "queued").put("done", 0).put("total", -1).put("created", System.currentTimeMillis());
            if (exact) {
                job.put("edition", edition);
                if (exists && !onTransferWorker && !BookDownloadService.active(id)
                        && Set.of("error", "cancelled").contains(job.optString("state"))) {
                    job.put("state", "queued").put("created", System.currentTimeMillis());
                    save(context, job);
                }
            }
            if (exists && (job.has("edition") || entry.alternatives().isEmpty() || job.has("alternatives") ||
                    job.optString("state").equals("complete") || !onTransferWorker && BookDownloadService.active(id))) return id;
            if (!entry.alternatives().isEmpty()) {
                JSONArray alternatives = new JSONArray();
                for (Flibusta.Acquisition link : entry.alternatives())
                    alternatives.put(new JSONObject().put("url", link.url()).put("format", link.format()));
                job.put("alternatives", alternatives);
            }
            save(context, job);
        }
        return id;
    }
    static boolean pending(String state) {
        return state.equals("queued") || state.equals("downloading") || state.equals("importing");
    }
    static void removeCompletedForBook(Context context, String bookId) throws IOException {
        synchronized (LOCK) {
            for (JSONObject job : list(context))
                if (job.optString("state").equals("complete") && bookId.equals(job.optString("book")))
                    delete(dir(context, job.optString("id")));
        }
    }
    static String size(long bytes) {
        if (bytes < 0) return "—";
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1048576) return String.format(Locale.getDefault(), "%.0f KB", bytes / 1024.0);
        return String.format(Locale.getDefault(), "%.1f MB", bytes / 1048576.0);
    }
    static void delete(File file) throws IOException {
        if (Files.isSymbolicLink(file.toPath())) { Files.deleteIfExists(file.toPath()); return; }
        File[] children = file.listFiles(); if (children != null) for (File child : children) delete(child);
        Files.deleteIfExists(file.toPath());
    }
}
