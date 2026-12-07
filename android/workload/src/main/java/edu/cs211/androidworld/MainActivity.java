package edu.cs211.androidworld;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.text.InputType;
import android.view.WindowManager;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class MainActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView status, folder, credentialStatus;
    private EditText key, model, seed;
    private Spinner task;
    private Button start;
    private android.content.SharedPreferences settings;
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            String message = getSharedPreferences("runner", MODE_PRIVATE).getString("status", "Ready. Configure the folder, Markor and Gemini before starting.");
            String rendered = (AutomationService.connected == null ? "Accessibility: OFF\n" : "Accessibility: ON\n") + message;
            if (!rendered.contentEquals(status.getText())) status.setText(rendered);
            start.setEnabled(!RunnerService.isRunning());
            handler.postDelayed(this, 1000);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        settings = getSharedPreferences("settings", MODE_PRIVATE);
        // Configuration includes a user credential. Do not put it into screenshots or saved instance state.
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL); layout.setPadding(24, 24, 24, 30);
        ScrollView scroll = new ScrollView(this); scroll.addView(layout); setContentView(scroll);
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        text(layout, "AndroidWorld Phone", 25);
        text(layout, "Phone-local agent · cloud Gemini · no root · no laptop at runtime", 15);
        text(layout, "1. Prepare a dedicated notebook folder", 19);
        folder = text(layout, settings.getString("folder_label", "No folder selected"), 14);
        button(layout, "Choose test folder", this::chooseFolder);
        text(layout, "Create/select Documents/AndroidWorldPhone. Only new aw_* run subfolders are used. In Markor, set this SAME folder as the notebook location and finish onboarding before running.", 14);
        button(layout, "Open Markor for setup", () -> {
            Intent launch = getPackageManager().getLaunchIntentForPackage(WorkloadSpec.PACKAGE);
            if (launch == null) toast("Install Markor first. See ANDROIDWORLD_PHONE.md."); else startActivity(launch);
        });
        button(layout, "Enable AndroidWorld accessibility", () -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        text(layout, "2. Configure your Gemini API credential", 19);
        text(layout, "During a run, visible Markor UI text and task history are sent to Gemini. This private research build uses your own API credential; it is encrypted on this device and excluded from results.", 14);
        key = input(layout, "Paste Gemini API key (leave blank to use saved key)", "");
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        key.setSaveEnabled(false);
        credentialStatus = text(layout, "", 14);
        updateCredentialStatus();
        button(layout, "Save key and list available models", this::loadModels);
        button(layout, "Forget saved key", () -> {
            RunnerService.cancelActive(); new CredentialStore(this).clear(); key.setText(""); updateCredentialStatus();
        });
        model = input(layout, "Gemini model ID — select from available models", settings.getString("model", ""));
        model.setSingleLine();
        button(layout, "Test model response (no phone UI sent)", this::probeModel);
        text(layout, "3. Run a workload", 19);
        task = new Spinner(this);
        task.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, WorkloadSpec.TASKS));
        layout.addView(task);
        seed = input(layout, "Task seed", "30"); seed.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED);
        start = button(layout, "Start workload", this::startRun);
        button(layout, "Stop workload", RunnerService::cancelActive);
        status = text(layout, "", 15);
        text(layout, "Keep the phone unlocked. Each run is limited to 40 decisions and 12 minutes. Return here to export its real file-based result. A process interruption is preserved as incomplete, never reported as success.", 14);
        button(layout, "Export last run JSON", () -> {
            if (RunnerService.isRunning()) { toast("Stop the current run before exporting."); return; }
            if (RunJournal.last(this).isEmpty()) { toast("No run to export."); return; }
            startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json")
                    .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE, RunJournal.last(this) + ".json"), 12);
        });
        button(layout, "Delete last run's test files", this::cleanup);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7);
        markInterruptedRun();
    }
    private void markInterruptedRun() {
        if (RunnerService.isRunning() || RunJournal.last(this).isEmpty()) return;
        try {
            String id = RunJournal.last(this);
            File file = new File(new File(new File(getFilesDir(), "runs"), id), "result.json");
            JSONObject result = new JSONObject(new String(java.nio.file.Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
            if (Set.of("initializing", "running").contains(result.optString("status"))) {
                result.put("status", "interrupted").put("successful", false).put("error", "Process ended before task completion. Start a new run; original evidence is retained.");
                File temp = new File(file.getParentFile(), "recovery.tmp");
                java.nio.file.Files.write(temp.toPath(), result.toString(2).getBytes(StandardCharsets.UTF_8));
                java.nio.file.Files.move(temp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                getSharedPreferences("runner", MODE_PRIVATE).edit().putString("status", "Previous run was interrupted; evidence retained. Start a new run.").apply();
            }
        } catch (Exception error) { toast("Could not inspect previous result."); }
    }
    @Override protected void onResume() { super.onResume(); handler.post(refresh); }
    @Override protected void onPause() { handler.removeCallbacks(refresh); super.onPause(); }
    private TextView text(LinearLayout parent, String text, int size) {
        TextView view = new TextView(this); view.setText(text); view.setTextSize(size); view.setPadding(0, 10, 0, 10); parent.addView(view); return view;
    }
    private EditText input(LinearLayout parent, String hint, String value) {
        EditText view = new EditText(this); view.setHint(hint); view.setText(value); view.setTextSize(15); parent.addView(view); return view;
    }
    private Button button(LinearLayout parent, String text, Runnable action) {
        Button view = new Button(this); view.setText(text); view.setOnClickListener(v -> action.run()); parent.addView(view); return view;
    }
    private void toast(String text) { Toast.makeText(this, text, Toast.LENGTH_LONG).show(); }
    private void updateCredentialStatus() {
        try { credentialStatus.setText(new CredentialStore(this).load().isEmpty() ? "No saved credential" : "Credential saved on this device"); }
        catch (Exception error) { credentialStatus.setText("Credential unavailable. Re-enter it."); }
    }
    private void chooseFolder() {
        if (RunnerService.isRunning()) { toast("Stop the current run first."); return; }
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        picker.putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri(
                "com.android.externalstorage.documents", "primary:Documents/AndroidWorldPhone"));
        startActivityForResult(picker, 11);
    }
    @Override protected void onActivityResult(int request, int resultCode, Intent data) {
        super.onActivityResult(request, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        try {
            if (request == 11) {
                Uri uri = data.getData();
                if (!"com.android.externalstorage.documents".equals(uri.getAuthority())) {
                    throw new IOException("Choose a local Documents folder, not cloud storage.");
                }
                String documentId = DocumentsContract.getTreeDocumentId(uri);
                if (!documentId.endsWith("/AndroidWorldPhone")) throw new IOException("Create and select a dedicated folder named AndroidWorldPhone.");
                int required = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
                if ((data.getFlags() & required) != required) throw new IOException("The folder requires both read and write access.");
                getContentResolver().takePersistableUriPermission(uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                String old = settings.getString("tree", "");
                settings.edit().putString("tree", uri.toString()).putString("folder_label", documentId).commit();
                folder.setText(documentId);
                if (!old.isEmpty() && !old.equals(uri.toString())) {
                    try { getContentResolver().releasePersistableUriPermission(Uri.parse(old),
                            Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION); } catch (Exception ignored) { }
                }
            } else if (request == 12) {
                byte[] bytes = RunJournal.export(this, RunJournal.last(this)).toString(2).getBytes(StandardCharsets.UTF_8);
                try (OutputStream output = getContentResolver().openOutputStream(data.getData(), "wt")) {
                    if (output == null) throw new IOException("Cannot open export destination."); output.write(bytes);
                }
                toast("Exported result and action journal. API credential is excluded.");
            }
        } catch (Exception error) { toast(error.getMessage()); }
    }
    private void loadModels() {
        if (RunnerService.isRunning()) { toast("Stop the run before changing model settings."); return; }
        final String supplied = key.getText().toString(); key.setText("");
        credentialStatus.setText("Checking Gemini model access…");
        new Thread(() -> {
            try {
                CredentialStore credentials = new CredentialStore(this);
                if (!supplied.isBlank()) credentials.save(supplied);
                String secret = credentials.load();
                if (secret.isEmpty()) throw new IOException("Enter your own Gemini API key first.");
                List<String> names = new GeminiClient(secret, new AtomicBoolean()).models();
                if (names.isEmpty()) throw new IOException("No accessible Gemini generateContent models found.");
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    updateCredentialStatus();
                    new AlertDialog.Builder(this).setTitle("Select cloud Gemini model")
                            .setItems(names.toArray(new String[0]), (dialog, which) -> {
                                model.setText(names.get(which)); settings.edit().putString("model", names.get(which)).apply();
                            }).show();
                });
            } catch (Exception error) { runOnUiThread(() -> { updateCredentialStatus(); toast(error.getMessage()); }); }
        }, "gemini-model-discovery").start();
    }
    private void startRun() {
        try {
            if (RunnerService.isRunning()) throw new IOException("A workload is already running.");
            if (AutomationService.connected == null) throw new IOException("Enable AndroidWorld accessibility first.");
            if (settings.getString("tree", "").isEmpty()) throw new IOException("Choose the dedicated test folder first.");
            if (new CredentialStore(this).load().isEmpty()) throw new IOException("Configure the Gemini API credential first.");
            String selectedModel = model.getText().toString().trim();
            if (!selectedModel.matches("gemini-[A-Za-z0-9._-]+")) throw new IOException("Select an available Gemini model first.");
            if (getPackageManager().getLaunchIntentForPackage(WorkloadSpec.PACKAGE) == null) throw new IOException("Install and configure Markor first.");
            long selectedSeed = Long.parseLong(seed.getText().toString().trim());
            settings.edit().putString("model", selectedModel).commit();
            new AlertDialog.Builder(this).setTitle("Start phone workload?")
                    .setMessage("This sends visible Markor UI text to cloud Gemini and allows it to operate Markor inside a new test subfolder. Keep the screen unlocked. You can stop from the notification.")
                    .setPositiveButton("Start", (dialog, which) -> {
                        start.setEnabled(false);
                        startForegroundService(new Intent(this, RunnerService.class)
                                .putExtra("task", task.getSelectedItem().toString()).putExtra("seed", selectedSeed));
                    }).setNegativeButton("Cancel", null).show();
        } catch (Exception error) { toast(error.getMessage()); }
    }
    private void probeModel() {
        if (RunnerService.isRunning()) { toast("Stop the run before a connection test."); return; }
        String selected = model.getText().toString().trim();
        settings.edit().putString("model", selected).apply();
        credentialStatus.setText("Testing model response…");
        new Thread(() -> {
            JSONObject receipt = new JSONObject();
            try {
                receipt = new GeminiClient(new CredentialStore(this).load(), new AtomicBoolean())
                        .trace(phase -> runOnUiThread(() -> credentialStatus.setText("Model test: " + phase)))
                        .probe(selected);
                String text = "Model replied: " + receipt.getString("reply") + " (" + receipt.getLong("duration_ms") + " ms)";
                runOnUiThread(() -> credentialStatus.setText(text));
            } catch (Exception error) {
                try { receipt.put("model", selected).put("error_type", error.getClass().getName()).put("error", String.valueOf(error.getMessage())); } catch (Exception ignored) { }
                runOnUiThread(() -> credentialStatus.setText("Model test failed: " + error.getClass().getSimpleName() + " " + error.getMessage()));
            }
            try (FileOutputStream output = openFileOutput("connection_test.json", MODE_PRIVATE)) {
                output.write(receipt.toString(2).getBytes(StandardCharsets.UTF_8));
            } catch (Exception ignored) { }
        }, "gemini-generation-probe").start();
    }
    private void cleanup() {
        if (RunnerService.isRunning()) { toast("Stop the run before cleaning up."); return; }
        String id = RunJournal.last(this);
        if (id.isEmpty()) { toast("No run to clean up."); return; }
        new AlertDialog.Builder(this).setTitle("Delete this run's test files?")
                .setMessage("Only the owned folder " + id + " will be deleted. The saved result and journal remain available.")
                .setPositiveButton("Delete", (dialog, which) -> new Thread(() -> {
                    try {
                        JSONObject result = RunJournal.export(this, id).getJSONObject("result");
                        new DocumentWorkspace(this, Uri.parse(result.getString("workspace_tree")), id, false).cleanup();
                        runOnUiThread(() -> toast("Run test files deleted; result retained."));
                    } catch (Exception error) { runOnUiThread(() -> toast(error.getMessage())); }
                }, "workload-cleanup").start()).setNegativeButton("Cancel", null).show();
    }
}
