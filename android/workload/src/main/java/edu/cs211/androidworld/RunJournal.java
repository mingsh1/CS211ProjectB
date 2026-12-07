package edu.cs211.androidworld;

import android.content.Context;
import android.os.SystemClock;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;

public final class RunJournal {
    public final String id;
    public final File directory;
    public final JSONObject result = new JSONObject();
    private final Context context;
    public RunJournal(Context context, String id) throws Exception {
        this.context = context;
        this.id = id;
        directory = new File(new File(context.getFilesDir(), "runs"), id);
        if (!directory.mkdirs()) throw new IOException("Cannot allocate run journal.");
        result.put("run_id", id).put("schema_version", 1).put("suite", "androidworld-rootless-adaptation")
                .put("upstream", "https://github.com/google-research/android_world")
                .put("started_utc_ms", System.currentTimeMillis()).put("started_elapsed_ns", SystemClock.elapsedRealtimeNanos())
                .put("status", "initializing").put("agent_done", false).put("evaluator_success", false)
                .put("successful", false).put("device_model", android.os.Build.MODEL)
                .put("android_version", android.os.Build.VERSION.RELEASE);
        context.getSharedPreferences("runner", Context.MODE_PRIVATE).edit().putString("last_run", id).commit();
        checkpoint();
    }
    public synchronized void event(String phase, JSONObject data) throws Exception {
        JSONObject event = new JSONObject().put("phase", phase).put("elapsed_ns", SystemClock.elapsedRealtimeNanos())
                .put("utc_ms", System.currentTimeMillis()).put("data", data);
        try (FileOutputStream stream = new FileOutputStream(new File(directory, "events.jsonl"), true)) {
            stream.write((event + "\n").getBytes(StandardCharsets.UTF_8));
            stream.getFD().sync();
        }
    }
    public synchronized void checkpoint() throws Exception {
        File temp = new File(directory, "checkpoint.tmp");
        try (FileOutputStream stream = new FileOutputStream(temp)) {
            stream.write(result.toString(2).getBytes(StandardCharsets.UTF_8)); stream.getFD().sync();
        }
        java.nio.file.Files.move(temp.toPath(), new File(directory, "result.json").toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
    }
    public static JSONObject export(Context context, String id) throws Exception {
        if (!id.matches("aw_[a-f0-9]{16}")) throw new IOException("Invalid run identity.");
        File directory = new File(new File(context.getFilesDir(), "runs"), id);
        JSONObject result = new JSONObject(new String(java.nio.file.Files.readAllBytes(new File(directory, "result.json").toPath()), StandardCharsets.UTF_8));
        JSONArray events = new JSONArray();
        File file = new File(directory, "events.jsonl");
        if (file.exists()) try (BufferedReader reader = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line; while ((line = reader.readLine()) != null) events.put(new JSONObject(line));
        }
        return new JSONObject().put("result", result).put("events", events);
    }
    public static String last(Context context) {
        return context.getSharedPreferences("runner", Context.MODE_PRIVATE).getString("last_run", "");
    }
}
