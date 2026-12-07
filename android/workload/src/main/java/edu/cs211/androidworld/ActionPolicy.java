package edu.cs211.androidworld;

import org.json.*;
import java.util.Set;
import java.util.Arrays;

/** Additional task-boundary checks, independent of the model's instructions. */
final class ActionPolicy {
    private static final Set<String> BLOCKED = Set.of("action_go_to", "action_settings", "nav_more", "nav_todo", "nav_quicknote", "nav_notebook");
    static void validate(AgentAction action, JSONArray elements, String runId) throws Exception {
        if (action.type.equals("status") || action.type.equals("wait")) return;
        String parentPath = "";
        for (int i = 0; i < elements.length(); i++) {
            JSONObject element = elements.getJSONObject(i);
            String text = element.optString("text", "");
            if (element.optString("resource_id", "").endsWith("opoc_filesystem_item__description")
                    && text.startsWith("/storage/")) parentPath = text;
        }
        boolean parentInsideRun = parentPath.contains("/" + runId + "/") || parentPath.endsWith("/" + runId);
        if (action.type.equals("navigate_back")) {
            if (!parentPath.isEmpty() && !parentInsideRun) throw new IllegalArgumentException("Back would leave the run directory.");
            return;
        }
        if (action.index < 0) return;
        JSONObject target = elements.getJSONObject(action.index);
        String id = target.optString("resource_id", "");
        for (String blocked : BLOCKED) if (id.endsWith("/" + blocked)) {
            throw new IllegalArgumentException("Navigation outside the task is disabled.");
        }
        String text = target.optString("text", ""), description = target.optString("description", "");
        if (text.equals("..") || description.contains(" .. ")) {
            if (!parentInsideRun) throw new IllegalArgumentException("Parent navigation would leave the run directory.");
        }
        for (String protectedName : Set.of(".androidworld-owner.txt", "reference.txt", "other.txt", "keep.txt")) {
            if (text.equals(protectedName) || Arrays.asList(description.trim().split("\\s+")).contains(protectedName)) {
                throw new IllegalArgumentException("Ownership and distractor files are not task targets.");
            }
        }
        if (action.type.equals("input_text") && (id.endsWith("new_file_dialog__name") || id.endsWith("new_file_dialog__ext"))) {
            WorkloadSpec.validName(action.text);
        }
    }
}
