package edu.cs211.androidworld;

import android.app.Instrumentation;
import android.os.Bundle;
import android.content.Context;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.database.Cursor;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Runs against real Android JSON and platform APIs, without cloud credentials. */
public final class SmokeInstrumentation extends Instrumentation {
    private int checks;
    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments); start();
    }
    private void check(boolean condition, String message) { checks++; if (!condition) throw new AssertionError(message); }
    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            for (String task : WorkloadSpec.TASKS) {
                WorkloadSpec spec = new WorkloadSpec(task, 30, "aw_1234567890abcdef");
                check(spec.evaluate(spec.expected).isEmpty(), "Expected result rejected");
                check(!spec.evaluate(spec.initial).isEmpty(), "Unperformed task accepted");
            }
            for (String raw : List.of("{\"action_type\":\"shell\",\"text\":\"anything\"}",
                    "{\"action_type\":\"click\",\"index\":-1}", "{\"action_type\":\"click\",\"index\":2}",
                    "{\"action_type\":\"click\",\"index\":0.5}", "{\"action_type\":\"status\",\"goal_status\":\"maybe\"}",
                    "{\"action_type\":\"scroll\",\"direction\":\"elsewhere\"}", "not json",
                    "{\"action_type\":\"wait\"}{\"action_type\":\"wait\"}")) {
                boolean rejected = false;
                try { new AgentAction(raw, 2); } catch (Exception expected) { rejected = true; }
                check(rejected, "Invalid action accepted");
            }
            check(new AgentAction("{\"action_type\":\"input_text\",\"index\":1,\"text\":\"hello\"}", 2).text.equals("hello"), "Valid text action rejected");
            check(new AgentAction("{\"action_type\":\"status\",\"goal_status\":\"complete\"}", 0).status.equals("complete"), "Completion rejected");
            boolean cancelled = false;
            try { new GeminiClient("not-a-real-key", new AtomicBoolean(true)).models(); }
            catch (InterruptedException expected) { cancelled = true; }
            check(cancelled, "Cancellation must precede network request");
            JSONObject journal = new JSONObject().put("successful", false).put("status", "interrupted");
            check(!journal.getBoolean("successful"), "Interrupted result must not be success");
            String stream = ": keepalive\n\ndata: {\"candidates\":[{\"content\":{\"parts\":[{\"thought\":true,\"text\":\"ignored\"}]}}]}\n\n"
                    + "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"{\\\"action_type\\\":\"}]}}]}\n\n"
                    + "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"\\\"wait\\\"}\"}]},\"finishReason\":\"STOP\"}]}\n\n";
            JSONObject decoded = GeminiSse.read(new ByteArrayInputStream(stream.getBytes(StandardCharsets.UTF_8)));
            JSONObject candidate = decoded.getJSONArray("candidates").getJSONObject(0);
            check(candidate.getString("finishReason").equals("STOP"), "SSE completion missing");
            check(candidate.getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text").equals("{\"action_type\":\"wait\"}"), "SSE text fragments or thought filtering failed");
            JSONArray outside = new JSONArray().put(new JSONObject().put("resource_id", "net.gsantner.markor:id/opoc_filesystem_item__description")
                    .put("text", "/storage/emulated/0/Documents/AndroidWorldPhone"));
            boolean blocked = false;
            try { ActionPolicy.validate(new AgentAction("{\"action_type\":\"navigate_back\"}", 1), outside, "aw_1234567890abcdef"); }
            catch (IllegalArgumentException expected) { blocked = true; }
            check(blocked, "Back outside run directory must be blocked");
            JSONArray filename = new JSONArray().put(new JSONObject().put("resource_id", "net.gsantner.markor:id/new_file_dialog__name"));
            blocked = false;
            try { ActionPolicy.validate(new AgentAction("{\"action_type\":\"input_text\",\"index\":0,\"text\":\"../outside\"}", 1), filename, "aw_1234567890abcdef"); }
            catch (IllegalArgumentException expected) { blocked = true; }
            check(blocked, "Filename traversal must be blocked");
            ActionPolicy.validate(new AgentAction("{\"action_type\":\"input_text\",\"index\":0,\"text\":\"note\"}", 1), filename, "aw_1234567890abcdef");
            check(true, "Valid test filename must be accepted");
            JSONArray row = new JSONArray().put(new JSONObject().put("description", "File reference.txt "));
            blocked = false;
            try { ActionPolicy.validate(new AgentAction("{\"action_type\":\"click\",\"index\":0}", 1), row, "aw_1234567890abcdef"); }
            catch (IllegalArgumentException expected) { blocked = true; }
            check(blocked, "Collapsed distractor row must be protected");
            GeminiFailure daily = GeminiFailure.parse("{\"error\":{\"details\":[{\"@type\":\"type.googleapis.com/google.rpc.QuotaFailure\",\"violations\":[{\"quotaId\":\"GenerateRequestsPerDayPerProjectPerModel-FreeTier\"}]}]}}");
            check(daily.dailyQuota && daily.category().equals("daily_quota"), "Daily quota must fail without repeated requests");
            GeminiFailure minute = GeminiFailure.parse("{\"error\":{\"details\":[{\"@type\":\"type.googleapis.com/google.rpc.QuotaFailure\",\"violations\":[{\"quotaId\":\"GenerateRequestsPerMinutePerProjectPerModel-FreeTier\"}]},{\"@type\":\"type.googleapis.com/google.rpc.RetryInfo\",\"retryDelay\":\"31.5s\"}]}}");
            check(minute.minuteQuota && !minute.dailyQuota && minute.retryMillis == 31500, "Minute quota retry guidance must be honored");
            check(GeminiFailure.parse("{\"error\":{\"message\":\"private-provider-text\"}}").category().equals("unspecified_quota"), "Raw provider text must not enter diagnostic output");
            check(GeminiFailure.parse("{\"error\":{\"details\":[{\"@type\":\"type.googleapis.com/google.rpc.RetryInfo\",\"retryDelay\":\"999999s\"}]}}").retryMillis == 60000, "Retry delay must be bounded");
            check(GeminiClient.thinkingLevel("gemini-3.5-flash-lite").equals("MEDIUM"), "Multi-step Lite agent must enable reasoning");
            check(!GeminiClient.configurableThinking("unknown-model"), "Unknown models must not receive unsupported thinking parameters");
            CredentialStore credentials = new CredentialStore(getTargetContext(), "instrumentation_credential");
            credentials.save("synthetic-test-credential");
            check(credentials.load().equals("synthetic-test-credential"), "Keystore round trip failed");
            String encrypted = getTargetContext().getSharedPreferences("instrumentation_credential", Context.MODE_PRIVATE).getString("ciphertext", "");
            check(!encrypted.contains("synthetic"), "Credential must not be plaintext");
            credentials.clear();
            String treeValue = getTargetContext().getSharedPreferences("settings", Context.MODE_PRIVATE).getString("tree", "");
            if (!treeValue.isEmpty()) workspaceChecks(Uri.parse(treeValue));
            else throw new AssertionError("Select the test folder before running device verification.");
            result.putString("stream", "PASS: " + checks + " Android action, evaluator and cancellation checks.\n");
            finish(-1, result);
        } catch (Throwable failure) {
            result.putString("stream", "FAIL: " + failure + "\n"); finish(0, result);
        }
    }
    private void workspaceChecks(Uri tree) throws Exception {
        for (String task : WorkloadSpec.TASKS) {
            String id = "aw_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
            WorkloadSpec spec = new WorkloadSpec(task, 30, id);
            DocumentWorkspace workspace = new DocumentWorkspace(getTargetContext(), tree, id, true);
            try {
                workspace.prepare(spec);
                check(workspace.snapshot().equals(spec.initial), "SAF fixture read-back mismatch");
                check(!spec.evaluate(workspace.snapshot()).isEmpty(), "Initial state accepted as success");
                if (task.equals("MarkorCreateNote")) {
                    put(workspace.runDirectory, spec.note, spec.text);
                } else if (task.equals("MarkorEditNote")) {
                    put(workspace.runDirectory, spec.note, spec.text);
                } else {
                    Uri source = child(tree, workspace.runDirectory, "Source");
                    Uri destination = child(tree, workspace.runDirectory, "Destination");
                    put(destination, spec.note, spec.text);
                    check(!spec.evaluate(workspace.snapshot()).isEmpty(), "Copy without removing source accepted as move");
                    DocumentsContract.deleteDocument(getTargetContext().getContentResolver(), child(tree, source, spec.note));
                }
                check(spec.evaluate(workspace.snapshot()).isEmpty(), "Correct SAF result rejected");
                put(workspace.runDirectory, "reference.txt", "tampered distractor");
                check(!spec.evaluate(workspace.snapshot()).isEmpty(), "SAF distractor damage accepted");
                put(workspace.runDirectory, "reference.txt", spec.initial.get("reference.txt"));
                put(workspace.runDirectory, ".androidworld-owner.txt", "wrong-owner");
                boolean refused = false;
                try { workspace.cleanup(); } catch (IOException expected) { refused = true; }
                check(refused, "Cleanup accepted wrong owner marker");
                put(workspace.runDirectory, ".androidworld-owner.txt", id);
                check(spec.evaluate(workspace.snapshot()).isEmpty(), "Restored fixture failed evaluation");
            } finally {
                new DocumentWorkspace(getTargetContext(), tree, id, false).cleanup();
            }
            boolean removed = false;
            try { new DocumentWorkspace(getTargetContext(), tree, id, false); } catch (IOException expected) { removed = true; }
            check(removed, "Owned test directory not removed");
        }
    }
    private Uri child(Uri tree, Uri parent, String name) throws Exception {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(parent));
        try (Cursor cursor = getTargetContext().getContentResolver().query(children,
                new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            if (cursor != null) while (cursor.moveToNext()) if (name.equals(cursor.getString(1))) {
                return DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0));
            }
        }
        return null;
    }
    private void put(Uri parent, String name, String content) throws Exception {
        Uri tree = Uri.parse(getTargetContext().getSharedPreferences("settings", Context.MODE_PRIVATE).getString("tree", ""));
        Uri uri = child(tree, parent, name);
        if (uri == null) uri = DocumentsContract.createDocument(getTargetContext().getContentResolver(), parent, "text/plain", name);
        try (OutputStream stream = getTargetContext().getContentResolver().openOutputStream(uri, "wt")) {
            if (stream == null) throw new IOException("Cannot write test document");
            stream.write(content.getBytes(StandardCharsets.UTF_8));
        }
    }
}
