package edu.cs211.androidworld;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import org.json.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Bounded, user-started phone-local orchestration. Cloud supplies decisions only. */
public final class RunnerService extends Service {
    public static volatile RunnerService active;
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final AtomicBoolean timedOut = new AtomicBoolean();
    private final Handler deadlineHandler = new Handler(Looper.getMainLooper());
    private final Runnable deadlineAction = () -> { timedOut.set(true); cancel(); };
    private volatile GeminiClient client;
    private volatile Thread worker;
    private PowerManager.WakeLock wake;
    private static final String CHANNEL = "workload_runs";
    public static boolean isRunning() { return active != null; }
    public static void cancelActive() { RunnerService instance = active; if (instance != null) instance.cancel(); }
    private void cancel() {
        cancelled.set(true);
        GeminiClient connection = client; if (connection != null) connection.cancel();
        Thread thread = worker; if (thread != null) thread.interrupt();
    }
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) { stopSelf(); return START_NOT_STICKY; }
        if ("STOP".equals(intent.getAction())) { cancel(); if (worker == null) stopSelf(); return START_NOT_STICKY; }
        if (worker != null || active != null) return START_NOT_STICKY;
        active = this;
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL,
                "AndroidWorld running", NotificationManager.IMPORTANCE_LOW));
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, RunnerService.class).setAction("STOP"),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent open = PendingIntent.getActivity(this, 2, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        startForeground(2117, new Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("AndroidWorld workload is running").setContentText("Phone-local agent · tap Stop to cancel")
                .setContentIntent(open).setOngoing(true).addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_media_pause, "Stop", stop).build()).build());
        wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AndroidWorld:run");
        wake.acquire(15 * 60 * 1000L);
        deadlineHandler.postDelayed(deadlineAction, 12 * 60 * 1000L);
        worker = new Thread(() -> run(intent), "androidworld-runner"); worker.start();
        return START_NOT_STICKY;
    }
    private void status(String text) {
        getSharedPreferences("runner", MODE_PRIVATE).edit().putString("status", text).apply();
    }
    private void ensureActive(long deadline) throws Exception {
        if (cancelled.get() || Thread.currentThread().isInterrupted()) throw new InterruptedException();
        if (SystemClock.elapsedRealtime() > deadline) throw new IllegalStateException("Task time limit reached.");
        if (!getSystemService(PowerManager.class).isInteractive() || getSystemService(KeyguardManager.class).isKeyguardLocked()) {
            throw new IllegalStateException("Phone is locked or screen is off. Unlock and start a new run.");
        }
        if (AutomationService.connected == null) throw new IllegalStateException("Accessibility service disconnected.");
    }
    private void run(Intent intent) {
        RunJournal journal = null;
        try {
            String task = intent.getStringExtra("task");
            long seed = intent.getLongExtra("seed", 30);
            android.content.SharedPreferences prefs = getSharedPreferences("settings", MODE_PRIVATE);
            String tree = prefs.getString("tree", ""), model = prefs.getString("model", "");
            String key = new CredentialStore(this).load();
            if (tree.isEmpty() || model.isEmpty() || key.isEmpty()) throw new IllegalStateException("Configure folder, API credential and model first.");
            long deadline = SystemClock.elapsedRealtime() + 12 * 60 * 1000;
            ensureActive(deadline);
            String id = "aw_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
            journal = new RunJournal(this, id);
            WorkloadSpec spec = new WorkloadSpec(task, seed, id);
            journal.result.put("task", task).put("seed", seed).put("goal", spec.goal).put("model", model)
                    .put("thinking_level", GeminiClient.configurableThinking(model) ? GeminiClient.thinkingLevel(model) : "provider_default")
                    .put("max_steps", 40).put("max_duration_seconds", 720).put("initial_files", new JSONObject(spec.initial))
                    .put("expected_files", new JSONObject(spec.expected)).put("workspace_tree", tree)
                    .put("adaptations", new JSONArray(List.of("SAF fixtures instead of adb/root", "No system clock changes",
                            "No private app snapshots", "Exact text after CRLF and boundary-whitespace normalization")));
            DocumentWorkspace workspace = new DocumentWorkspace(this, Uri.parse(tree), id, true);
            workspace.prepare(spec);
            journal.event("fixture_verified", new JSONObject().put("files", new JSONObject(workspace.snapshot())));
            journal.result.put("status", "running"); journal.checkpoint();
            status(task + " · " + id + "\n" + spec.goal);
            final RunJournal runJournal = journal;
            client = new GeminiClient(key, cancelled).trace(phase -> {
                try { runJournal.event("network_phase", new JSONObject().put("state", phase)); }
                catch (Exception error) { throw new IllegalStateException("Cannot persist network phase."); }
            });
            journal.event("launch_requested", new JSONObject());
            startActivity(MarkorLauncher.intent(this, Uri.parse(tree), id));
            journal.event("launch_returned", new JSONObject());
            Thread.sleep(1800);
            JSONArray history = new JSONArray();
            boolean done = false;
            String end = "step_limit";
            int badActions = 0;
            for (int step = 0; step < 40; step++) {
                ensureActive(deadline);
                AutomationService service = AutomationService.connected;
                journal.event("observation_requested", new JSONObject().put("step", step));
                AutomationService.Observation observation = null;
                for (int attempt = 0; attempt < 5; attempt++) {
                    ensureActive(deadline);
                    try { observation = service.observe(); break; }
                    catch (IllegalStateException transition) {
                        journal.event("window_wait", new JSONObject().put("attempt", attempt).put("reason", transition.getMessage()));
                        if (attempt == 4) throw transition;
                        Thread.sleep(700);
                    }
                }
                if (observation == null) throw new IllegalStateException("Markor window unavailable.");
                for (int ready = 0; step == 0; ready++) {
                    boolean namedDirectory = false, referenceVisible = false, otherVisible = false;
                    for (int n = 0; n < observation.elements.length(); n++) {
                        String visible = observation.elements.getJSONObject(n).optString("text", "");
                        namedDirectory |= visible.contains(id);
                        referenceVisible |= visible.equals("reference.txt");
                        otherVisible |= visible.equals("other.txt");
                    }
                    if (namedDirectory && referenceVisible && otherVisible) {
                        journal.event("initial_ui_verified", new JSONObject().put("run_directory", id));
                        break;
                    }
                    journal.event("initial_ui_wait", new JSONObject().put("attempt", ready)
                            .put("ui_elements", observation.elements));
                    if (ready == 9) throw new IllegalStateException("Markor did not open the fresh run directory. No UI was sent to the model.");
                    ensureActive(deadline);
                    Thread.sleep(700);
                    observation = service.observe();
                }
                status(task + " · step " + (step + 1) + "/40\n" + spec.goal);
                journal.event("observation", new JSONObject().put("step", step).put("ui_elements", observation.elements));
                long inferenceStart = SystemClock.elapsedRealtimeNanos();
                String response = client.decide(model, spec.goal, observation.elements.toString(), history);
                ensureActive(deadline);
                journal.event("model_response", new JSONObject().put("step", step).put("response", response)
                        .put("provider_metadata", client.metadata())
                        .put("duration_ns", SystemClock.elapsedRealtimeNanos() - inferenceStart));
                journal.result.put("decisions", step + 1);
                journal.result.put("resolved_model", client.metadata().optString("modelVersion", ""));
                AgentAction action;
                try {
                    action = new AgentAction(response, observation.nodes.size());
                    ActionPolicy.validate(action, observation.elements, id);
                }
                catch (Exception invalid) {
                    journal.event("action_rejected", new JSONObject().put("step", step).put("reason", "Invalid action schema or element index"));
                    history.put(new JSONObject().put("error", "Your previous action was invalid or outside this task. Use current indexes; stay in the run directory and leave ownership/distractor files unchanged."));
                    if (++badActions >= 3) throw new IllegalStateException("Three invalid model actions.");
                    continue;
                }
                badActions = 0;
                if (action.type.equals("status")) {
                    done = action.status.equals("complete"); end = done ? "completed" : "infeasible";
                    journal.result.put("agent_done", done); break;
                }
                ensureActive(deadline);
                long executionStart = SystemClock.elapsedRealtimeNanos();
                try {
                    service.execute(action, observation, cancelled);
                    journal.event("action_executed", new JSONObject().put("step", step).put("action", action.json)
                            .put("duration_ns", SystemClock.elapsedRealtimeNanos() - executionStart));
                    JSONObject remembered = new JSONObject().put("action", action.json);
                    if (action.index >= 0) {
                        JSONObject target = observation.elements.getJSONObject(action.index);
                        remembered.put("target", new JSONObject().put("text", target.optString("text"))
                                .put("description", target.optString("description"))
                                .put("resource_id", target.optString("resource_id")));
                    }
                    for (int n = 0; n < observation.elements.length(); n++) {
                        String title = observation.elements.getJSONObject(n).optString("text");
                        if (!title.isBlank()) { remembered.put("screen", title); break; }
                    }
                    history.put(remembered);
                } catch (IllegalStateException error) {
                    journal.event("action_not_executed", new JSONObject().put("step", step).put("reason", error.getMessage()));
                    history.put(new JSONObject().put("error", error.getMessage()));
                }
                while (history.length() > 20) history.remove(0);
                journal.result.put("steps", step + 1); journal.checkpoint();
                Thread.sleep(800);
            }
            ensureActive(deadline);
            Thread.sleep(1200);
            Map<String, String> actual = workspace.snapshot();
            String mismatch = spec.evaluate(actual);
            journal.result.put("actual_files", new JSONObject(actual)).put("evaluator_success", mismatch.isEmpty())
                    .put("evaluation_detail", mismatch.isEmpty() ? "Expected files and contents verified; distractors unchanged." : mismatch)
                    .put("successful", done && mismatch.isEmpty()).put("status", end);
            journal.event("evaluation", new JSONObject().put("agent_done", done).put("evaluator_success", mismatch.isEmpty()));
            status((done && mismatch.isEmpty() ? "SUCCESS" : "NOT SUCCESSFUL") + " · " + task + "\n" + journal.result.getString("evaluation_detail"));
        } catch (InterruptedException stopped) {
            Thread.interrupted();
            finishError(journal, timedOut.get() ? "timeout" : "cancelled", timedOut.get()
                    ? "Task deadline reached." : "Stopped by user or accessibility interruption.");
        } catch (Exception failure) {
            if (cancelled.get()) {
                Thread.interrupted();
                finishError(journal, timedOut.get() ? "timeout" : "cancelled", timedOut.get()
                        ? "Task deadline reached." : "Stopped by user or accessibility interruption.");
            }
            else {
                if (journal != null) try { journal.result.put("error_type", failure.getClass().getName()); } catch (Exception ignored) { }
                finishError(journal, "error", failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage());
            }
        } finally {
            deadlineHandler.removeCallbacks(deadlineAction);
            if (journal != null) try {
                journal.result.put("finished_utc_ms", System.currentTimeMillis())
                        .put("finished_elapsed_ns", SystemClock.elapsedRealtimeNanos()); journal.checkpoint();
            } catch (Exception failedSave) { status("Result save failed. Inspect the run journal before retrying."); }
            if (wake != null && wake.isHeld()) wake.release();
            active = null; worker = null; stopForeground(STOP_FOREGROUND_REMOVE); stopSelf();
        }
    }
    private void finishError(RunJournal journal, String state, String reason) {
        status(state.toUpperCase(Locale.ROOT) + ": " + reason);
        if (journal != null) try {
            journal.result.put("status", state).put("error", reason).put("successful", false);
            journal.event(state, new JSONObject().put("reason", reason));
        } catch (Exception ignored) { }
    }
    @Override public void onDestroy() {
        deadlineHandler.removeCallbacks(deadlineAction);
        cancel();
        if (wake != null && wake.isHeld()) wake.release();
        if (active == this) active = null;
        super.onDestroy();
    }
}
